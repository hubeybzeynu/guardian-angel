package com.filelink.app

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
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
import kotlin.math.sin

/**
 * The FileLink picture, the same as on the website and the Windows app: a phone whose light reaches a PC and switches
 * it on. [state] is one of ring, install, code, waiting, linked, control, ai, safe. Drawn from one clock; with the phone's animations switched off it shows the finished picture.
 */
@Composable
fun LinkScene(state: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val still = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    var t by remember(state) { mutableFloatStateOf(if (still) 2.6f else 0f) }
    if (!still) LaunchedEffect(state) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { t = (it - start) / 1000f }
    }
    val text = rememberTextMeasurer()
    val night = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val h = if (state == "ring") 300f else 400f
    Canvas(modifier.aspectRatio(640f / h).semantics { contentDescription = "Animated picture of a phone reaching a PC" }) {
        val k = size.width / 640f
        withTransform({ scale(k, k, Offset.Zero) }) {
            val p = Painter(this, t, text, k, night)
            if (state == "ring") p.row() else p.pair(state)
        }
    }
}

private class Painter(val d: DrawScope, val t: Float, val text: TextMeasurer, val k: Float, night: Boolean) {
    /** Letters and shapes on a lit screen or on paper. */
    val PineInk = Color(0xFF06182F)
    val Mist = Color.White
    val PineFrame = if (night) FrameOnDark else FrameOnLight
    val dark = Color(0xFF111113)
    val far = if (night) Color(0xFF333337) else Color(0xFFA9BFE0)
    val farScreen = if (night) Color(0xFF1B1B1E) else Color(0xFFD3E1F7)
    val hand = if (night) Color(0xFFF1F2F4) else Color(0xFF18181A)
    val handScreen = if (night) Color(0xFF18181A) else Color.White
    val track = Color(0xFF77777F)
    val quiet = if (night) Color(0xFFADADB1) else Color(0xFF4F545C)
    val soft = PineInk.copy(alpha = 0.45f)

