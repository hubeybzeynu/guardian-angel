package com.filelink.app

import android.content.Context
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/*
 * The introduction: a real desk with a PC and a phone. Swiping up (or Next) moves the camera, and what is sent travels from one
 * device to the other. The website and the Windows app tell the same story with the same pictures (assets/story); the numbers
 * are the ones of the website's Desk.tsx and Story.tsx.
 */

/** Where the two screens are, as parts of the desk picture. */
private val PC = Rect(0.39769f, 0.24146f, 0.39769f + 0.3671f, 0.24146f + 0.36697f)
private val PHONE = Rect(0.2837f, 0.6307f, 0.2837f + 0.0581f, 0.6307f + 0.22691f)

/** The point (x, y) of the picture stands at (ax, ay) of the window, made z times bigger. */
private class Cam(val x: Float, val y: Float, val ax: Float, val ay: Float, val z: Float)
private val WIDE = Cam(0.523f, 0.52f, 0.5f, 0.5f, 1f)
private val BOTH = Cam(0.523f, 0.55f, 0.5f, 0.5f, 1.02f)
private val NEAR = Cam(PC.center.x, PC.center.y, 0.5f, 0.46f, 1.34f)
private val HAND = Cam(PHONE.center.x, PHONE.center.y, 0.5f, 0.52f, 3.9f)

private class Scene(val title: String, val text: String, val pc: String, val phone: String, val cam: Cam, val icon: ImageVector? = null, val toPc: Boolean = true)
private val SCENES = listOf(
    Scene("Your PCs, wherever you are", "This is a phone and a PC. The PC is off. Swipe up and see what FileLink does with them.", "open", "open", WIDE),
    Scene("Connect the PC once", "Install FileLink on it and type your room's code. After that it connects by itself every time it starts.", "open", "connect", BOTH, Icons.Outlined.PowerSettingsNew),
    Scene("See all of them at once", "Every PC shows a picture of its screen, renewed every 20 minutes. One that is off says when it was last on.", "wall", "wall", NEAR),
    Scene("Pick a file on the phone", "Open the room and choose what to send. The same files are there on every device.", "wall", "roomfiles", HAND),
    Scene("It arrives on the PC", "Straight into the folder you chose. If the PC is off, the file waits in the room until it starts.", "folder", "roomfiles", NEAR, Icons.Outlined.TableChart),
    Scene("Control it from the phone", "Lock it, restart it, move its mouse, see its screen or show a message on it.", "control", "control", BOTH, Icons.Outlined.Mouse),
    Scene("Know what is running", "Every app and browser window on the PC, with its memory and processor. End one with a tap.", "tasks", "tasks", NEAR, Icons.Outlined.Checklist, false),
    Scene("Run a command", "A real terminal on that PC, on your phone.", "terminal", "terminal", NEAR, Icons.Outlined.Terminal),
    Scene("Or just ask", "The AI assistant finds files, checks a PC and does the job for you.", "aianswer", "aianswer", BOTH, Icons.Outlined.SmartToy),
    Scene("Or bring your own AI", "FileLink makes a private link for Claude, ChatGPT or another assistant. Copy it.", "connectors", "cl-link", HAND),
    Scene("Paste it into Claude", "Add a custom connector there and paste the link. It checks the server, and then it is connected.", "connectors", "cl-add", HAND),
    Scene("Ask for something", "Write what you want in the chat, in your own words.", "wall", "cl-chat", HAND),
    Scene("It happens on the PC", "The screen turns blue and shows who is using it. The PC can ask you first: allow once, always or not.", "live", "cl-done", NEAR, Icons.Outlined.Mouse),
    Scene("Keep files in the room", "See how much space is left and what takes it.", "storage", "storage", NEAR, Icons.Outlined.Storage),
    Scene("You decide who gets in", "Make the room private, approve each new device, and remove any of them at any time.", "security", "security", BOTH, Icons.Outlined.Lock),
    Scene("Ready for your PCs", "Free to start. You choose a plan after you make your account.", "wall", "wall", WIDE),
)

