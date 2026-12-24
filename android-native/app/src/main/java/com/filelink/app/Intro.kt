package com.filelink.app

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The FileLink picture, the same as on the website and the Windows app: a phone and a PC joined by one line, with the
 * logo's arrow travelling along it. [state] is one of ring, install, code, waiting, linked, control, ai, safe.
 * Everything is drawn from one clock; with the phone's animations switched off it shows the finished picture.
 */
@Composable
fun LinkScene(state: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val still = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    var t by remember(state) { mutableFloatStateOf(if (still) 4.1f else 0f) }
    if (!still) LaunchedEffect(state) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { t = (it - start) / 1000f }
    }
    val ink = MaterialTheme.colorScheme.onBackground
    val card = MaterialTheme.colorScheme.surfaceContainer
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val text = rememberTextMeasurer()
    val w = if (state == "ring") 570f else 640f
    val h = if (state == "ring") 430f else 400f
    Canvas(modifier.aspectRatio(w / h).semantics { contentDescription = "Animated picture of FileLink joining your devices" }) {
        val k = size.width / w
        withTransform({ scale(k, k, Offset.Zero) }) {
            val p = Painter(this, t, ink, card, dark, text, k)
            if (state == "ring") p.ring() else p.pair(state)
        }
    }
}

private val Blue = Color(0xFF2383FF)
private val Green = Color(0xFF4AD86B)
private val Amber = Color(0xFFFBA62A)
private val Violet = Color(0xFF8A86F0)

private class Painter(val d: DrawScope, val t: Float, val ink: Color, card: Color, dark: Boolean, val text: TextMeasurer, val k: Float) {
    val body = lerp(card, Color(0xFF7F93B5), 0.2f)
    val win = lerp(card, Color(0xFF7F93B5), 0.32f)
    val metal = lerp(card, Color(0xFF9FB0CC), 0.42f)
    val screen = if (dark) Color(0xFF040812) else Color(0xFFE3EEFF)
    val soft = ink.copy(alpha = 0.62f)
    val dim = ink.copy(alpha = 0.26f)
    val faint = ink.copy(alpha = 0.14f)

