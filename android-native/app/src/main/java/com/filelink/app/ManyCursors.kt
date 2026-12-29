package com.filelink.app

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What is known of one PC while the page is open. The line is only there while its screen is in view. */
private class CursorPc { var line: LiveLine? = null; var size: Pair<Int, Int>? = null; val order = Mutex() }

/**
 * Many PCs under each other or side by side, live, with their mouse and keyboard: the chosen one, or with Select all every one of them at the
 * same place. Scroll up and down through them. Same as the website's Multiple cursors (ManyScreens.tsx).
 */
@Composable
fun ManyCursors(session: RoomSession, devices: List<DeviceRow>) {
    val on = devices.filter { it.online && it.kind != "web" }
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    var shown by remember { mutableStateOf<List<DeviceRow>>(emptyList()) }
    val chosen = (picked ?: on.take(4).map { it.id }.toSet()).filter { id -> on.any { it.id == id } }.toSet()
    if (shown.isEmpty()) Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Which PCs?", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (on.size > 1) TextButton(onClick = { picked = if (chosen.size == on.size) on.take(4).map { it.id }.toSet() else on.map { it.id }.toSet() }) {
                Text(if (chosen.size == on.size && on.size > 4) "Only 4" else "Choose all ${on.size}")
            }
        }
        Text(if (on.isEmpty()) "No PC is on right now." else "Choose 2 or more, up to a whole class. Each PC shows its person that the screen is being viewed.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.weight(1f).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(on, key = { it.id }) { d ->
                val yes = d.id in chosen
                FilterChip(yes, { picked = if (yes) chosen - d.id else chosen + d.id }, label = { Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, leadingIcon = { Icon(if (yes) Icons.Filled.Check else Icons.Filled.Computer, null, Modifier.size(18.dp)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp))
            }
        }
        Button(onClick = { shown = on.filter { it.id in chosen } }, enabled = chosen.size >= 2, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(50.dp)) {
            Text(if (chosen.size < 2) "Choose at least 2 PCs" else "Show ${chosen.size} screens")
        }
    } else Screens(session, shown) { shown = emptyList() }
}

@Composable
private fun Screens(session: RoomSession, list: List<DeviceRow>, onStop: () -> Unit) {
    val scope = rememberCoroutineScope()
    val pcs = remember(list) { list.associate { it.id to CursorPc() } }
    val notes = remember(list) { mutableStateMapOf<String, String>() }
    var together by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(list.first().id) }
    var text by remember { mutableStateOf("") }

    suspend fun one(d: DeviceRow, command: String, extra: Map<String, Any?>, at: Offset?) {
        val pc = pcs.getValue(d.id)
        pc.order.withLock {
            try {
                // Places are shares of the screen, so PCs of different sizes agree.
                val e = if (at == null) extra else { val (w, h) = pc.size ?: Api.screenSize(session, d.id).also { pc.size = it }; extra + mapOf("x" to (at.x * (w - 1)).toInt(), "y" to (at.y * (h - 1)).toInt()) }
                val l = pc.line
                if (l != null) l.call(command, e) else Api.control(session, d.id, command, e)
                notes.remove(d.id)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { notes[d.id] = e.message ?: "The PC did not answer" }
        }
    }
    fun send(command: String, extra: Map<String, Any?>, at: Offset? = null) { (if (together) list else list.filter { it.id == active }).forEach { d -> scope.launch { one(d, command, extra, at) } } }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(together, { together = it }); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Select all", fontWeight = FontWeight.SemiBold)
                Text(if (together) "One tap clicks on all ${list.size} PCs" else "Using ${list.first { it.id == active }.name}. Tap any other", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = onStop, shape = RoundedCornerShape(8.dp)) { Text("Stop") }
        }
        LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.weight(1f).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 10.dp)) {
            items(list, key = { it.id }) { d ->
                CursorScreen(session, d, pcs.getValue(d.id), notes, together || d.id == active, together, onChoose = { active = d.id }) { button, twice, at -> send("cursorClick", mapOf("button" to button, "double" to twice), at) }
            }
        }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { send("cursorScroll", mapOf("amount" to 360, "horizontal" to false), Offset(.5f, .5f)) }) { Icon(Icons.Filled.KeyboardArrowUp, "Scroll the PC up") }
            IconButton(onClick = { send("cursorScroll", mapOf("amount" to -360, "horizontal" to false), Offset(.5f, .5f)) }) { Icon(Icons.Filled.KeyboardArrowDown, "Scroll the PC down") }
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text(if (together) "Type on all" else "Type on the PC", maxLines = 1) }, singleLine = true, shape = RoundedCornerShape(8.dp))
            IconButton(onClick = { if (text.isEmpty()) send("keyboardShortcut", mapOf("keys" to "enter")) else { send("keyboardType", mapOf("text" to text, "enter" to false)); text = "" } }) { Icon(if (text.isEmpty()) Icons.Filled.KeyboardReturn else Icons.Filled.Send, if (text.isEmpty()) "Enter" else "Type") }
        }
    }
}

