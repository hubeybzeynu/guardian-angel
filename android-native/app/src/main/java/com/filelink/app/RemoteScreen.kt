package com.filelink.app

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Telegram-style input: a rounded bar with the round send button inside it, on the right. */
@Composable
fun PillInput(
    value: String, onValue: (String) -> Unit, placeholder: String, onSend: () -> Unit,
    modifier: Modifier = Modifier, container: Color = Color(0xFF1C1C1E), textColor: Color = Color.White,
    hint: Color = Color(0xFF8E8E93), maxLines: Int = 5, imeSend: Boolean = false,
    focus: androidx.compose.ui.focus.FocusRequester? = null, stopMode: Boolean = false,
) {
    val canSend = value.isNotBlank() || stopMode
    Row(modifier.clip(RoundedCornerShape(8.dp)).background(container).padding(start = 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.Bottom) {
        androidx.compose.foundation.text.BasicTextField(
            value, onValue,
            modifier = Modifier.weight(1f).padding(vertical = 11.dp).let { if (focus != null) it.focusRequester(focus) else it },
            textStyle = androidx.compose.ui.text.TextStyle(color = textColor, fontSize = 17.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Lamp),
            maxLines = if (imeSend) 1 else maxLines, singleLine = imeSend,
            keyboardOptions = if (imeSend) androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send) else androidx.compose.foundation.text.KeyboardOptions.Default,
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { onSend() }),
            decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (value.isEmpty()) Text(placeholder, color = hint, fontSize = 17.sp); inner() } },
        )
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (canSend) Lamp else Color(0xFF3A3A3C)).clickable(enabled = canSend) { onSend() },
            contentAlignment = Alignment.Center,
        ) { Icon(if (stopMode) Icons.Filled.Stop else Icons.Filled.ArrowUpward, if (stopMode) "Stop" else "Send", tint = if (canSend) Color.White else Color.White, modifier = Modifier.size(24.dp)) }
    }
}

/** What one finger does on the pad or the zoomed screen. */
enum class Pen(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Mouse("Mouse", Icons.Filled.Mouse),
    Highlight("Highlight", Icons.Filled.FormatColorFill),
    Draw("Draw", Icons.Filled.Draw),
}

/** Makes an overlay control a touch target of its own, so a tap on it never reaches the PC screen layer underneath. */
private fun Modifier.blockTouches(): Modifier = this.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }

/**
 * Trackpad-style gesture: one finger moves the pointer by how far it moved (it never jumps to the finger),
 * a tap clicks where the pointer is, two taps double-click, press-and-hold then slide holds the button down.
 * Two fingers zoom/pan when [onTransform] is given.
 */
private suspend fun PointerInputScope.trackpad(
    penHold: () -> Boolean,
    onMove: (Offset) -> Unit,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onTransform: ((Float, Offset) -> Unit)?,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var travelled = 0f
        var held = false
        var multi = false
        if (penHold()) { held = true; onHoldStart() }
        while (true) {
            val ev = withTimeoutOrNull(if (held || travelled > 8f || multi) 60_000L else 450L) { awaitPointerEvent() }
            if (ev == null) { if (!held && travelled <= 8f && !multi) { held = true; onHoldStart() }; continue }
            val down = ev.changes.filter { it.pressed }
            if (down.isEmpty()) break
            if (down.size >= 2 && onTransform != null) {
                if (held) { held = false; onHoldEnd() }
                multi = true
                onTransform(ev.calculateZoom(), ev.calculatePan())
                ev.changes.forEach { it.consume() }
                continue
            }
            if (multi) { ev.changes.forEach { it.consume() }; continue }
            val c = down.first()
            val d = c.position - c.previousPosition
            travelled += d.getDistance()
            if (held || travelled > 8f) onMove(d)
            c.consume()
        }
        if (held) onHoldEnd() else if (!multi && travelled <= 8f) onTap()
    }
}

