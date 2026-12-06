package com.filelink.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** PCM that is being collected for a recording. */
private class Sink(var rate: Int = 16000, var channels: Int = 1) {
    val pcm = ByteArrayOutputStream()
    var set = false
    @Synchronized fun addPcm(b: ByteArray, n: Int = b.size) { pcm.write(b, 0, n) }
    /** A WAV from the PC: take its sound and remember its format. */
    @Synchronized fun addWav(w: ByteArray) {
        if (w.size < 44) return
        val bb = ByteBuffer.wrap(w).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12; var dataAt = -1; var dataLen = 0
        while (pos + 8 <= w.size) {
            val id = String(w, pos, 4); val len = bb.getInt(pos + 4)
            if (id == "fmt " && pos + 24 <= w.size && !set) { channels = bb.getShort(pos + 10).toInt().coerceAtLeast(1); rate = bb.getInt(pos + 12); set = true }
            if (id == "data") { dataAt = pos + 8; dataLen = if (len <= 0 || dataAt + len > w.size) w.size - dataAt else len; break }
            pos += 8 + len
        }
        if (dataAt > 0) pcm.write(w, dataAt, dataLen)
    }
    val seconds get() = pcm.size() / (rate * 2 * channels).coerceAtLeast(1)
    fun wav(): ByteArray {
        val d = pcm.toByteArray()
        val bb = ByteBuffer.allocate(44 + d.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt(36 + d.size).put("WAVE".toByteArray()).put("fmt ".toByteArray())
            .putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
            .put("data".toByteArray()).putInt(d.size).put(d)
        return bb.array()
    }
}

private fun saveRecording(ctx: Context, label: String, sink: Sink): String? {
    if (sink.pcm.size() < 2000) return null
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
    val name = "FileLink-$label-$stamp.wav"
    val bytes = sink.wav()
    val uri: Uri? = if (Build.VERSION.SDK_INT >= 29) {
        val v = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FileLink")
        }
        ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)?.also { u -> ctx.contentResolver.openOutputStream(u)?.use { it.write(bytes) } }
    } else {
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!.also { it.mkdirs() }
        val f = File(dir, name); f.writeBytes(bytes)
        runCatching { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f) }.getOrNull()
    }
    Api.store?.addDownload(name, bytes.size.toLong(), uri?.toString() ?: "", "audio/wav")
    return name
}

