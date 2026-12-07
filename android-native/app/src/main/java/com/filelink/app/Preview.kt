package com.filelink.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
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

    suspend fun fetch(ctx: Context, session: RoomSession, user: User, id: String, name: String): File = withContext(Dispatchers.IO) {
        val url = Api.downloadUrl(session, id, user)
        val dir = File(ctx.cacheDir, "preview").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }
        val out = File(dir, name.replace('/', '_').replace('\\', '_'))
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("Could not open the file (${c.responseCode})")
            c.inputStream.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        } finally { c.disconnect() }
        out
    }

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