    /** 0 to 1 between [from] and [from]+[len] seconds, easing out. */
    fun p(from: Float, len: Float): Float { val x = ((t - from) / len).coerceIn(0f, 1f); return 1f - (1f - x) * (1f - x) * (1f - x) }
    fun spring(from: Float, len: Float): Float {
        val x = ((t - from) / len).coerceIn(0f, 1f) - 1f
        return 1f + 2.2f * x * x * x + 1.2f * x * x
    }
    fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, r: Float, c: Color, a: Float = 1f) = drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r), alpha = a)
    fun DrawScope.edge(x: Float, y: Float, w: Float, h: Float, r: Float, c: Color, s: Float = 1f) = drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r), Stroke(s))
    fun DrawScope.words(s: String, cx: Float, cy: Float, px: Float, c: Color, mono: Boolean = false, a: Float = 1f) {
        // Measured at the real size, then drawn in the scaled canvas, so the letters stay sharp.
        val m = text.measure(s, TextStyle(color = c, fontSize = (px * k).toSp(), fontWeight = FontWeight.SemiBold, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default))
        withTransform({ translate(cx, cy); scale(1f / k, 1f / k, Offset.Zero) }) { drawText(m, topLeft = Offset(-m.size.width / 2f, -m.size.height / 2f), alpha = a) }
    }

    fun pair(state: String) = with(d) {
        val joined = state in setOf("linked", "control", "ai", "safe")
        val wire = Path().apply { moveTo(188f, 232f); cubicTo(262f, 120f, 330f, 120f, 404f, 190f) }
        val measure = PathMeasure().apply { setPath(wire, false) }
        val waiting = state == "waiting"
        drawPath(wire, if (waiting) Blue else ink.copy(alpha = 0.3f), style = Stroke(2.5f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 7f), if (waiting) -t * 14f else 0f)))
        if (joined) {
            val live = Path(); measure.getSegment(0f, measure.length * p(0f, 0.6f), live, true)
            drawPath(live, Blue, style = Stroke(3.5f, cap = StrokeCap.Round))
        }
        if (state == "linked" || state == "ai") listOf(0.5f to false, 1.6f to true, 2.7f to false).forEach { (from, back) ->
            if (t > from) {
                val f = ((t - from) % 3.3f) / 3.3f
                val e = f * f * (3 - 2 * f)
                val at = measure.length * (if (back) 1 - e else e)
                val pos = measure.getPosition(at); val tan = measure.getTangent(at)
                val a = minOf(f / 0.12f, (1 - f) / 0.16f, 1f).coerceIn(0f, 1f)
                val deg = (kotlin.math.atan2(tan.y, tan.x) * 180 / PI).toFloat() + if (back) 180f else 0f
                withTransform({ translate(pos.x, pos.y); rotate(deg, Offset.Zero) }) {
                    drawCircle(Blue, 13f, Offset.Zero, alpha = a)
                    drawPath(Path().apply { moveTo(-8f, -7f); lineTo(9f, 0f); lineTo(-8f, 7f); lineTo(-4f, 0f); close() }, Color.White, alpha = a)
                }
            }
        }
        withTransform({ translate(0f, -3.5f + 3.5f * cos(t * 0.7f)) }) { pc(state) }
        withTransform({ translate(0f, -3.5f + 3.5f * cos(t * 0.9f + 1f)) }) { phone(state) }
    }

    fun DrawScope.pc(state: String) {
        drawPath(Path().apply { moveTo(448f, 322f); lineTo(508f, 322f); lineTo(516f, 348f); lineTo(440f, 348f); close() }, metal)
        box(426f, 344f, 104f, 8f, 4f, metal)
        box(340f, 118f, 276f, 208f, 16f, body); edge(340f, 118f, 276f, 208f, 16f, ink.copy(alpha = 0.22f))
        box(350f, 128f, 256f, 180f, 9f, screen)
        when (state) {
            "install" -> {
                words("Installing FileLink", 478f, 194f, 17f, ink)
                box(398f, 218f, 160f, 8f, 4f, faint); box(398f, 218f, 8f + 152f * p(0f, 2.8f), 8f, 4f, Blue)
            }
            "code" -> {
                words("Room code", 478f, 182f, 17f, ink)
                box(386f, 204f, 184f, 42f, 10f, faint); edge(386f, 204f, 184f, 42f, 10f, Blue, 1.5f)
                "K7P2QX".forEachIndexed { i, c -> if (t > 0.2f + i * 0.17f) words("$c", 418f + i * 24f, 225f, 21f, ink, true) }
            }
            "waiting" -> {
                for (i in 0..2) { val f = ((t + 2.4f - i * 0.8f) % 2.4f) / 2.4f; drawCircle(Blue, 7f + 62f * f, Offset(478f, 218f), alpha = (1 - f) * 0.9f, style = Stroke(2f)) }
                drawCircle(Blue, 7f, Offset(478f, 218f))
            }
            "linked" -> {
                val c = listOf(Blue, Green, Amber, Violet); val a1 = listOf(118f, 92f, 134f, 76f); val a2 = listOf(60f, 74f, 48f, 56f)
                for (i in 0..3) {
                    val f = p(0.25f + i * 0.12f, 0.5f); val x = -26f * (1 - f); val y = i * 38f
                    box(368f + x, 146f + y, 28f, 24f, 6f, c[i], f); box(408f + x, 149f + y, a1[i], 7f, 3.5f, soft, f); box(408f + x, 161f + y, a2[i], 5f, 2.5f, dim, f)
                }
            }
            "control" -> {
                box(350f, 288f, 256f, 20f, 0f, faint); box(374f, 150f, 150f, 104f, 8f, win)
                box(386f, 164f, 60f, 6f, 3f, soft); box(386f, 180f, 126f, 34f, 5f, Violet); box(386f, 224f, 54f, 18f, 6f, Blue)
                val g = roam()
                val hit = ((t % 4.4f) - 2f) / 0.7f
                if (hit in 0f..1f) drawCircle(Color.White, 6f + 20f * hit, Offset(413f, 233f), alpha = 1 - hit, style = Stroke(3f))
                val cur = Path().apply { moveTo(0f, 0f); lineTo(0f, 26f); lineTo(7f, 20f); lineTo(12f, 31f); lineTo(18f, 28f); lineTo(13f, 18f); lineTo(22f, 17f); close() }
                withTransform({ translate(560f - 146f * g, 162f + 70f * g) }) { drawPath(cur, Color.White); drawPath(cur, Color(0xFF10141C), style = Stroke(1.5f)) }
            }
            "ai" -> {
                box(430f, 146f, 160f, 34f, 12f, Blue)
                words("Find my report".take(((t - 0.3f) / 0.07f).toInt().coerceIn(0, 14)), 510f, 163f, 15f, Color.White)
                val f = p(1.7f, 0.5f); val y = 18f * (1 - f)
                box(366f, 194f + y, 176f, 62f, 12f, win, f); box(380f, 208f + y, 30f, 34f, 6f, Amber, f); box(422f, 214f + y, 96f, 7f, 3.5f, soft, f); box(422f, 229f + y, 60f, 5f, 2.5f, dim, f)
            }
            "safe" -> {
                val y = -13f * (1 - spring(0.5f, 0.5f))
                val s = Path().apply { moveTo(460f, 210f + y); lineTo(460f, 190f + y); arcTo(androidx.compose.ui.geometry.Rect(460f, 172f + y, 496f, 208f + y), 180f, 180f, false); lineTo(496f, 210f + y) }
                drawPath(s, soft, style = Stroke(8f)); box(448f, 204f, 60f, 48f, 11f, Blue)
                drawCircle(Color.White, 6f, Offset(478f, 225f)); box(475.5f, 226f, 5f, 13f, 2.5f, Color.White)
            }
        }
    }

    /** 0 while the pointer is away, 1 on the button. */
    fun roam(): Float { val f = (t % 4.4f) / 4.4f; val x = if (f < 0.4f) f / 0.4f else if (f < 0.6f) 1f else (1 - f) / 0.4f; return x * x * (3 - 2 * x) }

    fun DrawScope.phone(state: String) {
        box(84f, 150f, 104f, 202f, 22f, body); edge(84f, 150f, 104f, 202f, 22f, ink.copy(alpha = 0.22f))
        box(91f, 157f, 90f, 188f, 16f, screen); box(121f, 164f, 30f, 7f, 3.5f, dim)
        val c = Offset(136f, 240f)
        drawCircle(faint, 27f, c, style = Stroke(6f))
        val arc = Offset(109f, 213f); val sz = Size(54f, 54f); val st = Stroke(6f, cap = StrokeCap.Round)
        when (state) {
            "linked", "safe" -> {
                drawArc(Green, -90f, 360f * p(0.2f, 0.6f), false, arc, sz, style = st)
                val f = p(0.7f, 0.4f)
                if (f > 0f) {
                    val tick = Path().apply { moveTo(124f, 241f); lineTo(132f, 249f); lineTo(148f, 232f) }
                    val m = PathMeasure().apply { setPath(tick, false) }; val seg = Path(); m.getSegment(0f, m.length * f, seg, true)
                    drawPath(seg, Green, style = Stroke(6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            "control" -> { val g = roam(); drawCircle(Blue, 14f, c + Offset(20f - 36f * g, -26f + 42f * g)) }
            else -> drawArc(Blue, t * 225f % 360f, 94f, false, arc, sz, style = st)
        }
        box(104f, 292f, 64f, 7f, 3.5f, soft); box(114f, 306f, 44f, 5f, 2.5f, dim)
    }

    fun ring() = with(d) {
        val spots = listOf(Offset(122f, 96f) to "Windows app", Offset(450f, 100f) to "Android app", Offset(118f, 322f) to "Website", Offset(452f, 320f) to "Command line")
        val hub = Offset(285f, 208f)
        spots.forEachIndexed { i, (o, _) ->
            val line = Path().apply { moveTo(hub.x, hub.y); quadraticBezierTo(hub.x, o.y, o.x, o.y) }
            val m = PathMeasure().apply { setPath(line, false) }; val seg = Path()
            m.getSegment(0f, m.length * p(0.35f + i * 0.28f, 0.55f), seg, true)
            drawPath(seg, Blue, style = Stroke(3f, cap = StrokeCap.Round))
        }
        withTransform({ translate(hub.x, hub.y); val s = spring(0f, 0.7f); scale(s, s, Offset.Zero) }) {
            box(-42f, -42f, 84f, 84f, 21f, body); edge(-42f, -42f, 84f, 84f, 21f, Blue, 2f)
            val a = Path().apply { moveTo(-14f, -14.5f); lineTo(17f, 0f); lineTo(-14f, 14.5f); lineTo(-9.8f, 0f); close(); moveTo(-9.8f, 0f); lineTo(17f, 0f) }
            drawPath(a, Blue, style = Stroke(3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        spots.forEachIndexed { i, (o, label) ->
            val from = 0.55f + i * 0.28f
            if (t > from) withTransform({ translate(o.x, o.y); val s = spring(from, 0.6f).coerceAtLeast(0.05f); scale(s, s, Offset.Zero) }) {
                when (i) {
                    0 -> { box(-24f, 43f, 48f, 5f, 2.5f, metal); box(-12f, 30f, 24f, 14f, 0f, metal); box(-58f, -44f, 116f, 76f, 9f, body); box(-52f, -38f, 104f, 60f, 5f, screen)
                        for (x in listOf(-15f, 2f)) for (y in listOf(-22f, -6f)) box(x, y, 13f, 12f, 0f, Blue) }
                    1 -> { box(-27f, -50f, 54f, 100f, 12f, body); box(-22f, -45f, 44f, 90f, 8f, screen); box(-14f, -30f, 28f, 22f, 5f, Green); box(-14f, 0f, 28f, 5f, 2.5f, soft); box(-14f, 12f, 18f, 5f, 2.5f, dim) }
                    2 -> { box(-60f, -42f, 120f, 82f, 10f, body); box(-54f, -24f, 108f, 58f, 5f, screen); box(-26f, -37f, 74f, 8f, 4f, dim); box(-44f, -14f, 26f, 38f, 4f, Violet); box(-10f, -14f, 54f, 7f, 3.5f, soft); box(-10f, 0f, 40f, 5f, 2.5f, dim) }
                    else -> { box(-60f, -40f, 120f, 80f, 10f, body); box(-54f, -34f, 108f, 68f, 6f, screen)
                        drawPath(Path().apply { moveTo(-42f, -18f); lineTo(-33f, -10f); lineTo(-42f, -2f) }, Blue, style = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        box(-24f, -13f, 58f, 6f, 3f, soft); box(-42f, 12f, 44f, 5f, 2.5f, Green) }
                }
                words(label, 0f, 66f, 17f, ink)
            }
        }
    }
}

/** Slow blue light behind the signed-out screens. */
@Composable
fun StageBackground(content: @Composable BoxScope.() -> Unit) {
    val move by rememberInfiniteTransition(label = "light").animateFloat(0f, 1f, infiniteRepeatable(tween(19_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "l")
    val bg = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().background(bg).drawBehind {
        val r = size.maxDimension * 0.62f
        val a = Offset(size.width * (0.05f + 0.25f * move), size.height * (0.02f + 0.08f * move))
        drawCircle(Brush.radialGradient(listOf(Blue.copy(alpha = 0.32f), Color.Transparent), a, r), r, a)
        val b = Offset(size.width * (1.05f - 0.2f * move), size.height * 1.05f)
        drawCircle(Brush.radialGradient(listOf(Violet.copy(alpha = 0.2f), Color.Transparent), b, r), r, b)
    }, content = content)
}

/** Presses in and springs back, like every button on the website. */
@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (down) 0.96f else 1f, spring(dampingRatio = 0.45f, stiffness = 500f), label = "press")
    Button(onClick = { if (!busy) onClick() }, enabled = enabled, interactionSource = src, modifier = modifier.height(54.dp).scale(s), shape = RoundedCornerShape(16.dp)) {
        if (busy) { ClaudeSpinner(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(10.dp)) }
        Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

private val STEPS = listOf(
    Triple("ring", "All your devices, one room", "FileLink joins your PCs, phone, browser and terminal, wherever they are."),
    Triple("code", "Connect a PC with a code", "Install FileLink on the PC, type the room code, and it stays connected."),
    Triple("linked", "Send files both ways", "Files arrive at once on a PC that is on. If it is off, they wait in the room."),
    Triple("control", "Use the PC from your phone", "See its screen, move the mouse, type, and open a terminal."),
    Triple("ai", "Ask, and it gets done", "The AI assistant can find a file, check a PC or run a task for you."),
    Triple("safe", "You decide who gets in", "Make a room private, approve new devices, and remove any device at any time."),
)

/** What FileLink does, in the same six steps as the website and the Windows app. Shown once, with Skip. */
@Composable
fun IntroScreen(onDone: () -> Unit) {
    var i by remember { mutableIntStateOf(0) }
    BackHandler(enabled = i > 0) { i-- }
    val last = i == STEPS.lastIndex
    StageBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDone) { Text("Skip", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onBackground) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                Spacer(Modifier.height(24.dp))
                LinkScene(STEPS[i].first, Modifier.fillMaxWidth())
                Spacer(Modifier.height(28.dp))
                AnimatedContent(i, transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(340)) { it / 6 * dir } + fadeIn(tween(340))) togetherWith (slideOutHorizontally(tween(200)) { -it / 6 * dir } + fadeOut(tween(160)))
                }, label = "words") { n ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 150.dp)) {
                        Text(STEPS[n].second, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(STEPS[n].third, fontSize = 17.sp, lineHeight = 25.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                STEPS.indices.forEach { n ->
                    val c by animateColorAsState(if (n <= i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, label = "bar")
                    Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c))
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AnimatedVisibility(i > 0) {
                    OutlinedButton(onClick = { i-- }, modifier = Modifier.height(54.dp), shape = RoundedCornerShape(16.dp)) { Text("Back", color = MaterialTheme.colorScheme.onBackground) }
                }
                BigButton(if (last) "Start using FileLink" else "Next", { if (last) onDone() else i++ }, Modifier.weight(1f))
            }
        }
    }
}

/** The three steps of connecting a PC, in a loop beside the sign-in form. */
@Composable
fun ConnectStory(joined: Boolean, modifier: Modifier = Modifier) {
    val steps = listOf("install" to 3200L, "code" to 3000L, "linked" to 4600L)
    var n by remember { mutableIntStateOf(0) }
    LaunchedEffect(joined) { while (!joined) { kotlinx.coroutines.delay(steps[n].second); n = (n + 1) % 3 } }
    LinkScene(if (joined) "linked" else steps[n].first, modifier)
}

/** The same legal pages as the website. They open inside the app, so they work without a connection. */
val LEGAL_PAGES = listOf("privacy" to "Privacy Policy", "terms" to "Terms of Service", "refunds" to "Refund Policy", "cookies" to "Cookie Policy", "delete-data" to "Delete my data")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LegalRow(onOpen: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        LEGAL_PAGES.forEach { (k, label) -> TextButton(onClick = { onOpen(k) }) { Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
}