private fun clamp(n: Float) = n.coerceIn(0f, 1f)
private fun ease(t: Float) = if (t < 0.5f) 4 * t * t * t else 1 - (-2 * t + 2).let { it * it * it } / 2
private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** 0 at rest, 1 when the next step is reached. The move happens in the middle part of the way. */
private fun way(at: Float, i: Int) = clamp((at - i - 0.22f) / 0.56f)

private suspend fun picture(ctx: Context, name: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching { ctx.assets.open(if (name.startsWith("desk")) "story/$name.webp" else "story3d/$name.webp").use { BitmapFactory.decodeStream(it) }?.asImageBitmap() }.getOrNull()
}

/** What FileLink does, once, before the first sign-in: in 3D, or with pictures where a phone cannot do that. */
@Composable
fun IntroScreen(onDone: () -> Unit) {
    var flat by remember { mutableStateOf(false) }
    if (flat) PictureStory(onDone) else Story3D(onDone) { flat = true }
}

@Composable
private fun PictureStory(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val still = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val at = remember { Animatable(0f) }
    var target by remember { mutableIntStateOf(0) }
    val last = SCENES.lastIndex
    fun go(n: Int) {
        target = n.coerceIn(0, last)
        scope.launch {
            val far = abs(target - at.value)
            if (still) at.snapTo(target.toFloat())
            else at.animateTo(target.toFloat(), tween((1300 * far / max(1f, far * 0.8f)).toInt().coerceAtLeast(200), easing = LinearEasing))
        }
    }
    BackHandler(enabled = target > 0) { go(target - 1) }

    // What the screens show changes when the travelling icon has arrived.
    val shown by remember { derivedStateOf { val i = at.value.toInt().coerceAtMost(last - 1); if (way(at.value, i) > (if (SCENES[i + 1].icon != null) 0.86f else 0.5f)) i + 1 else i } }

    val swipe = Modifier.pointerInput(Unit) {
        var way = Offset.Zero
        detectDragGestures(onDragStart = { way = Offset.Zero }, onDragEnd = {
            val d = if (abs(way.y) > abs(way.x)) way.y else way.x
            if (abs(d) > 40.dp.toPx()) go(target + if (d < 0) 1 else -1)
        }) { c, by -> c.consume(); way += by }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).then(swipe)) {
        val side = maxWidth > maxHeight
        val desk: @Composable (Modifier) -> Unit = { m ->
            Box(m) {
                DeskView({ at.value }, shown, Modifier.fillMaxSize(), fade = !side)
                val brand by animateFloatAsState(if (SCENES[shown].cam === HAND) 0f else 1f, label = "brand")
                Row(Modifier.statusBarsPadding().padding(start = 20.dp, top = 14.dp).height(44.dp).alphaOf { brand }, verticalAlignment = Alignment.CenterVertically) {
                    FileLinkLogo(38.dp); Spacer(Modifier.width(10.dp))
                    Text("FileLink", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.7).sp)
                }
            }
        }
        val words: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    SCENES.forEachIndexed { n, s ->
                        val near by remember { derivedStateOf { abs(at.value - n) < 0.42f } }
                        if (near) Column(
                            Modifier.fillMaxWidth().padding(top = 6.dp)
                                .graphicsLayer { val far = at.value - n; alpha = 1 - clamp((abs(far) - 0.24f) / 0.16f); translationY = -far * 90.dp.toPx() }
                                .then(if (n == target) Modifier else Modifier.clearAndSetSemantics { }),
                        ) {
                            Text(s.title, fontSize = 35.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.2).sp)
                            Spacer(Modifier.height(10.dp))
                            Text(s.text, fontSize = 17.sp, lineHeight = 23.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().semantics { contentDescription = "Step ${target + 1} of ${SCENES.size}" }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SCENES.indices.forEach { n ->
                        val c by animateColorAsState(if (n <= target) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, label = "bar")
                        Box(Modifier.weight(1f).height(5.dp).background(c))
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (target > 0) OutlinedButton(onClick = { go(target - 1) }, modifier = Modifier.height(56.dp)) { Text("Back", fontSize = 17.sp, color = MaterialTheme.colorScheme.onBackground) }
                    BigButton(if (target == last) "Get started" else "Next", { if (target == last) onDone() else go(target + 1) }, Modifier.weight(1f))
                }
            }
        }
        if (side) Row(Modifier.fillMaxSize()) {
            desk(Modifier.weight(1.15f).fillMaxHeight())
            words(Modifier.weight(1f).fillMaxHeight().safeDrawingPadding().padding(start = 28.dp, end = 24.dp, top = 64.dp, bottom = 16.dp))
        } else Column(Modifier.fillMaxSize()) {
            desk(Modifier.fillMaxWidth().height(minOf(this@BoxWithConstraints.maxHeight * 0.55f, this@BoxWithConstraints.maxWidth * 1.12f)))
            words(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 18.dp))
        }
        Button(onClick = onDone, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 14.dp, end = 16.dp).height(44.dp)) { Text("Skip", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    }
}