/** One PC. It is live as long as it is in view, because the grid takes it away when it is scrolled out. */
@Composable
private fun CursorScreen(session: RoomSession, d: DeviceRow, pc: CursorPc, notes: SnapshotStateMap<String, String>, lit: Boolean, together: Boolean, onChoose: () -> Unit, onTap: (String, Boolean, Offset) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    var video by remember { mutableStateOf<LiveLine?>(null) }
    var live by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var size by remember { mutableStateOf(pc.size ?: (16 to 9)) }
    var refused by remember { mutableStateOf<String?>(null) }
    val mark = remember { PointerMark() }; var spot by remember { mutableStateOf<Offset?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(d.id) {
        while (!Api.livePictures) {
            val v = LiveLine(ctx, this, session, d.id)
            v.onSize = { w, h -> if (w > 0 && h > 0) { size = w to h; pc.size = w to h } }
            video = v
            try { v.start(); pc.line = v; live = true; notes.remove(d.id); v.ended.await() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { val m = e.message ?: ""; if (m.contains("did not allow") || m.contains("switched off")) { refused = m; return@LaunchedEffect }; break }
            finally { pc.line = null; live = false; video = null; v.close() }
        }
        // No direct way to this PC: single pictures through the server.
        while (true) {
            try {
                val b64 = Api.screenshot(session, d.id)
                withContext(Dispatchers.Default) { val b = Base64.decode(b64, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }?.let { picture = it; if (pc.size == null) size = it.width to it.height }
                delay(700)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { notes[d.id] = e.message ?: "No picture"; delay(4000) }
        }
    }
    val edge by animateDpAsState(if (lit) 2.dp else 1.dp, label = "edge")
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(edge, if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(onClick = onChoose).padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(d.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (lit) Text(if (together) "with all" else "in use", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Box(Modifier.fillMaxWidth().aspectRatio((size.first.toFloat() / size.second.coerceAtLeast(1)).coerceIn(.5f, 3f)).clip(RoundedCornerShape(0.dp)).background(Color.Black)) {
                video?.let { LiveVideo(it.web, Modifier.matchParentSize()) }
                picture?.let { if (!live) Image(it, "Screen of ${d.name}", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds) }
                if (refused != null) Text(refused!!, Modifier.align(Alignment.Center).padding(20.dp), color = Color.White, style = MaterialTheme.typography.bodySmall)
                else if (!live && picture == null) Text("Connecting to ${d.name}", Modifier.align(Alignment.Center), color = Color(0xFFB9B9BD), style = MaterialTheme.typography.bodySmall)
                spot?.let { p -> androidx.compose.foundation.Canvas(Modifier.matchParentSize()) { if (lit) livePointer(Offset(p.x * this.size.width, p.y * this.size.height), density * .5f, mark) } }
                Box(Modifier.matchParentSize().pointerInput(lit, together) {
                    fun tap(button: String, twice: Boolean, o: Offset) {
                        // The first tap only chooses the PC, so nothing is clicked by accident.
                        if (!lit) { onChoose(); return }
                        val p = Offset((o.x / this.size.width).coerceIn(0f, 1f), (o.y / this.size.height).coerceIn(0f, 1f)); spot = p
                        scope.launch { mark.show(if (button == "right") PointerMark.Kind.RightClick else PointerMark.Kind.Click) }; onTap(button, twice, p)
                    }
                    detectTapGestures(onDoubleTap = { tap("left", true, it) }, onLongPress = { tap("right", false, it) }, onTap = { tap("left", false, it) })
                })
            }
            notes[d.id]?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}
