package com.filelink.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Opens a room file for viewing without saving it to Downloads. */
object Preview {
    private val imageExt = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")

    const val MAX_OPEN_BYTES = 50L * 1024 * 1024
    private val noOpenExt = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "img", "dmg",
        "exe", "msi", "bat", "cmd", "com", "scr", "dll", "sys", "jar", "apk", "apks", "xapk", "aab", "vbs", "ps1", "sh", "lnk", "reg", "bin", "cab")

    /** Why a file should not be opened in a viewer, or null when it is fine. */
    fun blockReason(name: String, size: Long): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in noOpenExt) return "$name (.$ext) can't be opened here. Use the download button."
        if (size > MAX_OPEN_BYTES) return "$name is ${fmtSize(size)}. Files over 50 MB can't be opened here. Use the download button."
        return null
    }

    fun isImage(name: String) = name.substringAfterLast('.', "").lowercase() in imageExt

    suspend fun fetch(ctx: Context, session: RoomSession, user: User, id: String, name: String, onGot: (Long) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val url = Api.downloadUrl(session, id, user)
        val dir = File(ctx.cacheDir, "preview").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }
        val out = File(dir, name.replace('/', '_').replace('\\', '_'))
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 20_000
        current = c
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("Could not open the file (${c.responseCode})")
            c.inputStream.use { i -> out.outputStream().use { o ->
                val part = ByteArray(64 * 1024); var got = 0L
                while (true) { ensureActive(); val n = i.read(part); if (n < 0) break; o.write(part, 0, n); got += n; onGot(got) }
            } }
        } catch (e: java.io.IOException) { ensureActive(); throw e } finally { current = null; c.disconnect() }
        out
    }

    @Volatile private var current: HttpURLConnection? = null
    /** Ends a download that the person closed, also one that waits for a network that is gone. */
    fun stop() { val c = current ?: return; Thread { runCatching { c.disconnect() } }.start() }

    fun bitmap(f: File): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / s > 2048 || o.outHeight / s > 2048) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }.getOrNull()

    /** Hands the file to an installed viewer app. Returns false if none can open it. */
    fun open(ctx: Context, f: File): Boolean {
        val ext = f.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(i); true } catch (e: Exception) { false }
    }
}

/** A file on its way to the screen. The X and Back always leave, whatever the network does. */
@Composable
fun OpeningFile(name: String, got: Pair<Long, Long>, problem: String?, onRetry: () -> Unit, onClose: () -> Unit) {
    var slow by remember(name, problem) { mutableStateOf(false) }
    LaunchedEffect(name, problem) { delay(8_000); slow = true }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
                    Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.weight(1f).fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    if (problem != null) {
                        Text(problem, fontSize = 18.sp, lineHeight = 25.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(20.dp))
                        Button(onClick = onRetry) { Text("Try again") }
                        TextButton(onClick = onClose) { Text("Close", color = Color.White) }
                    } else {
                        ClaudeSpinner(Modifier.size(44.dp), strokeWidth = 4.dp, color = Lamp)
                        Spacer(Modifier.height(20.dp))
                        Text(if (got.second > 0 && got.first > 0) "${(got.first * 100 / got.second).coerceAtMost(100)}% of ${fmtSize(got.second)}" else "Opening…", fontSize = 17.sp)
                        if (slow) { Spacer(Modifier.height(8.dp)); Text("This is taking longer than usual. Your connection may be slow.", fontSize = 15.sp, textAlign = TextAlign.Center, color = Color(0xFFADADB1)) }
                        Spacer(Modifier.height(14.dp))
                        TextButton(onClick = onClose) { Text("Cancel", color = Color.White, fontSize = 17.sp) }
                    }
                }
            }
        }
    }
}