private fun Modifier.alphaOf(a: () -> Float) = graphicsLayer { alpha = a() }

@Composable
private fun DeskView(at: () -> Float, shown: Int, modifier: Modifier, fade: Boolean) {
    val ctx = LocalContext.current
    val ground = MaterialTheme.colorScheme.background
    val night = ground.luminance() < 0.5f
    val kept = remember(night) { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(night) {
        for (n in if (night) listOf("desk-off", "desk-night") else listOf("desk-dayoff", "desk-day")) picture(ctx, n)?.let { kept[n] = it }
    }
    val tone = if (night) "dark" else "light"
    fun names(i: Int) = SCENES.getOrNull(i)?.let { listOf("$tone-pc-${it.pc}", "$tone-ph-${it.phone}") } ?: emptyList()
    // Only the pictures around this step are in memory.
    LaunchedEffect(shown, night) {
        val want = (names(shown) + names(shown + 1) + names(shown - 1) + names(shown + 2)).distinct()
        kept.keys.filter { !it.startsWith("desk") && it !in want }.forEach { kept.remove(it) }
        for (n in want) if (n !in kept) picture(ctx, n)?.let { kept[n] = it }
    }
    var before by remember { mutableIntStateOf(shown) }
    var now by remember { mutableIntStateOf(shown) }
    val change = remember { Animatable(1f) }
    LaunchedEffect(shown) { if (shown != now) { before = now; now = shown; change.snapTo(0f); change.animateTo(1f, tween(300)) } }
    val on by animateFloatAsState(if (shown > 0) 1f else 0f, tween(650), label = "on")
    val painters = SCENES.map { s -> s.icon?.let { rememberVectorPainter(it) } }

    Canvas(modifier.semantics { contentDescription = "A PC and a phone on a desk" }) {
        val a = at(); val i = a.toInt().coerceIn(0, SCENES.lastIndex - 1)
        val t = way(a, i); val e = ease(t)
        val from = SCENES[i].cam; val to = SCENES[i + 1].cam
        val z = exp(mix(ln(from.z), ln(to.z), e))
        val base = max(size.width, size.height * 16 / 9)
        val w = base * z; val h = w * 9 / 16
        val x = (mix(from.ax, to.ax, e) * size.width - mix(from.x, to.x, e) * w).coerceIn(size.width - w, 0f)
        val y = (mix(from.ay, to.ay, e) * size.height - mix(from.y, to.y, e) * h).coerceIn(size.height - h, 0f)
        clipRect {
            fun part(r: Rect) = Rect(x + r.left * w, y + r.top * h, x + r.right * w, y + r.bottom * h)
            val all = Rect(x, y, x + w, y + h)
            kept[if (night) "desk-off" else "desk-dayoff"]?.let { image(it, all) }
            if (on > 0f) kept[if (night) "desk-night" else "desk-day"]?.let { image(it, all, on) }

            val pc = part(PC)
            drawRect(Color(0xFF020203), pc.topLeft, pc.size)
            // The screen switches on: a line that opens.
            if (on > 0f) {
                val f = ease(on); val cw = pc.width / 2 * f; val ch = pc.height / 2 * max(0.01f, f)
                clipRect(pc.center.x - cw, pc.center.y - ch, pc.center.x + cw, pc.center.y + ch) {
                    screens(kept["$tone-pc-${SCENES[before].pc}"], kept["$tone-pc-${SCENES[now].pc}"], change.value, pc)
                }
            }
            val ph = part(PHONE)
            val round = Path().apply { addRoundRect(RoundRect(ph, CornerRadius(ph.width * 0.155f))) }
            clipPath(round) {
                drawRect(if (night) Color(0xFF18181A) else Color.White, ph.topLeft, ph.size)
                screens(kept["$tone-ph-${SCENES[before].phone}"], kept["$tone-ph-${SCENES[now].phone}"], change.value, Rect(ph.left, ph.top + ph.height * 0.05f, ph.right, ph.bottom))
                drawRoundRect(Color.Black, Offset(ph.center.x - ph.width * 0.135f, ph.top + ph.height * 0.015f), Size(ph.width * 0.27f, ph.height * 0.027f), CornerRadius(ph.width))
            }
            if (fade) drawRect(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground), size.height * 0.78f, size.height), Offset(0f, size.height * 0.78f), Size(size.width, size.height * 0.22f))

            // What is on its way.
            val p = painters[i + 1]
            if (p != null && t > 0f && t < 1f) {
                val f = (if (SCENES[i + 1].toPc) PHONE else PC).center; val g = (if (SCENES[i + 1].toPc) PC else PHONE).center
                val k = ease(clamp((t - 0.08f) / 0.78f)); val up = sin(k * PI).toFloat()
                val c = Offset(x + mix(f.x, g.x, k) * w, y + (mix(f.y, g.y, k) - up * 0.1f) * h)
                val alpha = minOf(clamp(t / 0.1f), clamp((1 - t) / 0.12f)); val s = 62.dp.toPx() * (1 + up * 0.5f)
                val ring = s * 1.22f
                drawRoundRect(Lamp.copy(alpha = 0.25f), Offset(c.x - ring / 2, c.y - ring / 2), Size(ring, ring), CornerRadius(ring * 0.28f), alpha = alpha)
                drawRoundRect(Lamp, Offset(c.x - s / 2, c.y - s / 2), Size(s, s), CornerRadius(s * 0.25f), alpha = alpha)
                translate(c.x - s * 0.28f, c.y - s * 0.28f) { with(p) { draw(Size(s * 0.56f, s * 0.56f), alpha, ColorFilter.tint(Color.White)) } }
            }
        }
    }
}

private fun DrawScope.image(b: ImageBitmap, r: Rect, alpha: Float = 1f) =
    drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), IntOffset(r.left.toInt(), r.top.toInt()), IntSize(r.width.toInt() + 1, r.height.toInt() + 1), alpha, filterQuality = FilterQuality.Medium)

/** One picture after another on the same screen, filling it from the top. */
private fun DrawScope.screens(old: ImageBitmap?, new: ImageBitmap?, f: Float, r: Rect) {
    for ((b, a) in listOf((old ?: new) to 1f, new to f)) {
        if (b == null) continue
        val s = max(r.width / b.width, r.height / b.height)
        val sw = (r.width / s).toInt().coerceIn(1, b.width); val sh = (r.height / s).toInt().coerceIn(1, b.height)
        drawImage(b, IntOffset((b.width - sw) / 2, 0), IntSize(sw, sh), IntOffset(r.left.toInt(), r.top.toInt()), IntSize(r.width.toInt() + 1, r.height.toInt() + 1), a, filterQuality = FilterQuality.Medium)
    }
}
