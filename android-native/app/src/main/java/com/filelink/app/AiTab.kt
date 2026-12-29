package com.filelink.app

import androidx.compose.foundation.clickable
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Streams one AI turn from the service. Each server-sent event goes to [onEvent] on the main thread.
 * Without a [message] it shows a turn that is already running (after a lost connection, or when the app comes back).
 */
suspend fun Api.aiStream(
    s: RoomSession, message: String?, devices: List<String>, history: JSONArray, chatId: String? = null, taskId: String? = null,
    onEvent: suspend (String, JSONObject) -> Unit,
) {
    val base = sites[(store?.preferredSite() ?: 0).coerceIn(0, sites.size - 1)]
    val body = JSONObject().put("deviceId", s.deviceId).put("deviceToken", s.deviceToken).put("chatId", chatId ?: JSONObject.NULL)
    if (message == null) body.put("mode", "follow").put("taskId", taskId ?: JSONObject.NULL)
    else body.put("message", message).put("selectedDevices", JSONArray(devices)).put("conversationHistory", history).put("attachments", JSONArray())
    withContext(Dispatchers.IO) {
        val c = URL("$base/api/ai-stream").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15_000; c.readTimeout = 180_000
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) {
                val t = (c.errorStream ?: c.inputStream).bufferedReader().readText()
                throw ApiException(runCatching { JSONObject(t).optString("error") }.getOrNull().orEmpty().ifBlank { "Request failed (${c.responseCode})" }, c.responseCode)
            }
            var event = ""
            val data = StringBuilder()
            c.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    when {
                        line.startsWith("event:") -> event = line.substring(6).trim()
                        line.startsWith("data:") -> data.append(line.substring(5).trimStart())
                        line.isEmpty() -> {
                            if (event.isNotEmpty() && data.isNotEmpty()) {
                                val o = runCatching { JSONObject(data.toString()) }.getOrNull()
                                val ev = event
                                if (o != null) kotlinx.coroutines.runBlocking(Dispatchers.Main) { onEvent(ev, o) }
                            }
                            event = ""; data.setLength(0)
                        }
                    }
                }
            }
        } finally { c.disconnect() }
    }
}

/** Ends the work itself. Closing the connection does not: the server goes on alone. */
suspend fun Api.aiStop(s: RoomSession, chatId: String) = withContext(Dispatchers.IO) {
    val base = sites[(store?.preferredSite() ?: 0).coerceIn(0, sites.size - 1)]
    val c = URL("$base/api/ai-stream").openConnection() as HttpURLConnection
    try {
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(JSONObject().put("mode", "stop").put("chatId", chatId).put("deviceId", s.deviceId).put("deviceToken", s.deviceToken).toString().toByteArray()) }
        c.responseCode
    } finally { c.disconnect() }
}

private data class Step(val id: String, val tool: String, val input: String, val output: String, val status: String)

private sealed interface Item {
    data class Msg(val role: String, val text: String) : Item
    data class Run(val steps: List<Step>) : Item
    data class Pic(val device: String, val caption: String, val bmp: Bitmap) : Item
    data class Lines(val title: String, val rows: List<String>, val folders: Int = -1) : Item
    data class Confirm(val question: String, val details: Map<String, String>, var done: Boolean = false) : Item
    data class Choices(val question: String, val options: List<String>) : Item
}

private fun stepTitle(tool: String, input: String): String {
    val o = runCatching { JSONObject(input) }.getOrNull()
    val dev = o?.optString("device").orEmpty()
    val base = tool.replace('_', ' ').replaceFirstChar { it.uppercase() }
    return if (dev.isNotBlank()) "$base on $dev" else base
}