    fun p(from: Float, len: Float): Float { val x = ((t - from) / len).coerceIn(0f, 1f); return 1f - (1f - x) * (1f - x) * (1f - x) }
    fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, r: Float, c: Color, a: Float = 1f) = drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r), alpha = a)
    fun DrawScope.shape(c: Color, a: Float = 1f, build: Path.() -> Unit) = drawPath(Path().apply(build), c, alpha = a)
    fun DrawScope.words(s: String, cx: Float, cy: Float, px: Float, c: Color, code: Boolean = false, left: Boolean = false) {
        val m = text.measure(s, TextStyle(color = c, fontSize = (px * k).toSp(), fontWeight = FontWeight.Bold, fontFamily = if (code) CodeLettering else Lettering))
        withTransform({ translate(cx, cy); scale(1f / k, 1f / k, Offset.Zero) }) { drawText(m, topLeft = Offset(if (left) 0f else -m.size.width / 2f, -m.size.height / 2f)) }
    }
    /** A lit surface that switches on: a line widens, then opens. */
    fun DrawScope.lit(x: Float, y: Float, w: Float, h: Float, r: Float, from: Float) {
        val f = p(from, 0.55f); if (f <= 0f) return
        val wide = (f / 0.4f).coerceIn(0f, 1f); val open = ((f - 0.4f) / 0.6f).coerceIn(0.02f, 1f)
        box(x + w / 2 * (1 - wide), y + h / 2 * (1 - open), w * wide, h * open, if (open < 1f) 2f else r, Lamp)
    }

    fun pair(state: String) = with(d) {
        val on = state in setOf("linked", "control", "ai", "safe")
        box(0f, 360f, 640f, 4f, 0f, PineFrame)
        for (x in listOf(24f, 150f)) {
            box(x + 44f, 312f, 24f, 42f, 0f, far); box(x + 26f, 352f, 60f, 10f, 0f, far)
            box(x, 236f, 112f, 78f, 6f, far); box(x + 5f, 241f, 102f, 68f, 3f, farScreen)
        }
        val beam: Path.() -> Unit = { moveTo(170f, 246f); lineTo(306f, 48f); lineTo(306f, 262f); lineTo(170f, 296f); close() }
        if (on) { val f = p(0f, 0.3f); withTransform({ scale(f.coerceAtLeast(0.01f), 1f, Offset(170f, 270f)) }) { shape(Lamp, 0.3f, beam) } }
        if (state == "waiting") withTransform({ rotate(-1f + 8f * sin(t * 1.2f), Offset(170f, 270f)) }) { shape(Lamp, 0.2f, beam) }
        box(424f, 274f, 64f, 66f, 0f, PineFrame); box(380f, 338f, 152f, 24f, 0f, PineFrame)
        box(292f, 34f, 328f, 244f, 14f, PineFrame); box(304f, 46f, 304f, 220f, 6f, dark)
        if (on) lit(304f, 46f, 304f, 220f, 6f, 0.25f)
        val ready = t > 0.7f
        when (state) {
            "install" -> { words("Installing FileLink", 336f, 140f, 21f, Mist, left = true); box(336f, 168f, 240f, 14f, 3f, track); box(336f, 168f, 6f + 234f * p(0f, 2.8f), 14f, 3f, Lamp) }
            "code" -> { words("Room code", 456f, 112f, 21f, Mist); "K7P2QX".forEachIndexed { i, c -> if (t > 0.2f + i * 0.17f) words("$c", 381f + i * 30f, 164f, 40f, Mist, true) } }
            "waiting" -> drawRoundRect(Color(0xFFADADB1), Offset(396f, 112f), Size(120f, 86f), CornerRadius(8f), Stroke(4f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 10f), -t * 14f)))
            "linked" -> for (i in 0..2) {
                val s = t - 0.5f - i * 0.34f; if (s < 0f) continue
                val f = (s % 3f) / 3f; val e = 1f - (1f - (f / 0.5f).coerceIn(0f, 1f)).let { it * it * it }
                val a = minOf(f / 0.1f, (1f - f) / 0.08f, 1f).coerceIn(0f, 1f); val x = 330f + i * 88f
                withTransform({ translate(-150f * (1 - e), 78f * (1 - e)); scale(0.35f + 0.65f * e, 0.35f + 0.65f * e, Offset(x + 35f, 149f)) }) {
                    shape(Mist, a) { moveTo(x, 98f); lineTo(x + 52f, 98f); lineTo(x + 70f, 116f); lineTo(x + 70f, 200f); lineTo(x, 200f); close() }
                    shape(PineInk, a) { moveTo(x + 52f, 98f); lineTo(x + 52f, 116f); lineTo(x + 70f, 116f); close() }
                    box(x + 12f, 138f, listOf(46f, 34f, 42f)[i], 7f, 0f, PineInk, a); box(x + 12f, 154f, listOf(30f, 44f, 24f)[i], 7f, 0f, soft, a); box(x + 12f, 170f, listOf(40f, 26f, 36f)[i], 7f, 0f, soft, a)
                }
            }
            "control" -> if (ready) {
                box(330f, 76f, 200f, 142f, 5f, Mist); box(330f, 76f, 200f, 22f, 5f, PineInk)
                box(350f, 118f, 120f, 8f, 0f, PineInk); box(350f, 136f, 86f, 8f, 0f, soft); box(350f, 176f, 72f, 26f, 4f, PineInk)
                val hit = ((t % 4.4f) - 2f) / 0.7f
                if (hit in 0f..1f) drawCircle(PineInk, 8f + 28f * hit, Offset(386f, 189f), alpha = 1 - hit, style = Stroke(4f))
                val g = roam()
                withTransform({ translate(540f - 158f * g, 110f + 78f * g) }) {
                    val cur = Path().apply { moveTo(0f, 0f); lineTo(0f, 34f); lineTo(9f, 26f); lineTo(16f, 41f); lineTo(24f, 37f); lineTo(17f, 23f); lineTo(29f, 23f); close() }
                    drawPath(cur, PineInk); drawPath(cur, Mist, style = Stroke(2f))
                }
            }
            "ai" -> if (ready) {
                box(406f, 72f, 182f, 42f, 5f, PineInk)
                words("Find my report".take(((t - 0.8f) / 0.07f).toInt().coerceIn(0, 14)), 424f, 93f, 18f, Mist, left = true)
                val f = p(1.9f, 0.4f)
                if (f > 0f) clipRect(324f, 184f - 48f * f, 540f, 184f + 48f * f) {
                    box(324f, 136f, 216f, 96f, 5f, Mist)
                    shape(PineInk) { moveTo(342f, 154f); lineTo(372f, 154f); lineTo(384f, 166f); lineTo(384f, 214f); lineTo(342f, 214f); close() }
                    box(402f, 164f, 112f, 9f, 0f, PineInk); box(402f, 184f, 70f, 8f, 0f, soft)
                }
            }
            "safe" -> if (ready) {
                val y = -16f * (1 - p(1f, 0.35f))
                drawPath(Path().apply { moveTo(430f, 148f + y); lineTo(430f, 122f + y); arcTo(androidx.compose.ui.geometry.Rect(430f, 96f + y, 482f, 148f + y), 180f, 180f, false); lineTo(482f, 148f + y) }, PineInk, style = Stroke(12f))
                box(408f, 140f, 96f, 78f, 8f, PineInk); drawCircle(Lamp, 8f, Offset(456f, 172f)); box(452f, 174f, 8f, 20f, 0f, Lamp)
            }
        }
        withTransform({ rotate(-9f, Offset(130f, 262f)) }) {
            box(82f, 166f, 100f, 196f, 18f, hand); box(91f, 178f, 82f, 172f, 9f, handScreen)
            box(103f, 192f, 58f, 44f, 4f, Lamp); box(103f, 250f, 58f, 9f, 2f, hand); box(103f, 268f, 36f, 9f, 2f, track)
            if (state == "control") { val g = roam(); drawCircle(PineInk, 12f, Offset(146f - 26f * g, 200f + 28f * g)) }
        }
    }

    /** 0 while the pointer is away, 1 on the button. */
    fun roam(): Float { val f = (t % 4.4f) / 4.4f; val x = if (f < 0.4f) f / 0.4f else if (f < 0.6f) 1f else (1 - f) / 0.4f; return x * x * (3 - 2 * x) }

    /** The four places FileLink runs, on one floor, switching on one after another. */
    fun row() = with(d) {
        box(0f, 250f, 640f, 4f, 0f, PineFrame)
        fun laptop(x: Float, i: Int, inside: DrawScope.() -> Unit) {
            shape(PineFrame) { moveTo(x - 84f, 238f); lineTo(x + 84f, 238f); lineTo(x + 76f, 250f); lineTo(x - 76f, 250f); close() }
            box(x - 70f, 146f, 140f, 92f, 7f, PineFrame); box(x - 64f, 152f, 128f, 80f, 3f, dark); lit(x - 64f, 152f, 128f, 80f, 3f, 0.25f + i * 0.22f)
            if (t > 0.7f + i * 0.22f) inside()
        }
        laptop(92f, 0) { box(38f, 162f, 108f, 12f, 3f, PineInk); box(38f, 184f, 34f, 40f, 0f, soft); box(82f, 184f, 64f, 8f, 0f, PineInk); box(82f, 200f, 44f, 8f, 0f, soft) }
        box(250f, 204f, 36f, 32f, 0f, PineFrame); box(224f, 234f, 88f, 16f, 0f, PineFrame)
        box(182f, 88f, 172f, 118f, 7f, PineFrame); box(188f, 94f, 160f, 106f, 3f, dark); lit(188f, 94f, 160f, 106f, 3f, 0.47f)
        if (t > 0.92f) for (x in listOf(242f, 270f)) for (y in listOf(122f, 148f)) box(x, y, 24f, 22f, 0f, PineInk)
        box(376f, 124f, 64f, 126f, 11f, hand); box(382f, 133f, 52f, 108f, 5f, dark); lit(382f, 133f, 52f, 108f, 5f, 0.69f)
        if (t > 1.14f) { box(392f, 146f, 32f, 26f, 3f, PineInk); box(392f, 184f, 32f, 7f, 0f, PineInk); box(392f, 200f, 20f, 7f, 0f, soft) }
        laptop(532f, 3) { drawPath(Path().apply { moveTo(482f, 166f); lineTo(496f, 178f); lineTo(482f, 190f) }, PineInk, style = Stroke(7f)); box(506f, 184f, 52f, 8f, 0f, PineInk); box(482f, 208f, 40f, 8f, 0f, soft) }
        listOf(92f to "Website", 268f to "Windows app", 408f to "Android app", 532f to "Command line").forEach { (x, s) -> words(s, x, 275f, 17f, quiet) }
    }
}

