package com.filelink.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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

    // ---- background download: lives for the whole app process, so rotating or leaving the screen never restarts it ----
    private val bg = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    var found by mutableStateOf<Info?>(null)
    var ready by mutableStateOf<File?>(null)
    var progress by mutableStateOf<Float?>(null)
    var error by mutableStateOf<String?>(null)

    private fun apkFile(ctx: Context, info: Info): File = File(File(ctx.cacheDir, "updates").apply { mkdirs() }, "FileLink-${info.name}.apk")

    private fun sha(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(64 * 1024); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** A finished, undamaged download of this version that is already on the phone. */
    fun cached(ctx: Context, info: Info): File? {
        val f = apkFile(ctx, info)
        return if (f.exists() && f.length() > 0 && (info.sha256.isBlank() || sha(f).equals(info.sha256, true))) f else null
    }

    /** Starts the download once. Safe to call again: it never restarts a running or finished download. */
    fun startDownload(ctx0: Context, info: Info) {
        val ctx = ctx0.applicationContext
        found = info
        if (ready != null || job?.isActive == true) return
        error = null
        job = bg.launch {
            try {
                val have = cached(ctx, info)
                if (have != null) { ready = have; return@launch }
                progress = 0f
                val f = download(ctx, info) { got, total, p -> progress = p; UpdateNotice.progress(ctx, info.name, got, total) }
                progress = null; ready = f
                UpdateNotice.ready(ctx, info.name)
            } catch (e: Exception) {
                progress = null; error = e.message ?: "Could not download the update"; UpdateNotice.clear(ctx)
            }
        }
    }

    fun retry(ctx: Context) { found?.let { error = null; startDownload(ctx, it) } }

    suspend fun download(ctx: Context, info: Info, onProgress: (Long, Long, Float) -> Unit): File = withContext(Dispatchers.IO) {
        val out = apkFile(ctx, info)
        out.parentFile?.listFiles()?.forEach { if (it != out) it.delete() }
        val tmp = File(out.parentFile, out.name + ".part")
        val c = URL("$BASE/FileLink.apk?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 60000
            if (c.responseCode != 200) throw java.io.IOException("Could not download the update (${c.responseCode})")
            val total = c.contentLengthLong
            val md = MessageDigest.getInstance("SHA-256")
            var got = 0L; var last = 0L
            c.inputStream.use { i -> tmp.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    o.write(buf, 0, n); md.update(buf, 0, n); got += n
                    val t = System.currentTimeMillis()
                    if (t - last > 400) { last = t; onProgress(got, total, if (total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else 0f) }
                }
            } }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (info.sha256.isNotBlank() && !hex.equals(info.sha256, true)) { tmp.delete(); throw java.io.IOException("The downloaded update is damaged. Try again.") }
            out.delete(); tmp.renameTo(out)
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
            return "NEEDS_PERMISSION"
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return null
    }
}

/** Shows the update download in the notification bar: size and progress, then "ready to install". */
object UpdateNotice {
    private const val CH = "updates"; private const val ID = 9
    private fun mb(b: Long) = "%.1f".format(b / 1048576.0)

    private fun ensure(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) ctx.getSystemService(android.app.NotificationManager::class.java)
            .createNotificationChannel(android.app.NotificationChannel(CH, "App updates", android.app.NotificationManager.IMPORTANCE_LOW))
    }
    private fun open(ctx: Context) = android.app.PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
    )
    fun progress(ctx: Context, name: String, got: Long, total: Long) {
        if (!Notifier.canPost(ctx)) return
        ensure(ctx)
        val pct = if (total > 0) (got * 100 / total).toInt() else 0
        val text = if (total > 0) "${mb(got)} of ${mb(total)} MB · $pct%" else "${mb(got)} MB"
        androidx.core.app.NotificationManagerCompat.from(ctx).notify(ID, androidx.core.app.NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("Downloading FileLink $name").setContentText(text)
            .setProgress(100, pct, total <= 0).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(ctx)).build())
    }
    fun ready(ctx: Context, name: String) {
        if (!Notifier.canPost(ctx)) return
        ensure(ctx)
        androidx.core.app.NotificationManagerCompat.from(ctx).notify(ID, androidx.core.app.NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("FileLink $name is ready").setContentText("Tap to install the update")
            .setAutoCancel(true).setContentIntent(open(ctx)).build())
    }
    fun clear(ctx: Context) { androidx.core.app.NotificationManagerCompat.from(ctx).cancel(ID) }
}

/**
 * Looks for a newer version when the app opens, downloads it quietly in the background (see the notification),
 * and only then shows "update ready". Allowing installs in Settings does not download it again.
 */
