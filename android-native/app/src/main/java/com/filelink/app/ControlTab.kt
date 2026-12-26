package com.filelink.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PanelMode(val label: String) { Keyboard("Keyboard"), Cursor("Mouse"), Display("Display") }

/** What a finger does on the screen picture. */
private enum class Touch(val label: String, val hint: String, val icon: ImageVector) {
    Click("Move and click", "Slide to move the pointer. Tap to click there, tap twice for a double click, hold for a right click. Two fingers zoom.", Icons.Filled.TouchApp),
    Select("Select", "Slide your finger to highlight text, select files, or move a window or file.", Icons.Filled.OpenWith),
    Draw("Draw", "Draw with your finger. The PC follows with the mouse button held down (Paint, whiteboards, signatures).", Icons.Filled.Draw),
    Scroll("Scroll", "Slide up or down to scroll the page under the pointer.", Icons.Filled.SwapVert),
}

private val QUICK_KEYS = listOf(
    "Enter" to "enter", "Esc" to "esc", "Backspace" to "backspace", "Space" to "space",
    "Ctrl+A" to "ctrl+a", "Ctrl+C" to "ctrl+c", "Ctrl+V" to "ctrl+v", "Ctrl+Z" to "ctrl+z",
)

/** Keys a phone's keyboard does not have. */
private val MORE_KEYS = listOf(
    "Win" to "win", "Alt+Tab" to "alt+tab", "Alt+F4" to "alt+f4", "Ctrl+X" to "ctrl+x", "Ctrl+Y" to "ctrl+y", "Ctrl+S" to "ctrl+s",
    "Desktop" to "win+d", "Files" to "win+e", "Run" to "win+r", "Tasks" to "ctrl+shift+esc", "Home" to "home", "End" to "end", "F5" to "f5", "F11" to "f11",
)

private val MOVE_KEYS = listOf(
    "Tab" to "tab", "Shift+Tab" to "shift+tab", "↑" to "up", "↓" to "down", "←" to "left", "→" to "right",
)

