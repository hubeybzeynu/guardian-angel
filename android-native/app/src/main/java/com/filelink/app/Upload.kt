package com.filelink.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

/**
 * Sends a file from the phone to the room (folderPath) or straight to a PC (to = device name).
 * Uses the chunked upload path of the service API. Progress is 0..1.
 */
suspend fun Api.uploadUri(
    ctx: Context, session: RoomSession, uri: Uri, folderPath: String, to: String?,
    onName: (String) -> Unit = {}, onProgress: (Float) -> Unit,
) = withContext(Dispatchers.IO) {
    var name = "file"; var size = -1L
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (ni >= 0) name = c.getString(ni) ?: name
            if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
        }
    }
    if (name == "file") uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { name = it }
    onName(name)
    if (size < 0) size = ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
    // Fast path: the phone sends the bytes straight to storage in ONE streamed request (no per-chunk server round trips).
    if (size > 0 && directUpload(ctx, session, uri, name, size, folderPath, to, onProgress)) return@withContext
    val init = call(
        "uploadInit",
        mapOf("folderPath" to folderPath, "fileName" to name, "size" to size, "to" to to, "onConflict" to "rename"),
        session = session, readTimeoutMs = 60_000,
    )
    val id = init.getString("transferId")
    try {
        if (init.optString("mode") == "direct") error("This upload needs the web uploader")
        val chunk = init.optInt("maxChunkBytes", 1_048_576).coerceIn(262_144, 1_048_576)
        var idx = call("uploadStatus", mapOf("transferId" to id), session = session).optInt("nextIndex", 0)
        // Whole-file fingerprint, streamed so memory stays flat.
        val whole = MessageDigest.getInstance("SHA-256")
        ctx.contentResolver.openInputStream(uri)!!.use { ins ->
            val buf = ByteArray(chunk)
            var sent = 0L
            var i = 0
            while (true) {
                var n = 0
                while (n < chunk) { val r = ins.read(buf, n, chunk - n); if (r < 0) break; n += r }
                if (n == 0 && i > 0) break
                val piece = buf.copyOf(n)
                whole.update(piece)
                if (i >= idx) {
                    var tries = 0
                    while (true) {
                        try {
                            call("uploadChunk", mapOf(
                                "transferId" to id, "index" to i,
                                "chunk" to Base64.encodeToString(piece, Base64.NO_WRAP),
                                "chunkSha256" to hex(MessageDigest.getInstance("SHA-256").digest(piece)),
                            ), session = session)
                            break
                        } catch (e: ApiException) { throw e } catch (e: Exception) { if (++tries >= 3) throw e; Thread.sleep(1000L * tries) }
                    }
                }
                sent += n; i++
                onProgress(if (size > 0) (sent.toFloat() / size).coerceIn(0f, 1f) else 0f)
                if (n < chunk) break
            }
        }
        call("uploadDone", mapOf("transferId" to id, "sha256" to hex(whole.digest()), "size" to size, "contentType" to ctx.contentResolver.getType(uri)), session = session, readTimeoutMs = 120_000)
    } catch (e: Exception) {
        runCatching { call("uploadCancel", mapOf("transferId" to id), session = session) }
        throw e
    }
}

/** One streamed PUT to the storage URL the server hands out. False means "use the chunked path instead" (nothing is left half done). */
private suspend fun Api.directUpload(
    ctx: Context, session: RoomSession, uri: Uri, name: String, size: Long, folderPath: String, to: String?, onProgress: (Float) -> Unit,
): Boolean {
    val init = try {
        call("uploadInit", mapOf("folderPath" to folderPath, "fileName" to name, "size" to size, "to" to to, "onConflict" to "rename", "direct" to true), session = session, readTimeoutMs = 60_000)
    } catch (e: ApiException) {
        // A real refusal (plan limit, room full) is the answer; only "direct is unavailable" falls back.
        if (e.status == 402 || e.status == 403) throw e else return false
    } catch (e: Exception) { return false }
    val id = init.optString("transferId")
    val url = init.optString("uploadUrl")
    if (init.optString("mode") != "direct" || url.isBlank() || id.isBlank()) {
        if (id.isNotBlank()) runCatching { call("uploadCancel", mapOf("transferId" to id), session = session) }
        return false
    }
    try {
        val boundary = "----filelink" + System.nanoTime()
        val head = ("--$boundary\r\nContent-Disposition: form-data; name=\"cacheControl\"\r\n\r\n3600\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"\"; filename=\"blob\"\r\nContent-Type: application/octet-stream\r\n\r\n").toByteArray()
        val tail = "\r\n--$boundary--\r\n".toByteArray()
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = "PUT"; doOutput = true; connectTimeout = 20_000; readTimeout = 120_000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("x-upsert", "false")
            init.optString("apikey").takeIf { it.isNotBlank() }?.let { setRequestProperty("apikey", it) }
            setFixedLengthStreamingMode(head.size + size + tail.size)
        }
        val line = (conn as? javax.net.ssl.HttpsURLConnection)?.let { c -> SmallBuffer(c.sslSocketFactory).also { c.sslSocketFactory = it } }
        val meter = SpeedMeter()
        val whole = MessageDigest.getInstance("SHA-256")
        conn.outputStream.use { out ->
            out.write(head)
            ctx.contentResolver.openInputStream(uri)!!.use { ins ->
                val buf = ByteArray(32 * 1024)
                var sent = 0L
                var lastReport = 0L
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n); whole.update(buf, 0, n); sent += n
                    val now = System.nanoTime()
                    if (now - lastReport > 150_000_000L) { onProgress((sent.toFloat() / size).coerceIn(0f, 0.999f)); lastReport = now; meter.add(sent, now / 1_000_000); line?.speed(meter.now(now / 1_000_000)) }
                }
            }
            out.write(tail)
        }
        val code = conn.responseCode
        if (code !in 200..299) error("storage said $code")
        onProgress(1f)
        call("uploadDone", mapOf("transferId" to id, "sha256" to hex(whole.digest()), "size" to size, "contentType" to ctx.contentResolver.getType(uri)), session = session, readTimeoutMs = 120_000)
        return true
    } catch (e: ApiException) {
        runCatching { call("uploadCancel", mapOf("transferId" to id), session = session) }
        throw e
    } catch (e: Exception) {
        runCatching { call("uploadCancel", mapOf("transferId" to id), session = session) }
        return false // slow but safe: the chunked path takes over
    }
}
