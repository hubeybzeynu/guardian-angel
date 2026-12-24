package com.filelink.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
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
    storeOnPhone(ctx, name) { it.write(bytes); bytes.size.toLong() }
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

    val askStore = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) note = "⚠ Allow storage in the phone's app settings to save recordings." }
    // Speaker volume of the PC; null when it cannot be read.
    var pcVolume by remember(target.id) { mutableStateOf<Float?>(null) }
    LaunchedEffect(target.id) { runCatching { Api.rpc(session, target.id, "volume") }.onSuccess { if (it.has("level")) pcVolume = it.optDouble("level").toFloat() } }
    val volumeNow = remember { java.util.concurrent.atomic.AtomicReference(1f) }
    var myVolume by remember { mutableStateOf(1f) }

    var recRound by remember { mutableStateOf(0) }

    fun begin(m: String) {
        val rec = when (m) { "listen" -> recListen; "talk" -> recSpeak; else -> recCall }
        if (rec && !mayStore(ctx)) { askStore.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return }
        if ((m == "talk" || m == "call") && !hasMic(ctx)) { askMic.launch(Manifest.permission.RECORD_AUDIO); return }
        note = null; secs = 0; stopped = false; mode = m
    }
    var stopped by remember { mutableStateOf(false) }
    fun end() { stopped = true; mode = null }

    // One job per active mode. It receives (PC microphone) and/or sends (phone microphone), and saves recordings when it ends.
    LaunchedEffect(mode, target.id) {
        val m = mode ?: return@LaunchedEffect
        val wantRec = when (m) { "listen" -> recListen; "talk" -> recSpeak; else -> recCall }
        val incoming = Sink(); val outgoing = Sink()
        // The PC records straight to the cloud and goes on when the app is closed. Only an older agent makes the phone do it.
        var onPc = false
        if (wantRec && m != "talk") {
            onPc = try { Api.rpc(session, target.id, "recorder", mapOf("op" to "start", "kind" to "sound")).optBoolean("recording") } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            recRound++
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val oldMode = am.mode; val oldSpeaker = am.isSpeakerphoneOn
        if (m == "call") { am.mode = AudioManager.MODE_IN_COMMUNICATION; am.isSpeakerphoneOn = speaker }
        val tick = launch { while (true) { delay(1000); secs++ } }
        try {
            coroutineScope {
                if (m == "listen" || m == "call") launch {
                    // Hear the PC: record 2 seconds there, play it here, again and again.
                    // One piece is fetched while the last one plays, so the voice does not stop in between.
                    val pieces = Channel<ByteArray>(3, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
                    launch { for (bytes in pieces) {
                        val f = File(ctx.cacheDir, "pc-listen.wav"); f.writeBytes(bytes)
                        val done = CompletableDeferred<Unit>()
                        val mp = MediaPlayer()
                        try {
                            if (m == "call") mp.setAudioStreamType(AudioManager.STREAM_VOICE_CALL)
                            mp.setDataSource(f.absolutePath); mp.setOnCompletionListener { done.complete(Unit) }; mp.setOnErrorListener { _, _, _ -> done.complete(Unit); true }
                            mp.prepare(); volumeNow.get().let { mp.setVolume(it, it) }; mp.start(); done.await()
                        } finally { mp.release() }
                    } }
                    while (isActive) {
                        val r = Api.rpc(session, target.id, "micRecord", mapOf("seconds" to 2, "stream" to true))
                        val wav = r.optString("wav")
                        if (wav.isBlank()) { note = "⚠ " + r.optString("error").ifBlank { "The PC sent no sound. Is a microphone connected and allowed in Windows privacy settings?" }; end(); break }
                        val bytes = android.util.Base64.decode(wav, android.util.Base64.DEFAULT)
                        if (wantRec && !onPc) incoming.addWav(bytes)
                        if (bytes.size > 100) pieces.send(bytes)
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
            // Stopped by hand: the recording ends too. When the app is closed, it goes on in the cloud.
            if (onPc && stopped) withContext(NonCancellable) { runCatching { Api.rpc(session, target.id, "recorder", mapOf("op" to "stop", "kind" to "sound")) }; recRound++; note = "The recording is saved in the cloud." }
            if (wantRec) withContext(NonCancellable) {
                val a = saveRecording(ctx, "PC-audio", incoming); val b = saveRecording(ctx, "my-voice", outgoing)
                val saved = listOfNotNull(a, b)
                if (saved.isNotEmpty()) note = "Saved ${saved.joinToString(" and ")} in Music/FileLink. Play it here or in your music app."
            }
        }
    }
    DisposableEffect(Unit) { onDispose { mode = null } }

    fun mmss(s: Int) = clock(s.toLong())
    @Composable fun RecRow(on: Boolean, set: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FiberManualRecord, null, tint = if (on) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp)); Text("Record", Modifier.weight(1f)); Switch(on, set, enabled = mode == null)
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        note?.let {
            val bad = it.startsWith("⚠")
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bad) { Icon(Icons.Filled.Warning, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(8.dp)) }
                Text(it.removePrefix("⚠").trim(), color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            }
        }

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

        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(16.dp)) {
                Text("Volume on this phone: ${(myVolume * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                Slider(myVolume, { myVolume = it; volumeNow.set(it) })
                val v = pcVolume
                Text(if (v == null) "Volume on ${target.name}: not available" else "Volume on ${target.name}: ${v.toInt()}%", style = MaterialTheme.typography.bodyMedium)
                Slider(v ?: 0f, { pcVolume = it }, enabled = v != null, valueRange = 0f..100f, onValueChangeFinished = {
                    scope.launch { runCatching { Api.rpc(session, target.id, "volume", mapOf("level" to (pcVolume ?: 50f).toInt(), "mute" to false)) }.onFailure { note = "⚠ " + (it.message ?: "No connection.") } }
                })
            }
        }
        RecorderCard(session, target, "sound", recRound)
        PlayFileCard(session, target) { note = it }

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


/** Any song or video on the phone: its sound is turned into WAV, sent in pieces and played on the PC. */
@Composable
private fun PlayFileCard(session: RoomSession, target: DeviceRow, onNote: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember(target.id) { mutableStateOf<String?>(null) }
    var part by remember { mutableStateOf<Float?>(null) }
    var on by remember(target.id) { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) job = scope.launch {
            try {
                status = "Preparing the sound"; part = 0f
                val wav = withContext(Dispatchers.IO) { decodeToWav(ctx, uri) }
                val id = java.util.UUID.randomUUID().toString(); var at = 0; val step = 700_000
                while (at < wav.size) {
                    status = "Sending"; part = at.toFloat() / wav.size
                    val n = minOf(step, wav.size - at)
                    Api.rpc(session, target.id, "media", mapOf("op" to "chunk", "id" to id, "offset" to at, "data" to android.util.Base64.encodeToString(wav, at, n, android.util.Base64.NO_WRAP)))
                    at += n
                }
                Api.rpc(session, target.id, "media", mapOf("op" to "play", "id" to id))
                status = "Playing on ${target.name}"; on = true; paused = false
            } catch (e: CancellationException) { status = null } catch (e: Exception) { status = null; onNote("⚠ " + (e.message ?: "The file could not be played.")) }
            part = null
        }
    }
    fun op(o: String) = scope.launch { runCatching { Api.rpc(session, target.id, "media", mapOf("op" to o)) }.onFailure { onNote("⚠ " + (it.message ?: "No connection.")) } }
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Play a file on the PC", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            status?.let { Text(it) }
            part?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (part != null) OutlinedButton(onClick = { job?.cancel(); part = null }) { Text("Cancel") }
                else Button(onClick = { pick.launch(arrayOf("audio/*", "video/*")) }) { Icon(Icons.Filled.MusicNote, null); Spacer(Modifier.width(8.dp)); Text("Choose a file") }
                if (on && part == null) {
                    OutlinedButton(onClick = { op(if (paused) "resume" else "pause"); paused = !paused }) { Text(if (paused) "Continue" else "Pause") }
                    OutlinedButton(onClick = { op("stop"); on = false; status = null }) { Text("Stop") }
                }
            }
        }
    }
}

