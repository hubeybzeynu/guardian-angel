package com.filelink.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 1:02:03, or 2 d 1:02:03 for very long recordings. */
internal fun clock(total: Long): String {
    val s = total.coerceAtLeast(0)
    val d = s / 86400
    return (if (d > 0) "$d d " else "") + "%d:%02d:%02d".format((s / 3600) % 24, (s / 60) % 60, s % 60)
}

private fun kindOf(name: String): String = when (name.substringAfterLast('.').lowercase()) {
    "wav", "mp3", "m4a", "aac", "ogg" -> "sound"
    "mp4", "mov", "mkv", "webm" -> "video"
    "jpg", "jpeg", "png", "webp", "gif" -> "picture"
    else -> "file"
}

private fun sizeText(b: Long) = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    else -> "${b / 1024} KB"
}

private fun mimeOf(name: String) = when (name.substringAfterLast('.').lowercase()) {
    "wav" -> "audio/x-wav"; "mp3" -> "audio/mpeg"; "m4a", "aac" -> "audio/mp4"; "ogg" -> "audio/ogg"
    "mp4", "mov" -> "video/mp4"; "webm" -> "video/webm"; "mkv" -> "video/x-matroska"
    "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/jpeg"
}

/** Android 9 and older ask before an app may write to the shared storage. */
internal fun mayStore(ctx: Context) =
    Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

/** Saves sound to Music/FileLink, videos to Movies/FileLink and pictures to Pictures/FileLink, where the phone's own apps find them. */
internal fun storeOnPhone(ctx: Context, name: String, write: (OutputStream) -> Long): String {
    val mime = mimeOf(name)
    val (base, dir) = when (kindOf(name)) {
        "sound" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
        else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
    }
    if (Build.VERSION.SDK_INT >= 29) {
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/FileLink"); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(base, v) ?: throw ApiException("The phone's storage did not accept the file", 500)
        try {
            val n = ctx.contentResolver.openOutputStream(uri)!!.use(write)
            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            Api.store?.addDownload(name, n, uri.toString(), mime)
        } catch (e: Throwable) { ctx.contentResolver.delete(uri, null, null); throw e }
    } else {
        @Suppress("DEPRECATION") val folder = File(Environment.getExternalStoragePublicDirectory(dir), "FileLink").also { it.mkdirs() }
        val f = File(folder, name)
        try {
            val n = f.outputStream().use(write)
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
            Api.store?.addDownload(name, n, Uri.fromFile(f).toString(), mime)
        } catch (e: Throwable) { f.delete(); throw e }
    }
    return "$dir/FileLink"
}