@Composable
fun RemoteFullScreen(
    frame: Bitmap?, screen: Pair<Int, Int>, live: Boolean, busy: Boolean, note: String?, onTake: (() -> Unit)? = null,
    onLive: (Boolean) -> Unit, onClose: () -> Unit,
    onClick: (Int, Int, String, Boolean) -> Unit,
    onPath: (List<Pair<Int, Int>>) -> Unit,
    onScroll: (Int, Int, Int) -> Unit,
    onKey: (String) -> Unit,
    onType: (String) -> Unit = {},
    onCopyToPhone: () -> Unit = { onKey("ctrl+c") },
    onPasteFromPhone: () -> Unit = { onKey("ctrl+v") },
    pcName: String = "PC",
    onExec: suspend (String, (String) -> Unit) -> String = { _, _ -> "" },
    onShell: suspend (Shell, String, String, (String) -> Unit, (String) -> Unit) -> ShellOutcome = { _, _, _, _, _ -> ShellOutcome() },
    onLiveCmd: suspend (String, String?) -> Unit = { _, _ -> },
    onInstall: suspend (String, (String) -> Unit) -> Boolean = { _, _ -> false },
    onOpenLink: () -> Unit = {},
    onAlert: () -> Unit = {},
    onSendFile: () -> Unit = {},
    onExplorer: () -> Unit = {},
    /** Real video in place of single pictures. */
    video: (@Composable (Modifier) -> Unit)? = null, videoOn: Boolean = false,
    /** Set on the direct line: the PC follows the finger while it moves, and drags along with it. */
    onMove: ((Int, Int) -> Unit)? = null, onHold: ((Boolean, Int, Int) -> Unit)? = null,
    seenAt: Offset? = null,
    pictures: Boolean = false, onPictures: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val mark = remember { PointerMark() }
    fun click(x: Int, y: Int, button: String, double: Boolean) {
        scope.launch { mark.show(if (button == "right") PointerMark.Kind.RightClick else PointerMark.Kind.Click) }
        onClick(x, y, button, double)
    }
    fun wheel(amount: Int, x: Int, y: Int) {
        scope.launch { mark.show(if (amount >= 0) PointerMark.Kind.Up else PointerMark.Kind.Down) }
        onScroll(amount, x, y)
    }
    var typing by remember { mutableStateOf(false) }
    var term by remember { mutableStateOf(false) }          // terminal mode: admin shell on this PC
    var termIn by remember { mutableStateOf("") }
    var termBusy by remember { mutableStateOf(false) }
    var termCwd by remember { mutableStateOf("") }
    val termLines = remember { mutableStateListOf("Admin terminal on $pcName. Type a command and press send.") }
    val termList = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(termLines.size) { if (termLines.isNotEmpty()) termList.animateScrollToItem(termLines.size - 1) }
    var shell by remember { mutableStateOf(Shell.CMD) }
    var installFor by remember { mutableStateOf<String?>(null) }   // "python" / "node" when the PC lacks it
    var pendingLine by remember { mutableStateOf("") }
    var liveId by remember { mutableStateOf<String?>(null) }
    var liveOn by remember { mutableStateOf(false) }
    var termFg by remember { mutableStateOf<Color?>(null) }
    var termBg by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(liveId) { liveOn = false; if (liveId != null) { kotlinx.coroutines.delay(3500); liveOn = liveId != null } }
    fun runTerm(raw: String) {
        val c = raw.trim(); if (c.isEmpty()) return
        // Something is still running (a dev server, a prompt): typing goes to it, and ^C stops it.
        val running = liveId
        if (termBusy && running != null) {
            termLines.add("\u001B[90m› $c\u001B[0m")
            scope.launch { try { onLiveCmd(running, if (c.lowercase() in setOf("^c", "ctrl+c")) null else c) } catch (e: Exception) { termLines.add("error: " + (e.message ?: "failed")) } }
            return
        }
        if (termBusy) return
        if (shell == Shell.CMD) cmdColor(c)?.let { (bg, fg) -> termBg = bg; termFg = fg; return }
        termLines.add("${if (termCwd.isBlank()) pcName else termCwd} ${shell.prompt} $c")
        if (c.lowercase() == "clear" || c.lowercase() == "cls") { termLines.clear(); return }
        termBusy = true
        scope.launch {
            try {
                val out = onShell(shell, c, termCwd, { liveId = it }) { l -> termLines.add(l) }
                out.cwd?.let { termCwd = it }
                if (out.missing != null) { installFor = out.missing; pendingLine = c; termLines.add("${if (out.missing == "python") "Python" else "Node.js"} is not installed on $pcName.") }
            } catch (e: Exception) { termLines.add("\u001B[31merror: " + (if (e is ApiException) (e.message ?: "failed") else "no connection") + "\u001B[0m") }
            termBusy = false; liveId = null
        }
    }
    fun installRuntime() {
        val w = installFor ?: return
        installFor = null; termBusy = true
        scope.launch {
            termLines.add("\u001B[36mInstalling ${if (w == "python") "Python" else "Node.js"} on $pcName with PowerShell…\u001B[0m")
            try {
                val ok = onInstall(w) { termLines.add(it) }
                if (ok) { termLines.add("\u001B[32mInstalled. Running your line again…\u001B[0m"); termBusy = false; val l = pendingLine; pendingLine = ""; termLines.removeAt(termLines.size - 1); runTerm(l); return@launch }
                else termLines.add("\u001B[31mCould not install it. Try PowerShell: winget install ${if (w == "python") "Python.Python.3.12" else "OpenJS.NodeJS.LTS"}\u001B[0m")
            } catch (e: Exception) { termLines.add("\u001B[31merror: " + (e.message ?: "failed") + "\u001B[0m") }
            termBusy = false
        }
    }
    var typed by remember { mutableStateOf("") }
    var cursor by remember { mutableStateOf(Offset(0.5f, 0.5f)) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize(1, 1)) }
    var pen by remember { mutableStateOf(Pen.Mouse) }
    var menu by remember { mutableStateOf(false) }
    var immersive by remember { mutableStateOf(false) }   // full screen: only the PC screen, no header / toolbar / board
    var settings by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(Api.pointerSpeed) }     // pointer speed
    var pointer by remember { mutableFloatStateOf(Api.pointerSize) }
    val typeFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val termFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(typing) { if (typing) { delay(150); runCatching { typeFocus.requestFocus() } } }
    LaunchedEffect(term) { if (term) { delay(150); runCatching { termFocus.requestFocus() } } }
    var rpage by remember { mutableStateOf(0) } // 0 = main circle, 1 = second circle with the extra actions
    var launcher by remember { mutableStateOf(Offset.Unspecified) }
    var trail by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var pendingTap by remember { mutableStateOf<Job?>(null) }
    var lastTapAt by remember { mutableLongStateOf(0L) }
    var padSize by remember { mutableStateOf(IntSize(1, 1)) }
    val penNow by rememberUpdatedState(pen)
    val sx = screen.first
    val sy = screen.second

    var movedAt by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    // Somebody at the PC moves the mouse: the pointer here goes along.
    LaunchedEffect(seenAt) { if (seenAt != null && System.currentTimeMillis() - movedAt > 250) cursor = seenAt }

    fun px(o: Offset) = (o.x.coerceIn(0f, 1f) * sx).toInt() to (o.y.coerceIn(0f, 1f) * sy).toInt()

    // Any tap on a control (menu, full screen, settings, tools) stamps this, so the same touch can never also click the PC.
    var uiAt by remember { mutableLongStateOf(0L) }
    fun uiTouch() { uiAt = System.currentTimeMillis() }
    fun tap() {
        if (System.currentTimeMillis() - uiAt < 500 || settings) return
        if (menu) { menu = false; rpage = 0; return }   // a tap outside an open menu only closes it
        val now = System.currentTimeMillis()
        val at = px(cursor)
        // Straight to the PC there is no need to wait: Windows itself makes a double click of two quick ones.
        if (onMove != null) { click(at.first, at.second, "left", false); return }
        if (now - lastTapAt < 320) {
            pendingTap?.cancel(); pendingTap = null; lastTapAt = 0
            click(at.first, at.second, "left", true)
        } else {
            lastTapAt = now
            pendingTap = scope.launch { delay(300); click(at.first, at.second, "left", false); pendingTap = null }
        }
    }
    fun move(d: Offset, widthPx: Float, heightPx: Float, gain: Float) {
        cursor = Offset(
            (cursor.x + d.x * gain / widthPx).coerceIn(0f, 1f),
            (cursor.y + d.y * gain / heightPx).coerceIn(0f, 1f),
        )
        if (trail.isNotEmpty()) trail = trail + cursor
        movedAt = System.currentTimeMillis()
        if (penNow != Pen.Highlight || trail.isEmpty()) onMove?.let { val p = px(cursor); it(p.first, p.second) }
    }
    fun holdStart() { trail = listOf(cursor); if (penNow != Pen.Highlight) onHold?.let { val p = px(cursor); it(true, p.first, p.second); dragging = true } }
    fun holdEnd() {
        val t = trail
        trail = emptyList()
        if (dragging) { dragging = false; val p = px(cursor); onHold?.invoke(false, p.first, p.second); return }
        if (t.size >= 2) {
            if (penNow == Pen.Highlight) {
                // A selection box: drag from the corner where the finger went down to the corner where it was lifted.
                val a = t.first(); val b = t.last()
                onPath((0..10).map { i -> px(Offset(a.x + (b.x - a.x) * i / 10f, a.y + (b.y - a.y) * i / 10f)) })
            } else {
                val step = t.size / 120 + 1
                val picked = t.filterIndexed { i, _ -> i % step == 0 || i == t.lastIndex }
                onPath(picked.map { px(it) })
            }
        }
    }
    fun tryZoom(z: Float, p: Offset) {
        val ns = (zoom * z).coerceIn(1f, 6f)
        val f = ns / zoom
        zoom = ns
        val mx = box.width * (ns - 1f) / 2f
        val my = box.height * (ns - 1f) / 2f
        pan = Offset((pan.x * f + p.x).coerceIn(-mx, mx), (pan.y * f + p.y).coerceIn(-my, my))
    }

    FullScreen(onClose = { if (settings) settings = false else onClose() }) {
        HideBars()
        // Turned to the other side: the picture starts again in the middle, a moved picture would be off the screen.
        val sideways = androidx.compose.ui.platform.LocalConfiguration.current.orientation
        LaunchedEffect(sideways) { pan = Offset.Zero; zoom = 1f; launcher = Offset.Unspecified; menu = false }
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            // The keyboard pushes everything up (imePadding) so the typing box and the screen stay visible above it.
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))) {
                val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val imeUp = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
                // Full screen button + mouse settings (pen and pointer speed)
                @Composable fun ActionButtons() {
                    IconButton(onClick = { uiTouch(); immersive = !immersive; menu = false }) {
                        Icon(if (immersive) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, if (immersive) "Exit full screen" else "Full screen", tint = Color.White)
                    }
                    Box {
                        IconButton(onClick = { uiTouch(); settings = !settings; menu = false }) { Icon(Icons.Filled.Tune, "Mouse settings", tint = Color.White) }
                    }
                }
                if (!immersive && !(landscape && imeUp)) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close remote control", tint = Color.White) }
                    Text(if (zoom > 1.01f) "Zoom ${"%.1f".format(zoom)}×" else pcName, Modifier.weight(1f), color = Color.White, maxLines = 1)
                    if (zoom > 1.01f) TextButton(onClick = { uiTouch(); zoom = 1f; pan = Offset.Zero }) { Text("Reset") }
                    ActionButtons()
                    Text("Live", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(6.dp))
                    Switch(checked = live, onCheckedChange = onLive)
                    Spacer(Modifier.width(8.dp))
                }
                data class Tool(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: String, val on: Boolean, val keep: Boolean, val short: String = label, val act: () -> Unit)
                val tools = buildList {
                    Pen.values().forEach { p -> add(Tool(p.icon, p.label, p == pen, false) { pen = p; typing = false; term = false }) }
                    add(Tool(Icons.Filled.Keyboard, "Keyboard", typing, false) { typing = !typing; term = false; if (typing) immersive = false })
                    add(Tool(Icons.Filled.FolderOpen, "Files", false, false) { uiTouch(); onExplorer() })
                    add(Tool(Icons.Filled.NotificationsActive, "Alert", false, false) { uiTouch(); onAlert() })
                    add(Tool(Icons.Filled.UploadFile, "Send", false, false, short = "Send") { uiTouch(); onSendFile() })
                    add(Tool(Icons.Filled.Terminal, "Terminal (admin)", term, false, short = "Terminal") { term = !term; typing = false; if (term) immersive = false })
                    add(Tool(Icons.Filled.OpenInBrowser, "Open file / link", false, false, short = "Open") { onOpenLink() })
                    add(Tool(Icons.Filled.KeyboardArrowUp, "Scroll up", false, true, short = "Up") { val a = px(cursor); wheel(360, a.first, a.second) })
                    add(Tool(Icons.Filled.KeyboardArrowDown, "Scroll down", false, true, short = "Down") { val a = px(cursor); wheel(-360, a.first, a.second) })
                    add(Tool(Icons.Filled.SelectAll, "Select all", false, false, short = "All") { onKey("ctrl+a") })
                    add(Tool(Icons.Filled.ContentCopy, "Copy", false, false) { onCopyToPhone() })
                    add(Tool(Icons.Filled.ContentPaste, "Paste", false, false) { onPasteFromPhone() })
                    add(Tool(Icons.Filled.KeyboardReturn, "Enter", false, false) { onKey("enter") })
                    add(Tool(Icons.Filled.Cancel, "Esc", false, false) { onKey("esc") })
                }
                val moreTools = tools.drop(4).filter { it.label !in setOf("Files", "Alert", "Send") }
                @Composable fun ScreenPart(screenMod: Modifier) {
                // The screen
                Box(
                    screenMod.clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0B0B))
                        .onSizeChanged { box = it },
                    contentAlignment = Alignment.Center,
                ) {
                    // The touch layer sits BELOW everything else in this box: buttons and menus drawn above it take their own taps,
                    // and a tap on them is never passed down to click the PC.
                    Box(
                        Modifier.matchParentSize().pointerInput(Unit) {
                            trackpad(
                                penHold = { penNow != Pen.Mouse },
                                onMove = { d -> move(d, box.width * zoom, box.height * zoom, speed) },
                                onTap = { tap() },
                                onHoldStart = { holdStart() },
                                onHoldEnd = { holdEnd() },
                                onTransform = { z, p -> tryZoom(z, p) },
                            )
                        },
                    )
                    val ratio = if (frame != null && !videoOn) frame.width.toFloat() / frame.height else sx.toFloat() / sy.coerceAtLeast(1)
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.4f, 4f))
                            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
                    ) {
                        if (video != null) video(Modifier.matchParentSize())
                        if (videoOn) Unit
                        else if (frame != null) Image(frame.asImageBitmap(), "PC screen", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
                        else Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                            if (live) ClaudeSpinner() else Text("Live view is off", color = Color(0xFF8A8A8A))
                        }
                        Canvas(Modifier.matchParentSize()) {
                            if (trail.size > 1 && pen == Pen.Highlight) {
                                // Blue selection box that widens as the finger moves
                                val a = trail.first(); val b = trail.last()
                                val tl = Offset(minOf(a.x, b.x) * size.width, minOf(a.y, b.y) * size.height)
                                val sz = androidx.compose.ui.geometry.Size(kotlin.math.abs(b.x - a.x) * size.width, kotlin.math.abs(b.y - a.y) * size.height)
                                drawRect(Color(0x332982F3), tl, sz)
                                drawRect(Lamp, tl, sz, style = Stroke(width = 2f / zoom))
                            } else if (trail.size > 1) {
                                val path = Path().apply {
                                    moveTo(trail.first().x * size.width, trail.first().y * size.height)
                                    trail.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
                                }
                                val col = if (pen == Pen.Draw) Color(0xFFFF6B6B) else Color(0x66FFD54F)
                                drawPath(path, col, style = Stroke(width = (if (pen == Pen.Draw) 5f else 22f) / zoom, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                            // Arrow cursor, drawn at a constant size whatever the zoom
                            val cx = cursor.x * size.width
                            val cy = cursor.y * size.height
                            livePointer(Offset(cx, cy), 0.75f * density * pointer / zoom, mark)
                        }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
                    if (immersive) Row(
                        Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).blockTouches(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { ActionButtons() }
                    note?.let {
                        // Beside the buttons in the corner, never under them.
                        Row(Modifier.align(Alignment.TopCenter).padding(start = 8.dp, top = 8.dp, end = if (immersive) 104.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(it, Modifier.weight(1f, fill = false), color = if (onTake != null) Color.White else Color(0xFFFF8A80), style = MaterialTheme.typography.bodySmall)
                            onTake?.let { t -> TextButton(onClick = { uiTouch(); t() }) { Text("Take over") } }
                        }
                    }

                    // Landscape: circular menu around a hub button (second circle for the extra actions). Drag the hub to move it.
                    if (landscape || immersive) {
                        val dens = androidx.compose.ui.platform.LocalDensity.current
                        val lPx = with(dens) { 52.dp.toPx() }
                        val rPx = with(dens) { 100.dp.toPx() }
                        fun clampC(o: Offset, half: Float) = Offset(
                            o.x.coerceIn(half, maxOf(half, box.width - half)),
                            o.y.coerceIn(half, maxOf(half, box.height - half)),
                        )
                        val base = if (launcher == Offset.Unspecified) Offset(box.width - lPx, box.height - lPx) else launcher
                        val lc = clampC(base, lPx / 2)
                        val rc = clampC(lc, rPx)
                        val centre = if (menu) rc else lc
                        val mainNames = listOf("Mouse", "Highlight", "Draw", "Keyboard", "Files", "Alert", "Send", "Tools")
                        val items: List<Pair<String, Tool?>> =
                            if (rpage == 0) mainNames.map { n -> n to tools.firstOrNull { it.label == n } }
                            else moreTools.map { it.short to it }
                        val count = items.size
                        val step = 360.0 / count
                        androidx.compose.animation.AnimatedVisibility(
                            visible = menu,
                            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.6f),
                            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.6f),
                            modifier = Modifier.align(Alignment.TopStart).offset { androidx.compose.ui.unit.IntOffset((rc.x - rPx).toInt(), (rc.y - rPx).toInt()) },
                        ) {
                            Box(
                                Modifier.size(200.dp).pointerInput(rpage, count) {
                                    detectTapGestures { pos ->
                                        uiTouch()
                                        val dx = pos.x - size.width / 2f; val dy = pos.y - size.height / 2f
                                        val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                                        if (dist < size.width * 0.18f || dist > size.width / 2f) return@detectTapGestures
                                        val ang = Math.toDegrees(kotlin.math.atan2(dy, dx).toDouble())
                                        val idx = ((((ang + 90 + step / 2) % 360) + 360) % 360 / step).toInt().coerceIn(0, count - 1)
                                        val (name, t) = items[idx]
                                        if (rpage == 0) {
                                            if (name == "Tools") rpage = 1 else { menu = false; t?.act?.invoke() }
                                        } else if (t != null) {
                                            t.act()
                                            if (!t.keep) { menu = false; rpage = 0 }
                                        }
                                    }
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                val activeCol = MaterialTheme.colorScheme.primary
                                Canvas(Modifier.matchParentSize()) {
                                    val ring = 60.dp.toPx(); val mid = 66.dp.toPx()
                                    items.forEachIndexed { i, (_, t) ->
                                        drawArc(
                                            color = if (t?.on == true) activeCol else Color(0xFF2C2C2E),
                                            startAngle = (-90f - (step / 2) + step * i + 1.5).toFloat(), sweepAngle = (step - 3).toFloat(), useCenter = false,
                                            topLeft = Offset(size.width / 2 - mid, size.height / 2 - mid),
                                            size = androidx.compose.ui.geometry.Size(mid * 2, mid * 2),
                                            style = Stroke(width = ring),
                                        )
                                    }
                                }
                                items.forEachIndexed { i, (name, t) ->
                                    val rad = Math.toRadians(-90.0 + step * i)
                                    Column(
                                        Modifier.offset(x = (66 * kotlin.math.cos(rad)).dp, y = (66 * kotlin.math.sin(rad)).dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Icon(if (name == "Tools") Icons.Filled.Build else t?.icon ?: Icons.Filled.Mouse, name, tint = Color.White, modifier = Modifier.size(if (count > 6) 18.dp else 22.dp))
                                        Text(name, color = Color.White, fontSize = if (count > 6) 8.sp else 10.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                        // Hub: tap to open or close (back to the first circle from the second one); drag to move while closed
                        Box(
                            Modifier.align(Alignment.TopStart).offset { androidx.compose.ui.unit.IntOffset((centre.x - lPx / 2).toInt(), (centre.y - lPx / 2).toInt()) }
                                .size(52.dp).clip(CircleShape)
                                .background(if (menu) Color(0xFF1C1C1E) else Color(0xCC101521))
                                .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                .pointerInput(Unit) { detectTapGestures { uiTouch(); if (menu && rpage == 1) rpage = 0 else { menu = !menu; rpage = 0 } } }
                                .pointerInput(Unit) {
                                    detectDragGestures { ch, d ->
                                        if (!menu) { ch.consume(); launcher = clampC(clampC(if (launcher == Offset.Unspecified) Offset(box.width - lPx, box.height - lPx) else launcher, lPx / 2) + d, lPx / 2) }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (!menu) Icons.Filled.GridView else if (rpage == 1) Icons.Filled.ArrowBack else Icons.Filled.Close,
                                if (menu) "Close menu" else "Open menu", tint = Color.White,
                            )
                        }
                    }
                }
                }
                @Composable fun BoardPart(boardMod: Modifier) {
                // Mouse board: pad on top, scroll strip and buttons underneath
                Column(boardMod.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  if (term) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Shell.values().forEach { sh ->
                                FilterChip(shell == sh, { shell = sh; installFor = null
                                    if (sh == Shell.PYTHON || sh == Shell.NODE) termLines.add("${sh.label}: each line runs on its own — variables are not kept between lines (use ; to chain).") },
                                    label = { Text(sh.label, fontSize = 12.sp) })
                            }
                        }
                        if (liveOn) LiveBanner(onStop = { val id = liveId; if (id != null) scope.launch { try { onLiveCmd(id, null) } catch (e: Exception) { termLines.add("error: " + (e.message ?: "failed")) } } })
                        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(termBg ?: MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            androidx.compose.foundation.lazy.LazyColumn(state = termList, contentPadding = PaddingValues(10.dp)) {
                                items(termLines.size) { i ->
                                    val l = termLines[i]
                                    val prompt = Shell.values().any { l.contains(" ${it.prompt} ") }
                                    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                                    Text(ansiString(l, if (prompt) MaterialTheme.colorScheme.primary else if (l.startsWith("error")) MaterialTheme.colorScheme.error else (termFg ?: MaterialTheme.colorScheme.onSurface), dark),
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 11.sp)
                                }
                            }
                            if (termBusy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
                        }
                        if (installFor != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { installRuntime() }, shape = RoundedCornerShape(8.dp)) { Text("Install ${if (installFor == "python") "Python" else "Node.js"} with PowerShell", fontSize = 12.sp) }
                            TextButton(onClick = { installFor = null }) { Text("Not now") }
                        }
                        PillInput(termIn, { termIn = it }, "${shell.label} command", { runTerm(termIn); termIn = "" }, Modifier.fillMaxWidth(), imeSend = true, focus = termFocus)
                    }
                  } else if (typing) {
                    // Type mode: the mouse board becomes a text box with a round send button on the right
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                        PillInput(typed, { typed = it }, "Type here, then press send", { if (typed.isNotEmpty()) { onType(typed); typed = ""; typing = false /* sent: the keyboard goes and the mouse is back */ } }, Modifier.fillMaxWidth(), focus = typeFocus)
                    }
                  } else {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF1C1C1E))
                            .onSizeChanged { padSize = it }
                            .pointerInput(Unit) {
                                trackpad(
                                    penHold = { penNow != Pen.Mouse },
                                    onMove = { d -> move(d, padSize.width / 2.2f, padSize.height / 2.2f, speed) },
                                    onTap = { tap() },
                                    onHoldStart = { holdStart() },
                                    onHoldEnd = { holdEnd() },
                                    onTransform = null,
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            when (pen) {
                                Pen.Mouse -> "Slide to move · tap to click · tap twice to double-click · hold and slide to select"
                                Pen.Highlight -> "Slide to highlight"
                                Pen.Draw -> "Slide to draw"
                            },
                            color = Color(0xFF8E8E93), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp),
                        )
                    }
                    Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Color(0xFF2C2C2E))
                                .pointerInput(Unit) { detectTapGestures { val a = px(cursor); click(a.first, a.second, "left", false) } },
                            contentAlignment = Alignment.Center,
                        ) { Text("Left", color = Color.White) }
                        Box(
                            Modifier.weight(2f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Color(0xFF2C2C2E))
                                .pointerInput(Unit) {
                                    var acc = 0f
                                    detectVerticalDragGestures(
                                        onDragStart = { acc = 0f },
                                        onVerticalDrag = { c, dy ->
                                            c.consume(); acc += dy
                                            if (kotlin.math.abs(acc) >= 24f) {
                                                val a = px(cursor)
                                                // Finger down = page moves down = wheel up (positive).
                                                wheel((acc * 4).toInt().coerceIn(-1200, 1200), a.first, a.second)
                                                acc = 0f
                                            }
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.SwapVert, null, tint = Color.White)
                                Spacer(Modifier.width(6.dp)); Text("Scroll", color = Color.White)
                            }
                        }
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(Color(0xFF2C2C2E))
                                .pointerInput(Unit) { detectTapGestures { val a = px(cursor); click(a.first, a.second, "right", false) } },
                            contentAlignment = Alignment.Center,
                        ) { Text("Right", color = Color.White) }
                    }
                  }
                }
                }
                // Portrait: one horizontal toolbar (scrolls sideways when it does not fit)
                @Composable fun Toolbar() {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        tools.forEach { t ->
                            Column(
                                Modifier.width(62.dp).height(50.dp).clip(RoundedCornerShape(8.dp))
                                    .background(if (t.on) MaterialTheme.colorScheme.primary else Color(0xFF1C1C1E))
                                    .pointerInput(t.label) { detectTapGestures { uiTouch(); t.act() } },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(t.icon, t.label, tint = Color.White, modifier = Modifier.size(20.dp))
                                Text(t.short, color = Color.White, fontSize = 10.sp, maxLines = 1)
                            }
                        }
                    }
                }
                androidx.compose.animation.Crossfade(targetState = landscape, animationSpec = androidx.compose.animation.core.tween(250), label = "orientation") { land ->
                    if (immersive) ScreenPart(Modifier.fillMaxSize())
                    else if (land) Row(Modifier.fillMaxSize()) {
                        ScreenPart(Modifier.weight(1f).fillMaxHeight())
                        BoardPart(Modifier.width(260.dp).fillMaxHeight())
                    } else Column(Modifier.fillMaxSize()) {
                        ScreenPart(Modifier.weight(if (term) 0.4f else 1f).fillMaxWidth())
                        Toolbar()
                        BoardPart(if (term) Modifier.fillMaxWidth().weight(0.6f) else Modifier.fillMaxWidth().height(if (typing) 150.dp else 200.dp))
                    }
                }
            }
            // Drawn on this screen itself, not in a window of its own: a window beside a full-screen dialog is put in the wrong place on
            // many phones and hung over the edge. Here it always fits, upright and sideways, and scrolls when the screen is low.
            if (settings) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { uiTouch(); settings = false } })
                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).windowInsetsPadding(WindowInsets.systemBars).padding(8.dp)) {
                    LiveSettings(
                        Modifier.align(Alignment.TopEnd).padding(top = 48.dp).widthIn(max = 320.dp).fillMaxWidth().heightIn(max = maxHeight - 48.dp),
                        pen, { uiTouch(); pen = it; typing = false; term = false },
                        speed, { speed = it; Api.keepPointer(speed = it) },
                        pointer, { pointer = it; Api.keepPointer(size = it) }, pictures, onPictures,
                    ) { uiTouch(); settings = false }
                }
            }
        }
    }
}

