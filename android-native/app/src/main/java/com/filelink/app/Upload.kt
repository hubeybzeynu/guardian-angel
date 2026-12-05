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
    val init = call(
        "uploadInit",
        mapOf("folderPath" to folderPath, "fileName" to name, "size" to size, "to" to to, "onConflict" to "rename"),
        session = session, readTimeoutMs = 60_000,
    )
    val id = init.getString("transferId")
    try {
        if (init.optString("mode") == "direct") error("This upload needs the web uploader")
        val chunk = minOf(init.optInt("chunkBytes", 786_432), init.optInt("maxChunkBytes", 1_048_576))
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