@Composable
fun ControlTab(session: RoomSession, store: Store, target: DeviceRow?, initialMode: PanelMode = PanelMode.Cursor, anyOn: Boolean = true, onChoose: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val appCtx = androidx.compose.ui.platform.LocalContext.current
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var screen by remember { mutableStateOf(1920 to 1080) }
    var live by remember { mutableStateOf(false) }
    var bump by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var full by remember { mutableStateOf(false) }

    var mode by remember { mutableStateOf(initialMode) }
    var touch by remember { mutableStateOf(Touch.Click) }
    var lastPoint by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var stroke by remember { mutableStateOf<List<Offset>>(emptyList()) }

    var apps by remember { mutableStateOf<List<AppWindow>>(emptyList()) }
    var appsLoading by remember { mutableStateOf(false) }
    var pickedPid by remember { mutableStateOf<Int?>(null) }
    var text by remember { mutableStateOf("") }
    var pressEnter by remember { mutableStateOf(false) }

    // Without a PC there is a pretend one, so everything here can be tried.
    val practice = remember(target === NoPc) { if (target === NoPc) PracticePc() else null }
    val mark = remember { PointerMark() }
    var at by remember { mutableStateOf(Offset(0.33f, 0.35f)) } // where the pointer is, as a part of the screen
    var did by remember { mutableStateOf<Did?>(null) }
    var held by remember { mutableStateOf(false) }
    var mouseOn by remember { mutableStateOf(true) }
    var keysOn by remember { mutableStateOf(true) }
    var marksOn by remember { mutableStateOf(true) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pointerSize by remember { mutableFloatStateOf(Api.pointerSize) }
    // The direct line: `shown` as soon as there is something to look at, `line` when mouse and keyboard go over it.
    var shown by remember { mutableStateOf<LiveLine?>(null) }
    var line by remember { mutableStateOf<LiveLine?>(null) }
    var seenAt by remember { mutableStateOf<Offset?>(null) }
    var pictures by remember { mutableStateOf(Api.livePictures) }
    fun show(what: String) {
        did = Did(what)
        if (marksOn) scope.launch { mark.show(when (what) { "up" -> PointerMark.Kind.Up; "down" -> PointerMark.Kind.Down; "right" -> PointerMark.Kind.RightClick; else -> PointerMark.Kind.Click }) }
    }
    suspend fun ctl(id: String, command: String, extra: Map<String, Any?> = emptyMap()): org.json.JSONObject {
        line?.let { return it.call(command, extra) }
        if (practice == null) return Api.control(session, id, command, extra)
        practice.run(command, extra); frame = practice.picture()
        return org.json.JSONObject()
    }

    // Only one at a time uses the mouse and keyboard of a PC. This one is held by somebody else.
    var inUse by remember(target?.id) { mutableStateOf(false) }
    fun fail(e: Throwable) {
        note = if (e is ApiException) e.message else "No connection. Check your internet."
        inUse = e is ApiException && e.status == 409 && e.message?.contains("is using") == true
    }

    suspend fun grab() {
        val t = target ?: return
        val b64 = Api.screenshot(session, t.id)
        val bmp = withContext(Dispatchers.Default) {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        if (bmp != null) frame = bmp
    }

    // New PC picked: read its screen size and show a first picture.
    LaunchedEffect(target?.id) {
        val t = target ?: return@LaunchedEffect
        frame = null; live = false; lastPoint = null; note = null
        if (practice != null) { screen = PracticePc.W to PracticePc.H; live = true; frame = practice.picture(); return@LaunchedEffect }
        try {
            screen = Api.screenSize(session, t.id)
        } catch (e: Exception) {
            fail(e)
        }
    }

    // Live view: real video straight from the PC. Only where that is not possible (an old FileLink there, a network that blocks it):
    // five requests are on the way at once and each brings a frame, so the picture stays smooth on a slow connection.
    // A PC with an older agent gets one picture after another, as before.
    LaunchedEffect(live, target?.id, pictures) {
        if (practice != null) { frame = if (live) practice.picture() else null; return@LaunchedEffect }
        if (!live) { frame = null; return@LaunchedEffect }
        val t = target ?: return@LaunchedEffect
        note = null
        while (!pictures) {
            val v = LiveLine(appCtx, this, session, t.id)
            v.onSize = { w, h -> if (w > 0 && h > 0) screen = w to h }
            v.onPointer = { x, y -> if (!held) { val p = Offset(x.toFloat() / screen.first, y.toFloat() / screen.second); at = p; seenAt = p } }
            shown = v
            try { v.start(); line = v; note = null; v.ended.await() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                val m = e.message ?: ""
                if (m.contains("did not allow") || m.contains("switched off")) { fail(e); live = false }
                break
            } finally { line = null; shown = null; v.close() }
        }
        var last = 0; var old = false; var bad = 0
        kotlinx.coroutines.coroutineScope {
            repeat(5) { n ->
                launch {
                    delay(n * 110L)
                    while (true) {
                        if (old) {
                            if (n > 0) return@launch
                            try { grab(); note = null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { fail(e); delay(2500) }
                            delay(300); continue
                        }
                        try {
                            val f = Api.liveFrame(session, t.id)
                            bad = 0
                            if (f.seq < last && last - f.seq < 60) continue
                            last = f.seq
                            if (f.width > 0) screen = f.width to f.height
                            val img = f.image ?: continue
                            val bmp = withContext(Dispatchers.Default) { val b = Base64.decode(img, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size) }
                            if (bmp != null && f.seq >= last) { frame = bmp; note = null }
                            // This server counts requests: one frame at a time, with a pause.
                            if (f.wait > 0) { if (n > 0) return@launch; delay(f.wait.toLong()) }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                            val m = e.message ?: ""
                            if (m.contains("nsupported") || m.contains("Unknown request")) old = true
                            else { if (++bad > 6) fail(e); delay(700) }
                        }
                    }
                }
            }
        }
    }

    // After an action, show what happened (unless live view already does).
    LaunchedEffect(bump) {
        // Live view off = blank screen, so nothing to refresh after an action.
    }

    // Keyboard mode needs the list of apps.
    suspend fun loadApps() {
        val t = target?.takeIf { it !== NoPc } ?: return
        appsLoading = true
        try {
            apps = Api.typeTargets(session, t.id)
            if (apps.none { it.pid == pickedPid }) pickedPid = null
        } catch (e: Exception) {
            fail(e)
        }
        appsLoading = false
    }

    // Opened straight into Keyboard: fetch the app list and keep the screen live.
    LaunchedEffect(target?.id) {
        if (initialMode == PanelMode.Keyboard && target != null) {
            loadApps()
        }
    }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            busy = line == null
            try {
                block(); note = null; inUse = false
            } catch (e: Exception) {
                fail(e)
            }
            busy = false
            bump++
        }
    }

    fun toScreen(p: Offset, w: Int, h: Int): Pair<Int, Int> {
        val x = (p.x / w.coerceAtLeast(1)).coerceIn(0f, 1f) * screen.first
        val y = (p.y / h.coerceAtLeast(1)).coerceIn(0f, 1f) * screen.second
        return x.toInt() to y.toInt()
    }

    fun click(p: Pair<Int, Int>, button: String, double: Boolean) {
        val t = target ?: return
        lastPoint = p; at = Offset(p.first.toFloat() / screen.first, p.second.toFloat() / screen.second); show(if (double) "double" else button)
        act { ctl(t.id, "cursorClick", mapOf("x" to p.first, "y" to p.second, "button" to button, "double" to double)) }
    }

    fun sendPath(points: List<Offset>, w: Int, h: Int) {
        val t = target ?: return
        if (points.size < 2) return
        // At most 120 points keeps the message small; the first and last are always kept.
        val step = (points.size / 120) + 1
        val picked = points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
        val pts = picked.map { val s = toScreen(it, w, h); mapOf("x" to s.first, "y" to s.second) }
        lastPoint = toScreen(points.last(), w, h); at = Offset(points.last().x / w, points.last().y / h)
        act {
            ctl(t.id, "cursorPath", mapOf("points" to pts))
        }
    }

    fun scrollBy(amount: Int, to: Pair<Int, Int>?) {
        val t = target ?: return
        val p = to ?: lastPoint ?: (screen.first / 2 to screen.second / 2)
        show(if (amount > 0) "up" else "down")
        act { ctl(t.id, "cursorScroll", mapOf("x" to p.first, "y" to p.second, "amount" to amount)) }
    }

    fun key(keys: String) {
        val t = target ?: return
        act { ctl(t.id, "keyboardShortcut", mapOf("keys" to keys)) }
    }

    fun here() = (at.x * screen.first).toInt().coerceIn(0, screen.first - 1) to (at.y * screen.second).toInt().coerceIn(0, screen.second - 1)
    // Only the newest position matters: one move is on the way at a time and the ones in between are dropped.
    var moving by remember { mutableStateOf(false) }
    fun slideBy(x: Float, y: Float) {
        val t = target ?: return
        at = Offset((at.x + x).coerceIn(0f, 1f), (at.y + y).coerceIn(0f, 1f)); lastPoint = here()
        line?.let { l -> val p = here(); scope.launch { try { l.move(p.first, p.second) } catch (e: Exception) { fail(e) } }; return }
        if (moving) return
        moving = true
        scope.launch { var sent: Pair<Int, Int>? = null; try { while (sent != here()) { sent = here(); ctl(t.id, "cursorMove", mapOf("x" to sent.first, "y" to sent.second)); delay(if (practice != null) 16 else 60) } } catch (e: Exception) { fail(e) }; moving = false }
    }

    fun slide(d: Offset) = slideBy(d.x * 1.6f / 1000f, d.y * 1.6f / 1000f * screen.first / screen.second)
    /** How far the finger went, as a part of the screen. */
    fun hold(down: Boolean, x: Int, y: Int) { val t = target ?: return; at = Offset(x.toFloat() / screen.first, y.toFloat() / screen.second); act { ctl(t.id, if (down) "cursorDown" else "cursorUp", mapOf("x" to x, "y" to y, "button" to "left")) } }
    fun goTo(x: Int, y: Int) { at = Offset(x.toFloat() / screen.first, y.toFloat() / screen.second); line?.let { l -> scope.launch { try { l.move(x, y) } catch (e: Exception) { fail(e) } } } }
    val slideNow by rememberUpdatedState<(Float, Float) -> Unit> { x, y -> slideBy(x, y) }

    var openLinkSheet by remember { mutableStateOf(false) }
    if (openLinkSheet && target != null) androidx.compose.ui.window.Dialog(onDismissRequest = { openLinkSheet = false }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 560.dp)) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Open file / link", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    IconButton(onClick = { openLinkSheet = false }) { Icon(Icons.Filled.Close, "Close") }
                }
                OpenLinkSection(session, target, listOf(target))
            }
        }
    }
    var remoteAlert by remember { mutableStateOf(false) }
    var remoteSend by remember { mutableStateOf(false) }
    var remoteFiles by remember { mutableStateOf(false) }
    if (target != null && remoteAlert) RemoteAlertSheet(session, target) { remoteAlert = false }
    if (target != null && remoteSend) RemoteSendFile(session, target) { remoteSend = false }
    if (target != null && remoteFiles) RemoteExplorerSheet(session, target) { remoteFiles = false }
    // Free again: the line goes away by itself.
    LaunchedEffect(inUse, target?.id) {
        while (inUse && target != null) {
            kotlinx.coroutines.delay(4_000)
            val by = runCatching { Api.call("pcUser", mapOf("target" to target.id), session = session) }.getOrNull() ?: continue
            if (by.isNull("usedBy") || by.optJSONObject("usedBy")?.optBoolean("mine") == true) { inUse = false; note = null }
        }
    }
    fun take() { act { Api.call("pcTake", mapOf("target" to (target?.id ?: "")), session = session, user = store.getUser()) } }
    if (full && target != null) RemoteFullScreen(
        frame = if (live) frame else null, screen = screen, live = live, busy = busy, note = note, onTake = if (inUse) ({ take() }) else null,
        onLive = { live = it }, onClose = { full = false },
        onClick = { x, y, b, d -> click(x to y, b, d) },
        onPath = { pts ->
            lastPoint = pts.last()
            act { ctl(target.id, "cursorPath", mapOf("points" to pts.map { mapOf("x" to it.first, "y" to it.second) })) }
        },
        onScroll = { amount, x, y -> scrollBy(amount, x to y) },
        onKey = { key(it) },
        onType = { text -> act { ctl(target.id, "keyboardType", mapOf("text" to text, "enter" to false)) } },
        // Copy takes what is selected on the PC (all at once) onto the phone's clipboard; Paste puts the phone's clipboard into the PC in one go.
        onCopyToPhone = {
            act {
                val got = ctl(target.id, "copyText", emptyMap()).optJSONObject("result")?.optString("text").orEmpty()
                val cm = appCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                if (got.isNotEmpty()) cm.setPrimaryClip(android.content.ClipData.newPlainText("FileLink", got))
                android.widget.Toast.makeText(appCtx, if (got.isEmpty()) "Nothing was selected on ${target.name}" else "Copied ${got.length} characters to your phone", android.widget.Toast.LENGTH_SHORT).show()
            }
        },
        onPasteFromPhone = {
            act {
                val cm = appCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(appCtx)?.toString().orEmpty()
                if (t.isEmpty()) android.widget.Toast.makeText(appCtx, "Your phone clipboard is empty", android.widget.Toast.LENGTH_SHORT).show()
                else ctl(target.id, "paste", mapOf("text" to t.take(20000), "enter" to false))
            }
        },
        onOpenLink = { openLinkSheet = true },
        onAlert = { remoteAlert = true },
        onSendFile = { remoteSend = true },
        onExplorer = { remoteFiles = true },
        pcName = target.name,
        onExec = { cmd, line -> Api.exec(session, target.id, cmd, line) },
        onShell = { sh, line, cwd, onCall, out -> Api.runShell(session, target.id, sh, line, cwd, onCall, out) },
        onLiveCmd = { id, text -> if (text == null) Api.liveStop(session, target.id, id) else Api.liveInput(session, target.id, id, text) },
        video = shown?.let { v -> { m -> LiveVideo(v.web, m) } }, videoOn = line != null,
        onMove = if (line != null) ({ x, y -> goTo(x, y) }) else null, onHold = if (line != null) ({ d, x, y -> hold(d, x, y) }) else null, seenAt = seenAt,
        pictures = pictures, onPictures = { pictures = it; Api.livePictures = it },
        onInstall = { which, out -> Api.installRuntime(session, target.id, which, out) },
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        if (target == null) {
            Text("Choose a device with the computer button at the top.", modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            if (practice != null) Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (anyOn) "Practice screen. Tap, scroll, draw and type. Select a PC to use a real one." else "Practice screen. No PC is on right now.", Modifier.weight(1f), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp)); Button(onClick = onChoose, shape = RoundedCornerShape(8.dp)) { Text("Select PC") }
                }
            }
            // The screen. The picture fills the box exactly, so a touch maps straight to a point on the PC.
            val bmp = if (live) frame else null
            val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
            val blank = if (dark) Color.Black else Color.White
            Box(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp)).background(blank),
            ) {
                run {
                    val ratio = if (bmp != null && line == null) bmp.width.toFloat() / bmp.height.toFloat()
                    else (screen.first.toFloat() / screen.second.coerceAtLeast(1)).coerceIn(0.5f, 3f)
                    Box(Modifier.fillMaxWidth().aspectRatio(ratio).graphicsLayer { scaleX = zoom; scaleY = zoom; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(at.x, at.y) }) {
                        if (!full) shown?.let { LiveVideo(it.web, Modifier.matchParentSize()) }
                        if (line != null) Unit
                        else if (bmp != null) Image(
                            bitmap = bmp.asImageBitmap(), contentDescription = "PC screen",
                            contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize(),
                        ) else if (live) Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { ClaudeSpinner() }
                        else Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                            Text("Slide here to move the pointer, tap to click. Press Show the screen to see the PC.",
                                color = if (dark) Color(0xFF8A8A8A) else Color(0xFF8A8A8A),
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(24.dp))
                        }
                        // Touch layer
                        Box(
                            Modifier.matchParentSize()
                                .pointerInput(touch, mode, screen, mouseOn, line != null) {
                                    if (!mouseOn) return@pointerInput
                                    val w = size.width
                                    val h = size.height
                                    detectTapGestures(
                                        onTap = { o -> click(toScreen(o, w, h), "left", false) },
                                        // On the direct line a tap clicks at once, and Windows makes a double click of two.
                                        onDoubleTap = if (line != null) null else { o -> click(toScreen(o, w, h), "left", true) },
                                        onLongPress = { o -> click(toScreen(o, w, h), "right", false) },
                                    )
                                }
                                // Sliding moves the pointer by how far the finger goes, as on the full screen. The page behind must not scroll with it.
                                .pointerInput(touch, mouseOn) {
                                    if (touch != Touch.Click) return@pointerInput
                                    awaitEachGesture {
                                        val first = awaitFirstDown(requireUnconsumed = false)
                                        var gone = 0f; var moves = false
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val down = ev.changes.filter { it.pressed }
                                            if (down.isEmpty()) break
                                            if (down.size >= 2) { moves = true; zoom = (zoom * ev.calculateZoom()).coerceIn(1f, 5f); ev.changes.forEach { it.consume() }; continue }
                                            val c = down.first(); val d = c.position - c.previousPosition
                                            gone += d.getDistance()
                                            if (!moves && gone > viewConfiguration.touchSlop * 0.6f) moves = true
                                            if (moves) { if (mouseOn && c.id == first.id) slideNow(d.x * Api.pointerSpeed / size.width, d.y * Api.pointerSpeed / size.height); c.consume() }
                                        }
                                    }
                                }
                                .pointerInput(touch, screen, mouseOn, line != null) {
                                    if (touch == Touch.Click || !mouseOn) return@pointerInput
                                    val w = size.width
                                    val h = size.height
                                    val pts = ArrayList<Offset>(); val straight = line != null; var turned = 0f
                                    detectDragGestures(
                                        onDragStart = { o ->
                                            pts.clear(); pts.add(o); stroke = listOf(o); turned = 0f
                                            if (straight && touch != Touch.Scroll) toScreen(o, w, h).let { hold(true, it.first, it.second) }
                                        },
                                        onDrag = { change, by ->
                                            change.consume()
                                            if (straight && touch == Touch.Scroll) {
                                                turned += by.y / h * screen.second * 1.5f
                                                if (kotlin.math.abs(turned) >= 30f) { scrollBy(turned.toInt(), toScreen(pts.first(), w, h)); turned = 0f }
                                            } else if (straight) toScreen(change.position, w, h).let { goTo(it.first, it.second) }
                                            val last = pts.last()
                                            if ((change.position - last).getDistance() > 4f) {
                                                pts.add(change.position)
                                                stroke = pts.toList()
                                            }
                                        },
                                        onDragCancel = { if (straight && touch != Touch.Scroll) pts.lastOrNull()?.let { o -> toScreen(o, w, h).let { hold(false, it.first, it.second) } }; pts.clear(); stroke = emptyList() },
                                        onDragEnd = {
                                            val done = pts.toList()
                                            if (straight) { if (touch != Touch.Scroll) toScreen(done.last(), w, h).let { hold(false, it.first, it.second) } }
                                            else if (touch == Touch.Scroll) {
                                                if (done.size >= 2) {
                                                    val a = toScreen(done.first(), w, h)
                                                    val b = toScreen(done.last(), w, h)
                                                    // Finger down = page moves down = wheel up (positive).
                                                    val amount = ((b.second - a.second) * 1.5f).toInt().coerceIn(-1200, 1200)
                                                    if (amount != 0) scrollBy(amount, a)
                                                }
                                            } else {
                                                sendPath(done, w, h)
                                            }
                                            pts.clear()
                                            scope.launch { delay(900); stroke = emptyList() }
                                        },
                                    )
                                },
                        )
                        // What the finger drew
                        Canvas(Modifier.matchParentSize()) {
                            if (stroke.size > 1) {
                                val path = Path().apply {
                                    moveTo(stroke.first().x, stroke.first().y)
                                    stroke.drop(1).forEach { lineTo(it.x, it.y) }
                                }
                                drawPath(
                                    path, Color(0xFF2383FF),
                                    style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                )
                            }
                            livePointer(Offset(at.x * size.width, at.y * size.height), 0.75f * density * pointerSize / zoom, mark)
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
                        IconButton(onClick = { full = true }, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                            Icon(Icons.Filled.Fullscreen, "Full screen", tint = Color(0xFF8A8A8A))
                        }
                    }
                }
            }
            if (inUse) Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(note ?: "Somebody else is using this PC.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(8.dp)); Button(onClick = { take() }, shape = RoundedCornerShape(8.dp)) { Text("Take over") }
                }
            } else note?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall) }

            if (practice == null) Button(onClick = { live = !live }, shape = RoundedCornerShape(8.dp), modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(50.dp),
                colors = if (live) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors()) {
                Icon(if (live) Icons.Filled.Stop else Icons.Filled.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(if (live) "Stop the screen" else "Show the screen", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(10.dp))

            // Cursor | Keyboard switch (the pill slides)
            ModeSwitch(mode) { m ->
                mode = m
                if (m == PanelMode.Keyboard) {
                    scope.launch { loadApps() }
                }
            }

            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    val toKeyboard = targetState.ordinal > initialState.ordinal
                    (slideInHorizontally(tween(260)) { if (toKeyboard) it / 3 else -it / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(200)) { if (toKeyboard) -it / 3 else it / 3 } + fadeOut(tween(160)))
                },
                label = "panel",
            ) { m ->
                if (m == PanelMode.Cursor) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OnOff(if (mouseOn) "Mouse is on" else "Mouse is off, you only watch", mouseOn) { mouseOn = it }
                        NotNow(!mouseOn) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        MouseDeck(did, held, { b, d -> click(here(), b, d) }, {
                            val t = target; val (x, y) = here(); val was = held; held = !held
                            if (t != null) act { ctl(t.id, if (was) "cursorUp" else "cursorDown", mapOf("x" to x, "y" to y, "button" to "left")) }
                        }, { scrollBy(it, here()) }, { slide(it) })
                        Text("Your finger on the screen", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Touch.values().forEach { t ->
                                FilterChip(
                                    selected = touch == t, onClick = { touch = t },
                                    label = { Text(t.label) }, leadingIcon = { Icon(t.icon, null, Modifier.size(18.dp)) },
                                )
                            }
                        }
                        Text(touch.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        } }
                    }
                } else if (m == PanelMode.Display) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LiveWay(pictures) { pictures = it; Api.livePictures = it }
                        Named("Zoom", "${(zoom * 100).toInt()}%"); Slider(zoom, { zoom = it }, valueRange = 1f..5f)
                        Stepper("Pointer size", "${(pointerSize * 100).toInt()}%", pointerSize, 0.4f..2f, 0.1f) { pointerSize = it; Api.keepPointer(size = it) }
                        OnOff("Show clicks and scrolling", marksOn) { marksOn = it }
                        OutlinedButton(onClick = { full = true }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) { Icon(Icons.Filled.Fullscreen, null); Spacer(Modifier.width(8.dp)); Text("Full screen") }
                    }
                } else {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OnOff(if (keysOn) "Keyboard is on" else "Keyboard is off", keysOn) { keysOn = it }
                        NotNow(!keysOn) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Send the text to", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            IconButton(onClick = { scope.launch { loadApps() } }) { Icon(Icons.Filled.Refresh, "Refresh apps") }
                        }
                        if (appsLoading) LoadingRow()
                        AppRow("Whatever window is in front right now", "", pickedPid == null) { pickedPid = null }
                        apps.forEach { a -> AppRow(a.label, a.title, pickedPid == a.pid) { pickedPid = a.pid } }
                        OutlinedTextField(
                            value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Text to type") }, minLines = 3, shape = RoundedCornerShape(8.dp),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = pressEnter, onCheckedChange = { pressEnter = it })
                            Spacer(Modifier.width(8.dp))
                            Text("Press Enter after")
                        }
                        Button(
                            enabled = !busy && text.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp),
                            onClick = {
                                val t = target ?: return@Button
                                val pid = pickedPid
                                act {
                                    if (pid != null) {
                                        ctl(t.id, "focusApp", mapOf("pid" to pid))
                                        delay(250)
                                    }
                                    ctl(t.id, "keyboardType", mapOf("text" to text, "enter" to pressEnter))
                                    text = ""; focus.clearFocus() // the phone's keyboard goes, so the PC can be seen
                                }
                            },
                        ) { Icon(Icons.Filled.Keyboard, null); Spacer(Modifier.width(8.dp)); Text("Type on ${target?.name ?: "PC"}", fontWeight = FontWeight.SemiBold) }
                        Text("Keys", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        KeyGrid(MOVE_KEYS + QUICK_KEYS + MORE_KEYS, enabled = !busy) { key(it) }
                        } }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Modifier.horizontalScrollCompat(): Modifier =
    this.then(Modifier.horizontalScroll(rememberScrollState()))