/** Pen, picture, pointer speed and pointer size of the live screen. */
@Composable
private fun LiveSettings(
    modifier: Modifier, pen: Pen, onPen: (Pen) -> Unit, speed: Float, onSpeed: (Float) -> Unit, size: Float, onSize: (Float) -> Unit, pictures: Boolean, onPictures: (Boolean) -> Unit, onClose: () -> Unit,
) {
    Surface(modifier.pointerInput(Unit) { detectTapGestures { } }, shape = RoundedCornerShape(16.dp), color = Color(0xFF1C1C1E), contentColor = Color.White, shadowElevation = 12.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mouse", Modifier.weight(1f), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.Close, "Close settings", tint = Color.White) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pen.values().forEach { p ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (p == pen) MaterialTheme.colorScheme.primary.copy(alpha = 0.32f) else Color(0xFF2C2C2E))
                            .clickable { onPen(p) }.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(p.icon, p.label, Modifier.size(22.dp), tint = Color.White)
                        Text(p.label, fontSize = 11.sp, maxLines = 1, color = Color.White)
                    }
                }
            }
            Text("How the screen comes", style = MaterialTheme.typography.labelMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(false to "Live video", true to "Pictures").forEach { (v, t) ->
                    val on = v == pictures
                    Box(
                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color(0xFF2C2C2E)).clickable(enabled = !on) { onPictures(v) },
                        contentAlignment = Alignment.Center,
                    ) { Text(t, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.onPrimary else Color.White) }
                }
            }
            Stepper("Pointer size", "${(size * 100).toInt()}%", size, 0.4f..2f, 0.1f, onSize)
            Stepper("Pointer speed", "${"%.1f".format(speed)}×", speed, 0.5f..3f, 0.1f, onSpeed)
        }
    }
}

/** A value with a smaller and a bigger button beside its slider. */
@Composable
fun Stepper(name: String, value: String, now: Float, range: ClosedFloatingPointRange<Float>, step: Float, set: (Float) -> Unit) {
    Column {
        Row { Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium); Text(value, style = MaterialTheme.typography.labelMedium) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { set((now - step).coerceIn(range)) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.Remove, "$name smaller") }
            Slider(now, set, Modifier.weight(1f).height(36.dp), valueRange = range)
            IconButton(onClick = { set((now + step).coerceIn(range)) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.Add, "$name bigger") }
        }
    }
}