@Composable
fun AiTab(session: RoomSession, user: User, target: DeviceRow?, openChat: String? = null, newChatKey: Int = 0, onOpenedChat: () -> Unit = {}, onChoose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<Item>() }
    val history = remember { mutableStateOf(JSONArray()) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var thinking by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf<List<Step>>(emptyList()) }
    var job by remember { mutableStateOf<Job?>(null) }
    val list = rememberLazyListState()
    var chatId by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }

    fun saveChat() {
        val h = history.value
        if (h.length() == 0) return
        val title = (0 until h.length()).map { h.getJSONObject(it) }.firstOrNull { it.optString("role") == "user" }?.optString("content").orEmpty().take(60).ifBlank { "Chat" }
        scope.launch {
            runCatching {
                val r = Api.call("chatSave", mapOf("chatId" to chatId, "title" to title, "messages" to h), session = session)
                chatId = r.optString("chatId").ifBlank { chatId }
            }
        }
    }

    fun msgJson(role: String, text: String) = JSONObject().put("id", UUID.randomUUID().toString()).put("task_id", "").put("role", role)
        .put("content", text).put("tool_name", JSONObject.NULL).put("tool_call", JSONObject.NULL).put("created_at", java.time.Instant.now().toString())

    /** Asks [text], or (null) shows the turn that is still running in the open chat. */
    fun work(text: String?) {
        val hist = history.value
        val t = text ?: (0 until hist.length()).map { hist.getJSONObject(it) }.lastOrNull { it.optString("role") == "user" }?.optString("content").orEmpty()
        busy = true; thinking = if (text == null) "Working…" else "Understanding your request…"; steps = emptyList()
        scope.launch {
            var finished = false
            var idle = false
            var taskId: String? = null
            val mark = items.size
            var ranAny = false
            val pending = mutableListOf<Item>()
            // Steps so far become one "Ran N commands" line, in order with the AI's own short notes.
            fun flush() { if (steps.isNotEmpty()) { items.add(Item.Run(steps)); steps = emptyList(); ranAny = true } }
            try {
                // The chat is named after the first question and the question is saved first, so one conversation stays one chat.
                val firstQ = (0 until hist.length()).map { hist.getJSONObject(it) }.firstOrNull { it.optString("role") == "user" }?.optString("content") ?: t
                val pre = JSONArray().also { a -> for (i in 0 until hist.length()) a.put(hist.get(i)); if (text != null) a.put(msgJson("user", t)) }
                if (text != null) runCatching {
                    val r = Api.call("chatSave", mapOf("chatId" to chatId, "title" to firstQ.replace(Regex("\\s+"), " ").trim().take(48).ifBlank { "Chat" }, "messages" to pre), session = session)
                    chatId = r.optString("chatId").ifBlank { chatId }
                }
                val onEvent: suspend (String, JSONObject) -> Unit = { ev, d ->
                    when (ev) {
                        "run" -> {
                            // A new look at the work (also after a lost connection): it is told from the start again.
                            taskId = d.optString("taskId"); chatId = d.optString("chatId").ifBlank { chatId }
                            while (items.size > mark) items.removeAt(items.size - 1)
                            pending.clear(); steps = emptyList(); ranAny = false
                        }
                        "idle" -> idle = true
                        "thinking" -> thinking = d.optString("message", "Thinking…")
                        "note" -> { flush(); d.optString("text").takeIf { it.isNotBlank() }?.let { items.add(Item.Msg("assistant", it)) }; thinking = "Thinking…" }
                        "tool_start" -> {
                            thinking = if (d.optString("tool") == "run_command") "Running a command…" else "Running ${d.optString("tool").replace('_', ' ')}…"
                            steps = steps + Step(UUID.randomUUID().toString(), d.optString("tool"), d.optJSONObject("input")?.toString(2).orEmpty(), "", "running")
                        }
                        "tool_chunk" -> steps = steps.mapIndexed { i, s -> if (i == steps.lastIndex && s.status == "running") s.copy(output = s.output + d.optString("chunk")) else s }
                        "tool_progress" -> thinking = d.optString("status")
                        "tool_result" -> steps = steps.mapIndexed { i, s -> if (i == steps.lastIndex && s.status == "running") s.copy(status = "success", output = s.output.ifBlank { d.optString("result") }) else s }
                        "tool_error" -> steps = steps.mapIndexed { i, s -> if (i == steps.lastIndex && s.status == "running") s.copy(status = "error", output = d.optString("error")) else s }
                        "tool_ui" -> {
                            val ui = d.optJSONObject("ui")
                            when (ui?.optString("kind")) {
                                "image" -> {
                                    val src = ui.optString("src")
                                    if (src.startsWith("data:")) runCatching {
                                        val b = Base64.decode(src.substringAfter("base64,"), Base64.DEFAULT)
                                        BitmapFactory.decodeByteArray(b, 0, b.size)?.let { pending.add(Item.Pic(ui.optString("device"), ui.optString("caption"), it)) }
                                    }
                                }
                                "tasks" -> {
                                    val ps = ui.optJSONArray("processes") ?: JSONArray()
                                    val rows = (0 until minOf(ps.length(), 25)).map { i -> ps.getJSONObject(i).let { "${it.optString("name")} · ${(it.optDouble("ram") / 1048576).toInt()} MB" } }
                                    pending.add(Item.Lines("Running on ${ui.optString("device")}", rows))
                                }
                                "files" -> {
                                    val fo = ui.optJSONArray("folders") ?: JSONArray(); val fi = ui.optJSONArray("files") ?: JSONArray()
                                    val rows = (0 until minOf(fo.length(), 15)).map { fo.getJSONObject(it).optString("name") } +
                                        (0 until minOf(fi.length(), 25)).map { fi.getJSONObject(it).optString("name") }
                                    pending.add(Item.Lines("${ui.optString("device")} · ${ui.optString("path")}", rows, minOf(fo.length(), 15)))
                                }
                                "confirm" -> {
                                    val det = ui.optJSONObject("details")
                                    val map = det?.keys()?.asSequence()?.associateWith { k -> det.optString(k) } ?: emptyMap()
                                    pending.add(Item.Confirm(ui.optString("question"), map))
                                }
                                "choices" -> {
                                    val ops = ui.optJSONArray("options") ?: JSONArray()
                                    pending.add(Item.Choices(ui.optString("question"), (0 until ops.length()).map { ops.getJSONObject(it).optString("label") }))
                                }
                            }
                        }
                        "complete" -> {
                            finished = true
                            val ms = d.optJSONArray("messages") ?: JSONArray()
                            var answer = ""
                            for (i in 0 until ms.length()) { val m = ms.getJSONObject(i); if (m.optString("role") == "assistant" && m.optString("content").isNotBlank()) answer = m.optString("content") }
                            flush()
                            pending.forEach { items.add(it) }
                            if (answer.isNotBlank()) items.add(Item.Msg("assistant", answer))
                            else items.add(Item.Msg("assistant", if (ranAny || pending.isNotEmpty()) "Done. Tap the steps above to see what happened." else "I could not write an answer this time. Please ask again."))
                            history.value = JSONArray().also { a ->
                                for (i in 0 until pre.length()) a.put(pre.get(i))
                                if (answer.isNotBlank()) a.put(msgJson("assistant", answer))
                            }
                            d.optString("chatId").takeIf { it.isNotBlank() && it != "null" }?.let { chatId = it } ?: saveChat()
                        }
                        "error" -> {
                            finished = true; flush(); items.add(Item.Msg("assistant", "❌ " + d.optString("message", "Something went wrong")))
                            history.value = pre
                        }
                    }
                }
                // The server works on alone. When the phone was locked or the internet was away, connect again and go on showing it.
                val until = System.currentTimeMillis() + 16 * 60_000
                var ask = text
                var misses = 0
                while (!finished) {
                    idle = false
                    val asked = ask; ask = null // never ask the same question twice
                    try {
                        Api.aiStream(session, asked, listOfNotNull(target?.name), hist, chatId, taskId, onEvent)
                        if (!idle) misses = 0
                    } catch (e: ApiException) {
                        if (asked != null || e.status < 500) throw e
                        misses++
                    } catch (e: java.io.IOException) { misses++ }
                    if (finished) break
                    if (idle && ++misses > 3) { items.add(Item.Msg("assistant", "❌ This question did not reach the server. Please ask again.")); break }
                    if (System.currentTimeMillis() > until) { items.add(Item.Msg("assistant", "❌ The connection was lost. Open this chat again later.")); break }
                    if (misses > 0) { if (!idle) thinking = "Connecting again. The work goes on…"; kotlinx.coroutines.delay(minOf(1500L * misses, 8000L)) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                items.add(Item.Msg("assistant", "Stopped."))
            } catch (e: Exception) {
                items.add(Item.Msg("assistant", "❌ " + errText(e)))
            }
            busy = false; thinking = ""; steps = emptyList()
        }.also { job = it }
    }

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty() || busy) return
        items.add(Item.Msg("user", t)); input = ""
        work(t)
    }

    /** Puts a saved chat on the screen; one that the AI still works on is shown working. */
    fun show(id: String, msgs: JSONArray) {
        val all = (0 until msgs.length()).map { msgs.getJSONObject(it) }
        items.clear(); chatId = id
        history.value = JSONArray().also { a -> all.filterNot { it.optBoolean("running") }.forEach { m -> a.put(m) } }
        for (m in all) {
            val role = m.optString("role"); val c = m.optString("content")
            if ((role == "user" || role == "assistant") && c.isNotBlank()) items.add(Item.Msg(role, c))
        }
        if (!busy && all.any { it.optBoolean("running") }) work(null)
    }

    // A chat picked in the side menu, or "new chat" from the menu
    LaunchedEffect(openChat) {
        val id = openChat ?: return@LaunchedEffect
        runCatching {
            val ch = Api.call("chatGet", mapOf("chatId" to id), session = session).getJSONObject("chat")
            show(ch.optString("id"), ch.optJSONArray("messages") ?: JSONArray())
        }
        onOpenedChat()
    }
    LaunchedEffect(newChatKey) { if (newChatKey > 0 && !busy) { items.clear(); history.value = JSONArray(); chatId = null } }
    LaunchedEffect(items.size, steps.size, thinking) {
        val n = items.size + (if (busy) 1 else 0)
        if (n > 0) list.animateScrollToItem(n - 1)
    }

    Column(Modifier.fillMaxSize()) {
        Surface(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, onClick = onChoose) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(OwnIcons.Ai, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(if (target != null) "Working on ${target.name}" else "Choose a PC for the AI to work on", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Filled.UnfoldMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { showHistory = true }) { Icon(Icons.Filled.History, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Recent chats") }
            TextButton(enabled = !busy && items.isNotEmpty(), onClick = { items.clear(); history.value = JSONArray(); chatId = null }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New chat") }
        }
        if (showHistory) ChatHistorySheet(session, onClose = { showHistory = false }, onOpen = { id, msgs ->
            showHistory = false
            show(id, msgs)
        }, onDeleted = { id -> if (id == chatId) { items.clear(); history.value = JSONArray(); chatId = null } })
        if (items.isEmpty() && !busy) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                FileLinkLogo(64.dp)
                Spacer(Modifier.height(14.dp))
                Text("Ask FileLink AI", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("It can look at files, run commands, check running apps and take pictures on your PC.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                listOf("What is running on my PC?", "Take a screenshot", "Show my Downloads folder", "How much free space do I have?").forEach { q ->
                    AssistChip(onClick = { send(q) }, label = { Text(q) }, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items) { it0 -> ItemView(it0, onSend = { send(it) }) }
                if (busy) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (steps.isNotEmpty()) RunCard(steps, live = true, liveLabel = thinking.ifBlank { "Working…" })
                        else Row(verticalAlignment = Alignment.CenterVertically) {
                            ClaudeDots()
                            Spacer(Modifier.width(10.dp))
                            ShimmerText(thinking.ifBlank { "Thinking…" }, Modifier, MaterialTheme.typography.bodyLarge, MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        PillInput(
            input, { input = it }, "Ask or tell the AI what to do",
            {
                if (busy) {
                    job?.cancel()
                    chatId?.let { id -> scope.launch { runCatching { Api.aiStop(session, id) } } }
                } else send(input)
            },
            Modifier.fillMaxWidth().padding(12.dp),
            container = MaterialTheme.colorScheme.surfaceContainer, textColor = MaterialTheme.colorScheme.onSurface,
            hint = MaterialTheme.colorScheme.onSurfaceVariant, stopMode = busy,
        )
    }
}

@Composable
private fun ItemView(item: Item, onSend: (String) -> Unit) {
    when (item) {
        is Item.Msg -> {
            val mine = item.role == "user"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                Surface(
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = if (mine) 20.dp else 4.dp, bottomEnd = if (mine) 4.dp else 20.dp),
                    color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.widthIn(max = 320.dp),
                ) {
                    val pad = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    if (mine) Text(item.text.removePrefix("✅ ").removePrefix("❌ "), pad, color = MaterialTheme.colorScheme.onPrimary) // the marks are for the server
                    else RichText(item.text, pad)
                }
            }
        }
        is Item.Run -> RunCard(item.steps, live = false)
        is Item.Pic -> Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                Image(item.bmp.asImageBitmap(), null, Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)), contentScale = ContentScale.FillWidth)
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PhotoCamera, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(item.caption.ifBlank { "Picture from ${item.device}" }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        is Item.Lines -> Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, fontWeight = FontWeight.SemiBold)
                item.rows.forEachIndexed { i, r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (item.folders >= 0) {
                            Icon(if (i < item.folders) Icons.Outlined.Folder else Icons.Outlined.Description, null, Modifier.size(18.dp), tint = if (i < item.folders) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(r, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (item.rows.isEmpty()) Text("Nothing to show", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is Item.Confirm -> {
            var done by remember { mutableStateOf(false) }
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.question, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onErrorContainer)
                    item.details.forEach { (k, v) -> Text("$k: $v", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
                    if (!done) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { done = true; onSend("Approved") }) { Text("Approve") }
                        OutlinedButton(onClick = { done = true; onSend("Cancelled") }) { Text("Cancel") }
                    }
                }
            }
        }
        is Item.Choices -> {
            var done by remember { mutableStateOf(false) }
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.question, fontWeight = FontWeight.SemiBold)
                    if (!done) item.options.forEach { o -> OutlinedButton(onClick = { done = true; onSend(o) }, modifier = Modifier.fillMaxWidth()) { Text(o, maxLines = 2) } }
                }
            }
        }
    }
}

/** "Ran 3 commands >" line; tap it to see each step, tap a step to see its Request and Response (like Claude's own chat). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunCard(steps: List<Step>, live: Boolean, liveLabel: String = "Running…") {
    var sheet by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Step?>(null) }
    val failed = steps.count { it.status == "error" }
    val label = if (live) liveLabel else if (steps.size == 1) stepLabel(steps[0]) else "Ran ${steps.size} commands" + if (failed > 0) ", $failed failed" else ""
    Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { sheet = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (live) ClaudeDots()
        Spacer(Modifier.width(if (live) 10.dp else 0.dp))
        if (live) ShimmerText(label, Modifier.weight(1f, fill = false), MaterialTheme.typography.bodyLarge, MaterialTheme.colorScheme.onSurfaceVariant)
        else Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
    if (sheet) ModalBottomSheet(onDismissRequest = { sheet = false; detail = null }, containerColor = MaterialTheme.colorScheme.surface) {
        val d = detail
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (d == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { sheet = false }) { Icon(Icons.Filled.Close, "Close") }
                    Text(if (steps.size == 1) stepLabel(steps[0]) else "Ran ${steps.size} commands", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.width(48.dp))
                }
                steps.forEach { st ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { detail = st }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.size(40.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                when (st.status) {
                                    "running" -> ClaudeSpinner(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    "error" -> Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                                    else -> Icon(Icons.Filled.Terminal, null, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Text(stepLabel(st), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { detail = null }) { Icon(Icons.Filled.ArrowBack, "Back") }
                    Text(stepLabel(d), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                val cmd = runCatching { JSONObject(d.input).optString("command") }.getOrNull().orEmpty()
                Text("Request", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                CodeBox(cmd.ifBlank { d.input.ifBlank { "(no input)" } })
                Text("Response", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                CodeBox(d.output.ifBlank { if (d.status == "running") "Running…" else "(no output)" }, error = d.status == "error")
            }
        }
    }
}

private fun stepLabel(s: Step): String = if (s.tool == "run_command" || s.tool == "run_on_devices") "Ran a command" else stepTitle(s.tool, s.input)

@Composable
private fun CodeBox(text: String, error: Boolean = false) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Text(text.take(6000), Modifier.padding(14.dp), fontFamily = FontFamily.Monospace, fontSize = 15.sp, lineHeight = 24.sp, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatHistorySheet(session: RoomSession, onClose: () -> Unit, onOpen: (String, JSONArray) -> Unit, onDeleted: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var chats by remember { mutableStateOf<List<JSONObject>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        try {
            val a = Api.call("chatList", session = session).optJSONArray("chats") ?: JSONArray()
            chats = (0 until a.length()).map { a.getJSONObject(it) }; err = null
        } catch (e: Exception) { err = errText(e); chats = emptyList() }
    }
    LaunchedEffect(Unit) { load() }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    working?.let { BusyDialog(it) { job?.cancel(); job = null; working = null } }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Recent chats", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            when {
                chats == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { ClaudeSpinner() }
                chats!!.isEmpty() -> Text("No saved chats yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(chats!!) { c ->
                        ListItem(
                            headlineContent = { Text(c.optString("title"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${c.optInt("message_count")} messages · ${c.optString("updated_at").take(10)}") },
                            trailingContent = {
                                IconButton(onClick = {
                                    scope.launch {
                                        working = "Deleting…"
                                        try { Api.call("chatDelete", mapOf("chatId" to c.optString("id")), session = session); onDeleted(c.optString("id")); load() } catch (e: Exception) { err = errText(e) }
                                        working = null
                                    }
                                }) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.error) }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                job = scope.launch {
                                    working = "Opening chat…"
                                    try {
                                        val ch = Api.call("chatGet", mapOf("chatId" to c.optString("id")), session = session).getJSONObject("chat")
                                        onOpen(ch.optString("id"), ch.optJSONArray("messages") ?: JSONArray())
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = errText(e) }
                                    working = null
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