/** The signed-out screens: the picture on top, the form below. */
@Composable
fun StageBackground(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), content = content)

@Composable
fun EveningRoom(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) = Box(modifier.fillMaxWidth().background(stageGround()).statusBarsPadding(), content = content)

/** The main button of a screen. */
@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    Button(onClick = { if (!busy) onClick() }, enabled = enabled, modifier = modifier.height(56.dp)) {
        if (busy) { ClaudeSpinner(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(10.dp)) }
        Text(text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
        Column(Modifier.fillMaxSize()) {
        EveningRoom {
            LinkScene(STEPS[i].first, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 64.dp, bottom = 20.dp))
            TextButton(onClick = onDone, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) { Text("Skip", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = MaterialTheme.colorScheme.onBackground) }
        }
        Column(Modifier.weight(1f).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                AnimatedContent(i, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(90)) }, label = "words") { n ->
                    Column(Modifier.fillMaxWidth()) {
                        Text(STEPS[n].second, fontSize = 40.sp, lineHeight = 41.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.3).sp)
                        Spacer(Modifier.height(12.dp))
                        Text(STEPS[n].third, fontSize = 19.sp, lineHeight = 26.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                STEPS.indices.forEach { n ->
                    val c by animateColorAsState(if (n <= i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, label = "bar")
                    Box(Modifier.weight(1f).height(5.dp).background(c))
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AnimatedVisibility(i > 0) {
                    OutlinedButton(onClick = { i-- }, modifier = Modifier.height(54.dp), shape = RoundedCornerShape(8.dp)) { Text("Back", color = MaterialTheme.colorScheme.onBackground) }
                }
                BigButton(if (last) "Start using FileLink" else "Next", { if (last) onDone() else i++ }, Modifier.weight(1f))
            }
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
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        LEGAL_PAGES.forEach { (k, label) -> TextButton(onClick = { onOpen(k) }) { Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
}