@Composable
private fun ModeSwitch(mode: PanelMode, onChange: (PanelMode) -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp),
    ) {
        PanelMode.values().forEach { m ->
            val on = mode == m
            val bg by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color.Transparent, tween(220), label = "bg")
            val fg by animateColorAsState(if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, tween(220), label = "fg")
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(bg).clickable { onChange(m) },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(when (m) { PanelMode.Cursor -> Icons.Filled.Mouse; PanelMode.Keyboard -> Icons.Filled.Keyboard; else -> Icons.Filled.DesktopWindows }, null, tint = fg, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(m.label, color = fg, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun KeyGrid(keys: List<Pair<String, String>>, enabled: Boolean, onKey: (String) -> Unit) {
    keys.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (label, k) ->
                FilledTonalButton(
                    onClick = { onKey(k) }, enabled = enabled, modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge) }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun AppRow(label: String, title: String, selected: Boolean, onPick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable { onPick() },
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onPick)
            Column(Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Real video, or single pictures as before. */
@Composable
internal fun LiveWay(pictures: Boolean, set: (Boolean) -> Unit) = Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text("How the screen comes", fontWeight = FontWeight.Medium)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
        listOf(false to "Live video", true to "Pictures").forEach { (v, t) ->
            val on = v == pictures
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(8.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent).clickable(enabled = !on) { set(v) },
                contentAlignment = Alignment.Center,
            ) { Text(t, fontWeight = FontWeight.SemiBold, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    Text(
        if (pictures) "The old way, through the server. Slower, but works in every network." else "Real video straight from the PC. Where that is not possible, pictures come by themselves.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Named(name: String, value: String) = Row { Text(name, Modifier.weight(1f), fontWeight = FontWeight.Medium); Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun OnOff(name: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onChange(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Switch(on, onChange)
}