private fun hasMic(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private fun wavOf16(pcm: ByteArray, len: Int, rate: Int): ByteArray {
    val bb = ByteBuffer.allocate(44 + len).order(ByteOrder.LITTLE_ENDIAN)
    bb.put("RIFF".toByteArray()).putInt(36 + len).put("WAVE".toByteArray()).put("fmt ".toByteArray())
        .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        .put("data".toByteArray()).putInt(len).put(pcm, 0, len)
    return bb.array()
}

@Composable
fun AudioSection(session: RoomSession, target: DeviceRow?) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf<String?>(null) }       // null, "listen", "talk", "call"
    var muted by remember { mutableStateOf(false) }
    var speaker by remember { mutableStateOf(false) }
    var recListen by remember { mutableStateOf(false) }
    var recSpeak by remember { mutableStateOf(false) }
    var recCall by remember { mutableStateOf(false) }
    var secs by remember { mutableStateOf(0) }
    val mutedNow by rememberUpdatedState(muted)
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) note = "⚠ Microphone permission is needed to talk. Allow it in the phone's app settings." }

    fun begin(m: String) {
        if ((m == "talk" || m == "call") && !hasMic(ctx)) { askMic.launch(Manifest.permission.RECORD_AUDIO); return }
        note = null; secs = 0; mode = m
    }
    fun end() { mode = null }

    // One job per active mode. It receives (PC microphone) and/or sends (phone microphone), and saves recordings when it ends.
    LaunchedEffect(mode, target.id) {
        val m = mode ?: return@LaunchedEffect
        val wantRec = when (m) { "listen" -> recListen; "talk" -> recSpeak; else -> recCall }
        val incoming = Sink(); val outgoing = Sink()
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val oldMode = am.mode; val oldSpeaker = am.isSpeakerphoneOn
        if (m == "call") { am.mode = AudioManager.MODE_IN_COMMUNICATION; am.isSpeakerphoneOn = speaker }
        val tick = launch { while (true) { delay(1000); secs++ } }
        try {
            coroutineScope {
                if (m == "listen" || m == "call") launch {
                    // Hear the PC: record 2 seconds there, play it here, again and again.
                    while (isActive) {
                        val r = Api.rpc(session, target.id, "micRecord", mapOf("seconds" to 2))
                        val wav = r.optString("wav")
                        if (wav.isBlank()) { note = "⚠ " + r.optString("error").ifBlank { "The PC sent no sound. Is a microphone connected and allowed in Windows privacy settings?" }; end(); break }
                        val bytes = android.util.Base64.decode(wav, android.util.Base64.DEFAULT)
                        if (wantRec) incoming.addWav(bytes)
                        val f = File(ctx.cacheDir, "pc-listen.wav"); f.writeBytes(bytes)
                        val done = CompletableDeferred<Unit>()
                        val mp = MediaPlayer()
                        try {
                            if (m == "call") mp.setAudioStreamType(AudioManager.STREAM_VOICE_CALL)
                            mp.setDataSource(f.absolutePath); mp.setOnCompletionListener { done.complete(Unit) }; mp.setOnErrorListener { _, _, _ -> done.complete(Unit); true }
                            mp.prepare(); mp.start(); done.await()
                        } finally { mp.release() }
                    }
                }
                if (m == "talk" || m == "call") {
                    val rate = 16000
                    val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
                    val src = if (m == "call") MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
                    val rec = AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
                    outgoing.rate = rate; outgoing.channels = 1; outgoing.set = true
                    val queue = Channel<ByteArray>(3, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
                    // Sender: plays each phone clip on the PC, in order.
                    launch(Dispatchers.IO) {
                        for (w in queue) {
                            try {
                                val r = Api.rpc(session, target.id, "playAudio", mapOf("wav" to android.util.Base64.encodeToString(w, android.util.Base64.NO_WRAP)))
                                val er = r.optString("error"); if (er.isNotBlank()) { note = "⚠ $er"; end(); break }
                            } catch (e: CancellationException) { throw e } catch (e: Exception) { note = "⚠ " + (if (e is ApiException) e.message else "No connection."); end(); break }
                        }
                    }
                    launch(Dispatchers.IO) {
                        val chunk = ByteArray(rate * 2 * 2)   // 2 seconds
                        val buf = ByteArray(minBuf)
                        var filled = 0
                        try {
                            rec.startRecording()
                            while (isActive) {
                                val n = rec.read(buf, 0, buf.size)
                                if (n <= 0) continue
                                val take = minOf(n, chunk.size - filled)
                                System.arraycopy(buf, 0, chunk, filled, take); filled += take
                                if (filled >= chunk.size) {
                                    val silent = mutedNow
                                    val out = if (silent) ByteArray(chunk.size) else chunk.copyOf()
                                    if (wantRec && !silent) outgoing.addPcm(out)
                                    if (!silent) queue.trySend(wavOf16(out, out.size, rate))
                                    filled = 0
                                }
                            }
                        } finally { runCatching { rec.stop() }; rec.release(); queue.close() }
                    }
                }
            }
        } catch (e: CancellationException) { /* ended */ }
        catch (e: Exception) { note = "⚠ " + (if (e is ApiException) e.message else "No connection."); }
        finally {
            tick.cancel()
            if (m == "call") { am.mode = oldMode; am.isSpeakerphoneOn = oldSpeaker }
            if (wantRec) withContext(NonCancellable) {
                val a = saveRecording(ctx, "PC-audio", incoming); val b = saveRecording(ctx, "my-voice", outgoing)
                val saved = listOfNotNull(a, b)
                if (saved.isNotEmpty()) note = "Saved ${saved.joinToString(" and ")} in Downloads"
            }
        }
    }
    DisposableEffect(Unit) { onDispose { mode = null } }

    fun mmss(s: Int) = "%d:%02d".format(s / 60, s % 60)
    @Composable fun RecRow(on: Boolean, set: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FiberManualRecord, null, tint = if (on) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp)); Text("Record", Modifier.weight(1f)); Switch(on, set, enabled = mode == null)
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        note?.let { Text(it, color = if (it.startsWith("⚠")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium) }

        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Call, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp)); Text("Call ${target.name}", fontWeight = FontWeight.SemiBold) }
                Text("Talk and listen at the same time. Your voice plays on the PC and its microphone plays here, in short pieces.", style = MaterialTheme.typography.bodySmall)
                if (mode == "call") {
                    Text("In call · ${mmss(secs)}", fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(muted, { muted = !muted }, label = { Text(if (muted) "Muted" else "Mute") }, leadingIcon = { Icon(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, null, Modifier.size(18.dp)) })
                        FilterChip(speaker, { speaker = !speaker; (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isSpeakerphoneOn = speaker }, label = { Text("Speaker") }, leadingIcon = { Icon(Icons.Filled.VolumeUp, null, Modifier.size(18.dp)) })
                    }
                    LoadingRow()
                }
                RecRow(recCall) { recCall = it }
                Button(
                    enabled = mode == null || mode == "call", modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp),
                    colors = if (mode == "call") ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
                    onClick = { if (mode == "call") end() else begin("call") },
                ) { Icon(if (mode == "call") Icons.Filled.CallEnd else Icons.Filled.Call, null); Spacer(Modifier.width(8.dp)); Text(if (mode == "call") "End call" else "Start call") }
            }
        }

        Text("Listen", fontWeight = FontWeight.SemiBold)
        Text("Hear what the microphone of ${target.name} picks up, in short pieces.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        RecRow(recListen) { recListen = it }
        Button(enabled = mode == null || mode == "listen", modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp), onClick = { if (mode == "listen") end() else begin("listen") }) {
            Icon(if (mode == "listen") Icons.Filled.Stop else Icons.Filled.Hearing, null); Spacer(Modifier.width(8.dp)); Text(if (mode == "listen") "Stop listening (${mmss(secs)})" else "Listen to PC")
        }
        if (mode == "listen") LoadingRow()
        HorizontalDivider()

        Text("Speak on the PC", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(text, { text = it }, label = { Text("What should the PC say?") }, minLines = 3, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(
            enabled = !busy && text.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp),
            onClick = {
                scope.launch {
                    busy = true
                    note = try {
                        val r = Api.rpc(session, target.id, "speak", mapOf("text" to text.trim()))
                        val er = r.optString("error"); if (er.isNotBlank()) throw ApiException(er, 500)
                        "Spoken on ${target.name}"
                    } catch (e: Exception) { "⚠ " + (if (e is ApiException) e.message else "No connection.") }
                    busy = false
                }
            },
        ) { Icon(Icons.Filled.RecordVoiceOver, null); Spacer(Modifier.width(8.dp)); Text("Speak this text") }
        if (busy) LoadingRow()
        Text("Or talk with your own voice", color = MaterialTheme.colorScheme.onSurfaceVariant)
        RecRow(recSpeak) { recSpeak = it }
        OutlinedButton(enabled = mode == null || mode == "talk", modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp), onClick = { if (mode == "talk") end() else begin("talk") }) {
            Icon(if (mode == "talk") Icons.Filled.Stop else Icons.Filled.Mic, null); Spacer(Modifier.width(8.dp)); Text(if (mode == "talk") "Stop talking (${mmss(secs)})" else "Talk to PC")
        }
        if (mode == "talk") LoadingRow()
    }
}
