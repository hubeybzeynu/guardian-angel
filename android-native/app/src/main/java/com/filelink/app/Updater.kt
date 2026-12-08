package com.filelink.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** In-app updates: the new APK is installed over the old one, so settings, rooms and sign-in stay. */
object Updater {
    private const val BASE = "https://raw.githubusercontent.com/hubeybzeynu/guardian-angel/main/android"

    class Info(val code: Int, val name: String, val sha256: String, val notes: String)

    fun installedCode(ctx: Context): Int = runCatching {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toInt() else @Suppress("DEPRECATION") p.versionCode
    }.getOrDefault(0)

    /** Installed from Google Play? Then Play does the updating. */
    fun fromPlay(ctx: Context): Boolean = runCatching {
        val i = if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
        i == "com.android.vending"
    }.getOrDefault(false)

    fun auto(): Boolean = Api.store?.getString("autoUpdate") != "0"
    fun setAuto(on: Boolean) { Api.store?.putString("autoUpdate", if (on) "1" else "0") }

    suspend fun check(ctx: Context): Info? = withContext(Dispatchers.IO) {
        val c = URL("$BASE/version.json?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 8000
            if (c.responseCode != 200) return@withContext null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val code = j.optInt("versionCode")
            if (code > installedCode(ctx)) Info(code, j.optString("versionName"), j.optString("sha256"), j.optString("notes")) else null
        } catch (e: Exception) { null } finally { c.disconnect() }
    }

    suspend fun download(ctx: Context, info: Info, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "FileLink-${info.name}.apk")
        val c = URL("$BASE/FileLink.apk?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 60000
            if (c.responseCode != 200) throw java.io.IOException("Could not download the update (${c.responseCode})")
            val total = c.contentLengthLong
            val md = MessageDigest.getInstance("SHA-256")
            var got = 0L
            c.inputStream.use { i -> out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    o.write(buf, 0, n); md.update(buf, 0, n); got += n
                    if (total > 0) onProgress((got.toFloat() / total).coerceIn(0f, 1f))
                }
            } }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (info.sha256.isNotBlank() && !hex.equals(info.sha256, true)) { out.delete(); throw java.io.IOException("The downloaded update is damaged. Try again.") }
        } finally { c.disconnect() }
        out
    }

    @Suppress("DEPRECATION")
    private fun certs(pi: android.content.pm.PackageInfo?): Set<String> {
        if (pi == null) return emptySet()
        val list = if (Build.VERSION.SDK_INT >= 28) {
            val si = pi.signingInfo
            (si?.apkContentsSigners?.toList().orEmpty()) + (si?.signingCertificateHistory?.toList().orEmpty())
        } else pi.signatures?.toList().orEmpty()
        return list.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()
    }

    /**
     * False only when we can read both keys and they clearly differ. If Android will not show us the
     * new file's key, we let the installer decide instead of blocking a good update.
     */
    @Suppress("DEPRECATION")
    fun sameKey(ctx: Context, apk: File): Boolean = runCatching {
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val mine = certs(ctx.packageManager.getPackageInfo(ctx.packageName, flag))
        val theirs = certs(ctx.packageManager.getPackageArchiveInfo(apk.path, flag))
        mine.isEmpty() || theirs.isEmpty() || mine.intersect(theirs).isNotEmpty()
    }.getOrDefault(true)

    fun install(ctx: Context, apk: File): String? {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Allow FileLink to install updates, then tap Update again."
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return null
    }
}

/** Looks for a newer version when the app opens and offers to install it over the current one. */
@Composable
fun UpdatePrompt(force: Int = 0) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<Updater.Info?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var autoOn by remember { mutableStateOf(Updater.auto()) }
    LaunchedEffect(force) {
        if (Updater.fromPlay(ctx)) return@LaunchedEffect
        val found = Updater.check(ctx) ?: return@LaunchedEffect
        info = found
        if (Updater.auto()) {
            // Auto update: download quietly, then open the installer; Android only asks you to tap Install.
            try {
                progress = 0f
                val f = Updater.download(ctx, found) { progress = it }
                progress = null
                if (Updater.sameKey(ctx, f)) { Updater.install(ctx, f)?.let { message = it }; if (message == null) dismissed = true }
                else message = "This build is signed with a different key, so Android cannot update in place. Uninstall FileLink once, then install it; later updates will keep your data."
            } catch (e: Exception) { progress = null; message = e.message ?: "Update failed" }
        }
    }
    val i = info
    if (i != null && !dismissed) AlertDialog(
        onDismissRequest = { if (progress == null) dismissed = true },
        title = { Text("Update available") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("FileLink ${i.name} is ready. It installs over this version, so your rooms, devices and sign-in stay.")
                if (i.notes.isNotBlank()) Text(i.notes, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Switch(autoOn, { autoOn = it; Updater.setAuto(it) }); Spacer(Modifier.width(10.dp)); Text("Update automatically", style = MaterialTheme.typography.bodyMedium)
                }
                progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = progress == null, onClick = {
                scope.launch {
                    message = null; progress = 0f
                    try {
                        val f = Updater.download(ctx, i) { progress = it }
                        progress = null
                        if (!Updater.sameKey(ctx, f)) message = "This build is signed with a different key, so Android cannot update in place. Uninstall FileLink once, then install it; later updates will keep your data."
                        else Updater.install(ctx, f)?.let { message = it }
                    } catch (e: Exception) { progress = null; message = e.message ?: "Update failed" }
                }
            }) { Text(if (progress == null) "Update" else "Downloading…") }
        },
        dismissButton = { TextButton(enabled = progress == null, onClick = { dismissed = true }) { Text("Later") } },
    )
}