@Composable
fun UpdatePrompt(force: Int = 0) {
    val ctx = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var autoOn by remember { mutableStateOf(Updater.auto()) }
    var waitingPermission by remember { mutableStateOf(false) }
    var autoTried by remember { mutableStateOf(false) }

    fun tryInstall(f: File) {
        if (!Updater.sameKey(ctx, f)) { message = "This build is signed with a different key, so Android cannot update in place. Uninstall FileLink once, then install it; later updates will keep your data."; return }
        val r = Updater.install(ctx, f)
        if (r == "NEEDS_PERMISSION") { waitingPermission = true; message = "Allow FileLink to install updates, then come back here. The update is already downloaded." }
        else if (r != null) message = r else { message = null; UpdateNotice.clear(ctx) }
    }

    LaunchedEffect(force) {
        if (Updater.fromPlay(ctx)) return@LaunchedEffect
        val found = Updater.check(ctx) ?: return@LaunchedEffect
        Updater.startDownload(ctx, found)
    }
    // Back from the "allow installs" screen: install the file we already have.
    val owner = remember(ctx) { var c = ctx; while (c is android.content.ContextWrapper && c !is androidx.lifecycle.LifecycleOwner) c = c.baseContext; c as? androidx.lifecycle.LifecycleOwner }
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && waitingPermission) {
                val ok = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()
                val f = Updater.ready
                if (ok && f != null) { waitingPermission = false; tryInstall(f) }
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }
    val f = Updater.ready
    val i = Updater.found
    // Install updates automatically: open the installer as soon as the download is finished.
    LaunchedEffect(f) { if (f != null && autoOn && !autoTried) { autoTried = true; tryInstall(f) } }

    if (i != null && Updater.error != null && !dismissed) AlertDialog(
        onDismissRequest = { dismissed = true },
        title = { Text("Update could not download") },
        text = { Text(Updater.error ?: "") },
        confirmButton = { TextButton(onClick = { Updater.retry(ctx) }) { Text("Try again") } },
        dismissButton = { TextButton(onClick = { dismissed = true }) { Text("Later") } },
    )
    else if (i != null && f != null && !dismissed) AlertDialog(
        onDismissRequest = { dismissed = true },
        title = { Text("Update ready") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("FileLink ${i.name} is downloaded. It installs over this version, so your rooms, devices and sign-in stay.")
                if (i.notes.isNotBlank()) Text(i.notes, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Switch(autoOn, { autoOn = it; Updater.setAuto(it) }); Spacer(Modifier.width(10.dp)); Text("Install updates automatically", style = MaterialTheme.typography.bodyMedium)
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { tryInstall(f) }) { Text("Install") } },
        dismissButton = { TextButton(onClick = { dismissed = true }) { Text("Later") } },
    )
}

/** The "Check for updates" control in About: shows loading, then "up to date", or the new version with its download progress. */
@Composable
fun UpdateChecker() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("idle") } // idle, checking, latest, found, failed
    var msg by remember { mutableStateOf<String?>(null) }
    val installed = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    fun run() {
        state = "checking"; msg = null
        scope.launch {
            val t0 = System.currentTimeMillis()
            val found = Updater.check(ctx)
            val wait = 900 - (System.currentTimeMillis() - t0)
            if (wait > 0) kotlinx.coroutines.delay(wait)
            if (found == null) { state = "latest"; return@launch }
            state = "found"
            Updater.startDownload(ctx, found)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        when (state) {
            "checking" -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ClaudeSpinner(Modifier.size(22.dp), strokeWidth = 2.5.dp); Spacer(Modifier.width(12.dp)); Text("Checking for updates…")
            }
            "latest" -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                Text("You have the latest version${if (installed.isNotBlank()) " (v$installed)" else ""}.")
            }
            "found" -> {
                val i = Updater.found
                val f = Updater.ready
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("New update available${i?.let { ": v${it.name}" } ?: ""}", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        if (i != null && i.notes.isNotBlank()) Text(i.notes, style = MaterialTheme.typography.bodySmall)
                        when {
                            Updater.error != null -> { Text(Updater.error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); TextButton(onClick = { Updater.retry(ctx) }) { Text("Try again") } }
                            f != null -> {
                                Button(onClick = {
                                    if (!Updater.sameKey(ctx, f)) msg = "This build is signed with a different key. Uninstall FileLink once, then install it."
                                    else when (val r = Updater.install(ctx, f)) { "NEEDS_PERMISSION" -> msg = "Allow FileLink to install updates, then tap Install again. The update is already downloaded."; null -> msg = null; else -> msg = r }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Install") }
                                msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                            }
                            else -> {
                                val p = Updater.progress
                                Text(if (p == null) "Starting the download…" else "Downloading… ${(p * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                                if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = { run() }, enabled = state != "checking", shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)) { Text("Check for updates") }
    }
}