/** The first sound track of a file as mono 16-bit WAV at 22 kHz, up to 20 minutes. */
private fun decodeToWav(ctx: Context, uri: android.net.Uri): ByteArray {
    val ex = android.media.MediaExtractor()
    ex.setDataSource(ctx, uri, null)
    try {
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw ApiException("This file has no sound.", 400)
        val fmt = ex.getTrackFormat(track)
        if (fmt.containsKey(android.media.MediaFormat.KEY_DURATION) && fmt.getLong(android.media.MediaFormat.KEY_DURATION) > 20L * 60_000_000) throw ApiException("Choose a file of 20 minutes or less.", 400)
        ex.selectTrack(track)
        val codec = android.media.MediaCodec.createDecoderByType(fmt.getString(android.media.MediaFormat.KEY_MIME)!!)
        var rate = fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
        val out = ByteArrayOutputStream(); val want = 22050; var next = 0.0; var count = 0L
        codec.configure(fmt, null, null, 0); codec.start()
        try {
            val info = android.media.MediaCodec.BufferInfo(); var fed = false; var ended = false
            while (!ended) {
                if (!fed) { val i = codec.dequeueInputBuffer(10_000); if (i >= 0) { val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0); if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() } } }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { rate = codec.outputFormat.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE); ch = codec.outputFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) }
                else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN); b.position(info.offset); b.limit(info.offset + info.size); val s = b.asShortBuffer(); val frames = s.remaining() / ch; val step = rate.toDouble() / want
                    for (k in 0 until frames) { if (count + k >= next) { var sum = 0; for (c in 0 until ch) sum += s.get(k * ch + c); val v = sum / ch; out.write(v and 255); out.write((v shr 8) and 255); next += step } }
                    count += frames; codec.releaseOutputBuffer(o, false)
                    if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                }
            }
        } finally { codec.stop(); codec.release() }
        val pcm = out.toByteArray()
        if (pcm.size < 1000) throw ApiException("This file has no sound that can be read.", 400)
        return wavOf16(pcm, pcm.size, want)
    } finally { ex.release() }
}
