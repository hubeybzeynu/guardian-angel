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

enum class PanelMode { Cursor, Keyboard }

/** What a finger does on the screen picture. */
private enum class Touch(val label: String, val hint: String, val icon: ImageVector) {
    Click("Click", "Tap to click. Tap twice for a double click. Hold for a right click.", Icons.Filled.TouchApp),
    Select("Slide", "Slide your finger to highlight text, select files, or move a window or file.", Icons.Filled.OpenWith),
    Draw("Draw", "Draw with your finger. The PC follows with the mouse button held down (Paint, whiteboards, signatures).", Icons.Filled.Draw),
    Scroll("Scroll", "Slide up or down to scroll the page under the pointer.", Icons.Filled.SwapVert),
}

private val QUICK_KEYS = listOf(
    "Enter" to "enter", "Esc" to "esc", "Backspace" to "backspace", "Space" to "space",
    "Ctrl+A" to "ctrl+a", "Ctrl+C" to "ctrl+c", "Ctrl+V" to "ctrl+v", "Ctrl+Z" to "ctrl+z",
)

private val MOVE_KEYS = listOf(
    "Tab" to "tab", "Shift+Tab" to "shift+tab", "↑" to "up", "↓" to "down", "←" to "left", "→" to "right",
)

@Composable
fun ControlTab(session: RoomSession, store: Store, target: DeviceRow?, initialMode: PanelMode = PanelMode.Cursor) {
    val scope = rememberCoroutineScope()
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

    fun fail(e: Throwable) {
        note = if (e is ApiException) e.message else "No connection. Check your internet."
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
        if (t === NoPc) return@LaunchedEffect
        try {
            screen = Api.screenSize(session, t.id)
        } catch (e: Exception) {
            fail(e)
        }
    }

    // Live view: five requests are on the way at once and each brings a frame, so the picture stays smooth on a slow connection.
    // A PC with an older agent gets one picture after another, as before.
    LaunchedEffect(live, target?.id) {
        if (!live) { frame = null; return@LaunchedEffect }
        val t = target ?: return@LaunchedEffect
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
            busy = true
            try {
                block(); note = null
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
        lastPoint = p
        act { Api.control(session, t.id, "cursorClick", mapOf("x" to p.first, "y" to p.second, "button" to button, "double" to double)) }
    }

    fun sendPath(points: List<Offset>, w: Int, h: Int) {
        val t = target ?: return
        if (points.size < 2) return
        // At most 120 points keeps the message small; the first and last are always kept.
        val step = (points.size / 120) + 1
        val picked = points.filterIndexed { i, _ -> i % step == 0 || i == points.lastIndex }
        val pts = picked.map { val s = toScreen(it, w, h); mapOf("x" to s.first, "y" to s.second) }
        lastPoint = toScreen(points.last(), w, h)
        act {
            Api.control(session, t.id, "cursorPath", mapOf("points" to pts))
        }
    }

    fun scrollBy(amount: Int, at: Pair<Int, Int>?) {
        val t = target ?: return
        val p = at ?: lastPoint ?: (screen.first / 2 to screen.second / 2)
        act { Api.control(session, t.id, "cursorScroll", mapOf("x" to p.first, "y" to p.second, "amount" to amount)) }
    }

    fun key(keys: String) {
        val t = target ?: return
        act { Api.control(session, t.id, "keyboardShortcut", mapOf("keys" to keys)) }
    }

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
    if (full && target != null) RemoteFullScreen(
        frame = if (live) frame else null, screen = screen, live = live, busy = busy, note = note,
        onLive = { live = it }, onClose = { full = false },
        onClick = { x, y, b, d -> click(x to y, b, d) },
        onPath = { pts ->
            lastPoint = pts.last()
            act { Api.control(session, target.id, "cursorPath", mapOf("points" to pts.map { mapOf("x" to it.first, "y" to it.second) })) }
        },
        onScroll = { amount, x, y -> scrollBy(amount, x to y) },
        onKey = { key(it) },
        onType = { text -> act { Api.control(session, target.id, "keyboardType", mapOf("text" to text, "enter" to false)) } },
        // Copy takes what is selected on the PC (all at once) onto the phone's clipboard; Paste puts the phone's clipboard into the PC in one go.
        onCopyToPhone = {
            act {
                val got = Api.control(session, target.id, "copyText", emptyMap()).optJSONObject("result")?.optString("text").orEmpty()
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
                else Api.control(session, target.id, "paste", mapOf("text" to t.take(20000), "enter" to false))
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
        onInstall = { which, out -> Api.installRuntime(session, target.id, which, out) },
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        if (target == null) {
            Text("Choose a device with the computer button at the top.", modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            // The screen. The picture fills the box exactly, so a touch maps straight to a point on the PC.
            val bmp = if (live) frame else null
            val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
            val blank = if (dark) Color.Black else Color.White
            Box(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp)).background(blank),
            ) {
                run {
                    val ratio = if (bmp != null) bmp.width.toFloat() / bmp.height.toFloat()
                    else (screen.first.toFloat() / screen.second.coerceAtLeast(1)).coerceIn(0.5f, 3f)
                    Box(Modifier.fillMaxWidth().aspectRatio(ratio)) {
                        if (bmp != null) Image(
                            bitmap = bmp.asImageBitmap(), contentDescription = "PC screen",
                            contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize(),
                        ) else if (live) Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { ClaudeSpinner() }
                        else Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                            Text("Live view is off. Touch here to control; turn on Live to see the PC.",
                                color = if (dark) Color(0xFF8A8A8A) else Color(0xFF8A8A8A),
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(24.dp))
                        }
                        // Touch layer
                        Box(
                            Modifier.matchParentSize()
                                .pointerInput(touch, mode, screen) {
                                    val w = size.width
                                    val h = size.height
                                    detectTapGestures(
                                        onTap = { o -> click(toScreen(o, w, h), "left", false) },
                                        onDoubleTap = { o -> click(toScreen(o, w, h), "left", true) },
                                        onLongPress = { o -> click(toScreen(o, w, h), "right", false) },
                                    )
                                }
                                .pointerInput(touch, screen) {
                                    if (touch == Touch.Click) return@pointerInput
                                    val w = size.width
                                    val h = size.height
                                    val pts = ArrayList<Offset>()
                                    detectDragGestures(
                                        onDragStart = { o -> pts.clear(); pts.add(o); stroke = listOf(o) },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            val last = pts.last()
                                            if ((change.position - last).getDistance() > 4f) {
                                                pts.add(change.position)
                                                stroke = pts.toList()
                                            }
                                        },
                                        onDragCancel = { pts.clear(); stroke = emptyList() },
                                        onDragEnd = {
                                            val done = pts.toList()
                                            if (touch == Touch.Scroll) {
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
                            lastPoint?.let { (x, y) ->
                                val px = x.toFloat() / screen.first * size.width
                                val py = y.toFloat() / screen.second * size.height
                                drawCircle(Color(0x886AA7FF), radius = 16f, center = Offset(px, py))
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
                        IconButton(onClick = { full = true }, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                            Icon(Icons.Filled.Fullscreen, "Full screen", tint = Color(0xFF8A8A8A))
                        }
                    }
                }
            }
            note?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall) }

            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = live, onCheckedChange = { live = it })
                Spacer(Modifier.width(8.dp))
                Text(if (live) "Live" else "Live view off", Modifier.weight(1f))
            }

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
                    val toKeyboard = targetState == PanelMode.Keyboard
                    (slideInHorizontally(tween(260)) { if (toKeyboard) it / 3 else -it / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(200)) { if (toKeyboard) -it / 3 else it / 3 } + fadeOut(tween(160)))
                },
                label = "panel",
            ) { m ->
                if (m == PanelMode.Cursor) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("How your finger works", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Touch.values().forEach { t ->
                                FilterChip(
                                    selected = touch == t, onClick = { touch = t },
                                    label = { Text(t.label) }, leadingIcon = { Icon(t.icon, null, Modifier.size(18.dp)) },
                                )
                            }
                        }
                        Text(touch.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        Text("Move between buttons and fields", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        KeyGrid(MOVE_KEYS, enabled = !busy) { key(it) }

                        Text("Scroll", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scrollBy(360, null) }, enabled = !busy) { Icon(Icons.Filled.KeyboardArrowUp, null); Text("Up") }
                            OutlinedButton(onClick = { scrollBy(-360, null) }, enabled = !busy) { Icon(Icons.Filled.KeyboardArrowDown, null); Text("Down") }
                        }
                        Text("Other keys", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        KeyGrid(QUICK_KEYS, enabled = !busy) { key(it) }
                    }
                } else {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                        Api.control(session, t.id, "focusApp", mapOf("pid" to pid))
                                        delay(250)
                                    }
                                    Api.control(session, t.id, "keyboardType", mapOf("text" to text, "enter" to pressEnter))
                                    text = ""
                                }
                            },
                        ) { Icon(Icons.Filled.Keyboard, null); Spacer(Modifier.width(8.dp)); Text("Type on ${target?.name ?: "PC"}", fontWeight = FontWeight.SemiBold) }
                        Text("Keys", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        KeyGrid(MOVE_KEYS + QUICK_KEYS, enabled = !busy) { key(it) }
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
                    Icon(if (m == PanelMode.Cursor) Icons.Filled.Mouse else Icons.Filled.Keyboard, null, tint = fg, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (m == PanelMode.Cursor) "Cursor" else "Keyboard", color = fg, fontWeight = FontWeight.SemiBold)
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