private suspend fun saveFromUrl(ctx: Context, url: String, name: String, size: Long, onPart: (Float) -> Unit): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20_000; c.readTimeout = 60_000
    try {
        if (c.responseCode !in 200..299) throw ApiException("Download failed (${c.responseCode})", c.responseCode)
        val total = c.contentLengthLong.takeIf { it > 0 } ?: size
        storeOnPhone(ctx, name) { out ->
            val buf = ByteArray(64 * 1024); var done = 0L
            c.inputStream.use { inp ->
                while (true) {
                    ensureActive()
                    val n = inp.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) onPart((done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
            done
        }
    } finally { c.disconnect() }
}

/** Everything recorded or captured on one PC, newest first. It comes from the room's storage, so the PC may be off. */
internal suspend fun captures(session: RoomSession, pc: String, folders: List<String> = listOf("/Recordings", "/Screenshots", "/Camera")): List<FileRow> = coroutineScope {
    folders.map { p -> async { runCatching { Api.filesFrom(Api.ls(session, p, null)).second }.getOrDefault(emptyList()) } }.awaitAll().flatten()
        .filter { it.from == pc || it.name.startsWith("$pc ") }.sortedByDescending { it.created }
}

/** One recording as the person made it. Long ones are stored in parts of 10 minutes. */
internal class Capture(val key: String, val name: String, val ext: String, val parts: List<FileRow>) {
    val size = parts.sumOf { it.size }
    val kind = kindOf("x.$ext")
    /** Sound from a PC is 16000 bytes a second after a 58 byte header. */
    val fromPc = " sound " in name && ext == "wav"
    fun partMs(i: Int): Long = if (fromPc) (parts[i].size - 58).coerceAtLeast(0) * 1000 / 16000 else 600_000
    val seconds = if (fromPc) parts.indices.sumOf { partMs(it) } / 1000 else 0
}

private val PART = Regex("^(.*?)(?: part (\\d+))?\\.(\\w+)$")
internal fun groupCaptures(files: List<FileRow>): List<Capture> = files.groupBy { f ->
    val m = PART.find(f.name)
    if (m != null && m.groupValues[2].isNotEmpty()) m.groupValues[1] + "." + m.groupValues[3] else f.id
}.map { (key, l) ->
    val m = PART.find(l[0].name)
    Capture(key, m?.groupValues?.get(1) ?: l[0].name, m?.groupValues?.get(3) ?: "", l.sortedBy { it.name })
}

/** All parts of a sound recording written as one WAV file. */
private suspend fun saveJoined(ctx: Context, session: RoomSession, c: Capture, onPart: (Float) -> Unit): String {
    val urls = c.parts.map { Api.downloadUrl(session, it.id, null) }
    return withContext(Dispatchers.IO) {
        val total = c.size - 58L * c.parts.size
        storeOnPhone(ctx, "${c.name}.${c.ext}") { out ->
            var done = 0L; val buf = ByteArray(64 * 1024)
            urls.forEachIndexed { i, u ->
                val h = URL(u).openConnection() as HttpURLConnection
                h.connectTimeout = 20_000; h.readTimeout = 60_000
                try {
                    if (h.responseCode !in 200..299) throw ApiException("Download failed (${h.responseCode})", h.responseCode)
                    java.io.DataInputStream(h.inputStream).use { inp ->
                        val head = ByteArray(58); inp.readFully(head)
                        if (head[20].toInt() != 7) throw ApiException("The parts of this recording do not fit together", 500)
                        if (i == 0) {
                            val b = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            b.putInt(4, (50 + total).toInt()); b.putInt(46, total.toInt()); b.putInt(54, total.toInt()); out.write(head)
                        }
                        while (true) { ensureActive(); val n = inp.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n; onPart((done.toFloat() / total).coerceIn(0f, 1f)) }
                    }
                } finally { h.disconnect() }
            }
            done + 58
        }
    }
}

private fun oops(e: Throwable) = if (e is ApiException) e.message ?: "That did not work" else "No connection."

/** Saved sounds, videos and pictures: play, save on the phone, delete. A long recording is one row. */
@Composable
internal fun CaptureList(session: RoomSession, files: List<FileRow>, onNote: (String) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = remember(files) { groupCaptures(files) }
    var open by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var part by remember { mutableStateOf(0f) }
    var sure by remember { mutableStateOf<Capture?>(null) }
    var waiting by remember { mutableStateOf<Capture?>(null) }

    fun save(c: Capture) {
        scope.launch {
            busy = c.key; part = 0f
            try {
                val where = if (c.parts.size > 1 && c.fromPc && c.size < 4_000_000_000L) saveJoined(ctx, session, c) { part = it }
                else {
                    var dir = ""
                    c.parts.forEachIndexed { i, f -> dir = saveFromUrl(ctx, Api.downloadUrl(session, f.id, null), if (c.parts.size == 1) "${c.name}.${c.ext}" else f.name, f.size) { part = (i + it) / c.parts.size } }
                    dir
                }
                onNote("Saved in $where")
            } catch (e: CancellationException) { throw e } catch (e: Exception) { onNote(oops(e)) }
            busy = null
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val f = waiting; waiting = null
        if (ok && f != null) save(f) else onNote("Allow storage in the phone's app settings to save recordings.")
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        list.forEach { c ->
            val on = open == c.key
            Surface(shape = RoundedCornerShape(8.dp), color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledIconButton(onClick = { open = if (on) null else c.key }) { Icon(if (on) Icons.Filled.Close else if (c.kind == "picture") Icons.Filled.Image else Icons.Filled.PlayArrow, if (on) "Close" else "Play") }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                            Text((if (c.seconds > 0) clock(c.seconds) + ", " else "") + sizeText(c.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(enabled = busy == null, onClick = { if (mayStore(ctx)) save(c) else { waiting = c; ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) } }) { Icon(Icons.Filled.Download, "Save on this phone") }
                        IconButton(onClick = { sure = c }) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (busy == c.key) { if (part > 0f) LinearProgressIndicator({ part }, Modifier.fillMaxWidth().padding(8.dp)) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(8.dp)) }
                    if (on) PartPlayer(session, c, onNote)
                }
            }
        }
    }
    sure?.let { c ->
        AlertDialog(onDismissRequest = { sure = null }, title = { Text("Delete this recording?") }, text = { Text("${c.name} is removed from the room for everyone.") },
            confirmButton = { TextButton(onClick = {
                sure = null
                scope.launch { try { Api.call("rm", mapOf("items" to c.parts.map { JSONObject().put("kind", "file").put("name", it.name).put("id", it.id) }), session = session); if (open == c.key) open = null; onChanged() } catch (e: Exception) { onNote(oops(e)) } }
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { sure = null }) { Text("Cancel") } })
    }
}

/** Plays the parts of a recording one after the other, as if it were one file. */
@Composable
private fun PartPlayer(session: RoomSession, c: Capture, onNote: (String) -> Unit) {
    var at by remember(c.key) { mutableStateOf(0 to 0) } // part, milliseconds into it
    val url by produceState<Pair<Int, String>?>(null, c.key, at.first) {
        val n = at.first
        value = try { n to Api.downloadUrl(session, c.parts[n].id, null) } catch (e: CancellationException) { throw e } catch (e: Exception) { onNote(oops(e)); null }
    }
    val u = url?.takeIf { it.first == at.first }?.second
    val next = { if (at.first + 1 < c.parts.size) at = at.first + 1 to 0 }
    when (c.kind) {
        "sound" -> SoundPlayer(u, c, at.first, at.second, onNote, next) { p, ms -> at = p to ms }
        "video" -> {
            if (u == null) LoadingRow() else key(u) {
                AndroidView({ x -> VideoView(x).apply { setMediaController(MediaController(x).also { it.setAnchorView(this) }); setVideoURI(Uri.parse(u)); setOnErrorListener { _, _, _ -> onNote("This video could not be played here. Save it and open it with your gallery."); true }; setOnCompletionListener { next() }; setOnPreparedListener { start() } } },
                    Modifier.fillMaxWidth().padding(top = 8.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)), onRelease = { it.stopPlayback() })
            }
            if (c.parts.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = at.first > 0, onClick = { at = at.first - 1 to 0 }) { Icon(Icons.Filled.SkipPrevious, "10 minutes back") }
                Text("Part ${at.first + 1} of ${c.parts.size}", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                IconButton(enabled = at.first + 1 < c.parts.size, onClick = next) { Icon(Icons.Filled.SkipNext, "10 minutes on") }
            }
        }
        else -> if (u == null) LoadingRow() else NetPicture(u)
    }
}

@Composable
private fun NetPicture(url: String) {
    val bmp by produceState<android.graphics.Bitmap?>(null, url) { value = withContext(Dispatchers.IO) { runCatching { URL(url).openStream().use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull() } }
    bmp?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth) } ?: LoadingRow()
}

@Composable
private fun SoundPlayer(url: String?, c: Capture, part: Int, startMs: Int, onNote: (String) -> Unit, onEnd: () -> Unit, onJump: (Int, Int) -> Unit) {
    var ready by remember(url) { mutableStateOf(false) }
    var playing by remember(url) { mutableStateOf(false) }
    var pos by remember(url) { mutableStateOf(startMs) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val mp = remember(url) { url?.let { MediaPlayer() } }
    val ended by rememberUpdatedState(onEnd)
    DisposableEffect(mp) {
        mp?.setOnPreparedListener { ready = true; if (startMs > 0) it.seekTo(startMs); it.start(); playing = true }
        mp?.setOnCompletionListener { playing = false; ended() }
        mp?.setOnErrorListener { _, _, _ -> onNote("This recording could not be played here. Save it and open it with your music app."); playing = false; true }
        if (mp != null && url != null) runCatching { mp.setDataSource(url); mp.prepareAsync() }.onFailure { onNote("This recording could not be opened.") }
        onDispose { mp?.release() }
    }
    LaunchedEffect(playing) { while (playing) { pos = runCatching { mp!!.currentPosition }.getOrDefault(pos); delay(300) } }
    val own = if (ready) runCatching { mp!!.duration }.getOrDefault(0).coerceAtLeast(1).toLong() else 1L
    val before = (0 until part).sumOf { c.partMs(it) }
    val length = (if (c.fromPc) c.seconds * 1000 else own).coerceAtLeast(1)
    val now = drag?.let { (it * length).toLong() } ?: (before + pos)
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(enabled = ready, onClick = { if (playing) mp?.pause() else mp?.start(); playing = !playing }) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play") }
        Slider(drag ?: (now.toFloat() / length).coerceIn(0f, 1f), { drag = it }, Modifier.weight(1f), enabled = ready, onValueChangeFinished = {
            var ms = ((drag ?: 0f) * length).toLong(); var p = 0
            while (p < c.parts.size - 1 && ms >= c.partMs(p)) ms -= c.partMs(p++)
            if (p == part) { pos = ms.toInt(); mp?.seekTo(pos) } else onJump(p, ms.toInt())
            drag = null
        })
        Spacer(Modifier.width(8.dp))
        Text(if (ready) "${clock(now / 1000)} / ${clock(length / 1000)}" else "Loading", style = MaterialTheme.typography.labelSmall)
    }
}

/** Records the PC's microphone, or its screen with the voice, for as long as you like. The PC records: the app and the phone may be closed. */
@Composable
internal fun RecorderCard(session: RoomSession, target: DeviceRow, kind: String, changed: Int = 0) {
    val scope = rememberCoroutineScope()
    var state by remember(target.id, kind) { mutableStateOf<JSONObject?>(null) }
    var files by remember(target.id, kind) { mutableStateOf<List<FileRow>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var voice by remember { mutableStateOf(true) }
    var note by remember(target.id) { mutableStateOf<String?>(null) }
    var seconds by remember(target.id, kind) { mutableStateOf(0L) }
    var round by remember { mutableStateOf(0) }
    val recording = state?.optBoolean("recording") == true

    fun take(s: JSONObject) { state = s; seconds = s.optLong("seconds") }
    LaunchedEffect(target.id, kind, changed) {
        while (true) {
            runCatching { Api.rpc(session, target.id, "recorder", mapOf("op" to "status", "kind" to kind)) }.onSuccess { s ->
                val before = state?.optJSONArray("saved")?.toString(); take(s)
                if (before != s.optJSONArray("saved")?.toString()) round++
            }
            delay(15_000)
        }
    }
    LaunchedEffect(recording) { while (recording) { delay(1000); seconds++ } }
    LaunchedEffect(target.id, kind, round) { files = captures(session, target.name, listOf("/Recordings")).filter { (kindOf(it.name) == "video") == (kind == "screen") } }

    Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (kind == "screen") "Record the screen" else "Record the sound", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val beat by rememberInfiniteTransition(label = "rec").animateFloat(1f, if (recording) 1.35f else 1f, infiniteRepeatable(tween(1200), RepeatMode.Restart), label = "ring")
                Box(contentAlignment = Alignment.Center) {
                    if (recording) Box(Modifier.size(56.dp).scale(beat).clip(CircleShape).background(MaterialTheme.colorScheme.error.copy(alpha = (1.35f - beat).coerceIn(0f, 0.35f))))
                    FilledIconButton(
                        enabled = !busy, modifier = Modifier.size(56.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = if (recording) Color.White else MaterialTheme.colorScheme.error),
                        onClick = {
                            scope.launch {
                                busy = true; note = null
                                try {
                                    take(Api.rpc(session, target.id, "recorder", mapOf("op" to if (recording) "stop" else "start", "kind" to kind, "voice" to voice)))
                                    round++
                                } catch (e: Exception) { note = oops(e).let { if (it.contains("nsupported") || it.contains("Unknown request")) "${target.name} needs the newest FileLink agent to record." else it } }
                                busy = false
                                delay(15_000); round++ // a long last part may still be on its way to the room
                            }
                        },
                    ) { if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Icon(if (recording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord, if (recording) "Stop recording" else "Start recording", Modifier.size(28.dp)) }
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(clock(seconds), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (busy && recording) "Saving the recording" else if (recording) "Recording to the cloud. You can close everything, it goes on." else "Goes straight to the cloud until you stop, even for days.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (kind == "screen") Row(verticalAlignment = Alignment.CenterVertically) { Text("Record voice", Modifier.weight(1f)); Switch(if (recording) state?.optBoolean("voice") ?: voice else voice, { voice = it }, enabled = !recording) }
            (note ?: state?.optString("error")?.ifBlank { null })?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
            AnimatedVisibility(files.isNotEmpty()) { CaptureList(session, files, { note = it }) { round++ } }
        }
    }
}

private val EVENTS = mapOf("Clipboard" to Icons.Filled.ContentPaste, "Command" to Icons.Filled.Terminal, "Power" to Icons.Filled.PowerSettingsNew, "File/Link" to Icons.Filled.UploadFile, "Display" to Icons.Filled.DesktopWindows, "Alert" to Icons.Filled.Warning)
private val QUIET = Regex("helper|update|service|host|agent|crash|broker|daemon|tray|launcher|container|watchdog|runtime|webview|^cmd\\.exe|^node\\.exe|^powershell|^(system|registry|idle|smss|csrss|wininit|winlogon|lsass|dwm|sihost|taskhostw|ctfmon|spoolsv|memory compression|fontdrvhost|searchindexer|lsaiso|securityhealth\\w*)(\\.exe)?$", RegexOption.IGNORE_CASE)

/** The page of one PC: what it is, what is open now, the apps that ran today or this week, what was done from FileLink, and its recordings and pictures. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicePage(session: RoomSession, pc: String, online: Boolean, onControl: (() -> Unit)?, onClose: () -> Unit) {
    var files by remember { mutableStateOf<List<FileRow>?>(null) }
    var tab by remember { mutableStateOf("all") }
    var note by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableStateOf(0) }
    var days by remember { mutableStateOf(1) }
    var all by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pc, round) { files = captures(session, pc) }
    LaunchedEffect(pc, days) {
        data = null; problem = null
        try { data = Api.call("deviceActivity", mapOf("target" to pc, "days" to days), session = session) } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = oops(e) }
    }
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val fmt = remember(days) { java.text.SimpleDateFormat(if (days == 1) "HH:mm" else "EEE HH:mm", java.util.Locale.getDefault()) }
    @Composable fun Head(t: String) = Text(t, Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
    val about by produceState<List<Pair<String, String>>?>(null, pc, online) { if (online) value = runCatching { pcRows(Api.rpc(session, pc, "sysinfo")) }.getOrNull() }
    // Over the whole app, so the list behind it keeps its place.
    androidx.compose.ui.window.Dialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to all devices") }
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Text(pc, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(if (online) "Online" else "Offline", color = if (online) MaterialTheme.colorScheme.tertiary else grey, style = MaterialTheme.typography.bodyMedium)
                }
                if (onControl != null) Button(onClick = onControl) { Text("Control") }
            }
            about?.let { rows ->
                Head("About this PC")
                rows.forEach { (k, v) -> Row { Text(k, Modifier.weight(0.4f), color = grey, style = MaterialTheme.typography.bodyMedium); Text(v, Modifier.weight(0.6f), style = MaterialTheme.typography.bodyMedium) } }
            }
            if (online) OpenNow(session, pc) else Text("This PC is off. What it did before is below.", color = grey)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(1 to "Last 24 hours", 7 to "Last 7 days").forEachIndexed { i, (d, l) -> SegmentedButton(days == d, { days = d }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) } }
            }
            problem?.let { Text(it, color = grey) }
            val a = data
            if (a == null && problem == null) LoadingRow()
            if (a != null) {
                val per = a.optJSONArray("perDay")
                if (days == 7 && per != null && per.length() > 0) {
                    Head("PC in use")
                    val rows = (0 until per.length()).map { per.getJSONObject(it) }; val most = rows.maxOf { it.optDouble("seconds") }.coerceAtLeast(1.0)
                    Row(Modifier.fillMaxWidth().height(130.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        rows.forEach { d ->
                            val s = d.optDouble("seconds"); val grow = remember(d) { Animatable(0f) }
                            LaunchedEffect(d) { grow.animateTo((s / most).toFloat(), tween(450)) }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text((if (s < 36000) "%.1f h" else "%.0f h").format(s / 3600), style = MaterialTheme.typography.labelSmall, color = grey, maxLines = 1)
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.widthIn(max = 40.dp).fillMaxWidth().height((4 + 84 * grow.value).dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary))
                                Spacer(Modifier.height(4.dp))
                                Text(runCatching { java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault()).format(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(d.optString("day"))!!) }.getOrDefault(""), style = MaterialTheme.typography.labelSmall, color = grey)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Head("Apps") }; FilterChip(all, { all = !all }, label = { Text("Background too") }) }
                val apps = a.optJSONObject("apps") ?: JSONObject(); val icons = a.optJSONObject("icons")
                val names = remember(a, all) { apps.keys().asSequence().filter { all || !QUIET.containsMatchIn(it) }.sortedByDescending { apps.getJSONObject(it).optDouble("seconds") }.take(80).toList() }
                if (names.isEmpty()) Text("Nothing yet. It fills in while the PC is on, once its FileLink agent is up to date.", color = grey)
                val top = names.maxOfOrNull { apps.getJSONObject(it).optDouble("seconds") }?.coerceAtLeast(1.0) ?: 1.0
                names.forEach { n ->
                    val o = apps.getJSONObject(n)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBox(icons?.optString(n)?.ifBlank { null }, 36); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row { Text(pretty(n), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium); Text(clock(o.optLong("seconds")), color = grey, style = MaterialTheme.typography.bodyMedium) }
                            LinearProgressIndicator({ (o.optDouble("seconds") / top).toFloat() }, Modifier.fillMaxWidth().padding(vertical = 4.dp))
                            Text("${fmt.format(java.util.Date(o.optLong("first")))} to ${fmt.format(java.util.Date(o.optLong("last")))}", color = grey, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Head("Done from FileLink")
                val ev = a.optJSONArray("events")
                if (ev == null || ev.length() == 0) Text("Nothing in this time.", color = grey)
                for (i in 0 until minOf(ev?.length() ?: 0, 60)) {
                    val e = ev!!.getJSONObject(i)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(EVENTS[e.optString("category")] ?: Icons.Filled.Settings, null, Modifier.size(18.dp), tint = if (e.optString("status") == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp)); Text(e.optString("details"), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(runCatching { fmt.format(java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(e.optString("created_at"))!!) }.getOrDefault(""), color = grey, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Head("Recordings and pictures")
            val saved = files
            if (saved == null) LoadingRow()
            else if (saved.isEmpty()) Text("Nothing saved yet. Record this PC in Control Center, under Audio or Display.", color = grey)
            else {
                Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("all" to "All", "sound" to "Sound", "video" to "Screen", "picture" to "Pictures").forEach { (k, l) ->
                        FilterChip(tab == k, { tab = k }, label = { Text("$l ${groupCaptures(saved.filter { k == "all" || kindOf(it.name) == k }).size}") })
                    }
                }
                Text(sizeText(saved.sumOf { it.size }) + " in the room", color = grey, style = MaterialTheme.typography.bodySmall)
                note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                CaptureList(session, saved.filter { tab == "all" || kindOf(it.name) == tab }, { note = it }) { round++ }
            }
        }
    } }
}
