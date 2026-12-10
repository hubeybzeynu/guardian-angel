package com.filelink.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** The FileLink logo, drawn exactly like the website's: dark tile, blue-to-violet ring, blue arrow. */
@Composable
fun FileLinkLogo(size: Dp, modifier: Modifier = Modifier) {
    val light = androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() > 0.5f
    Canvas(modifier.size(size)) {
        val k = this.size.width / 512f
        val ring = Brush.linearGradient(
            listOf(Color(0xFF4F9AEB), Color(0xFF7B87EE)),
            start = Offset(0f, 0f), end = Offset(this.size.width, this.size.height),
        )
        drawRoundRect(if (light) Color(0xFFFFFFFF) else Color(0xFF18171C), Offset(3f * k, 3f * k), Size(506f * k, 506f * k), CornerRadius(124f * k))
        drawRoundRect(ring, Offset(3f * k, 3f * k), Size(506f * k, 506f * k), CornerRadius(124f * k), style = Stroke(5f * k))
        val arrow = Path().apply {
            moveTo(170.4f * k, 167.7f * k)
            lineTo(359f * k, 256.2f * k)
            lineTo(170.4f * k, 344.7f * k)
            lineTo(196f * k, 256.2f * k)
            close()
        }
        val blue = Color(0xFF2982F3)
        val st = Stroke(18f * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(arrow, blue, style = st)
        drawLine(blue, Offset(196f * k, 256.2f * k), Offset(359f * k, 256.2f * k), strokeWidth = 18f * k, cap = StrokeCap.Round)
    }
}

/** Opening screen, like the website's: the logo with a soft pulsing glow, the name, and a pinging dot beside "PC TO PC TRANSFER". */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val scale = remember { Animatable(0.7f) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 200f)) }
    LaunchedEffect(Unit) { fade.animateTo(1f, tween(400)) }
    LaunchedEffect(Unit) { delay(2400); onDone() }
    val inf = rememberInfiniteTransition(label = "splash")
    val glow by inf.animateFloat(0.25f, 0.6f, infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    val ping by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "ping")
    val blue = Color(0xFF2982F3)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.alpha(fade.value)) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(180.dp)) {
                    drawCircle(Brush.radialGradient(listOf(blue.copy(alpha = glow), Color.Transparent)))
                }
                FileLinkLogo(96.dp, Modifier.scale(scale.value))
            }
            Spacer(Modifier.height(20.dp))
            Text("FileLink", color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 26.sp)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(blue.copy(alpha = 0.6f * (1f - ping)), radius = size.minDimension / 2 * (0.5f + ping * 0.5f))
                        drawCircle(blue, radius = size.minDimension * 0.18f)
                    }
                }
                Spacer(Modifier.width(7.dp))
                Text("PC TO PC TRANSFER", color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 2.sp)
            }
        }
    }
}

/** The loading spinner: one blue arc turning on its own, the same blue as the website. */
@Composable
fun ClaudeSpinner(
    modifier: Modifier = Modifier,
    strokeWidth: androidx.compose.ui.unit.Dp = 3.dp,
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(0xFF2982F3),
) {
    val t = rememberInfiniteTransition(label = "spin")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "angle")
    Canvas(modifier.then(Modifier.size(36.dp))) {
        val w = strokeWidth.toPx()
        drawArc(
            color = color, startAngle = angle, sweepAngle = 100f, useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
            size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
    }
}

/** A loading line: the spinner, centred, where a thin bar used to be. */
@Composable
fun LoadingRow() {
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
        ClaudeSpinner(Modifier.size(28.dp), strokeWidth = 3.dp)
    }
}

/**
 * Opens a section the way the website does: a blue spinner while the account is read from the database again
 * (so the plan and name are current), then the section. Shows the section anyway if the phone is offline.
 */
@Composable
fun LoadGate(user: User, onUser: (User) -> Unit, key: Any?, content: @Composable () -> Unit) {
    var ready by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        val started = System.currentTimeMillis()
        runCatching {
            val j = Api.call("userMe", user = user, readTimeoutMs = 12_000)
            val tier = j.optString("tierLabel", "")
            if (tier.isNotBlank() && tier != user.tierLabel) onUser(user.copy(tierLabel = tier))
        }
        val left = 350 - (System.currentTimeMillis() - started)
        if (left > 0) delay(left)
        ready = true
    }
    if (ready) content() else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ClaudeSpinner() }
}


/** Claude's "working" mark: three small orange dots that bounce and fade in turn. */
@Composable
fun ClaudeDots(modifier: Modifier = Modifier, dot: androidx.compose.ui.unit.Dp = 4.dp) {
    val t = rememberInfiniteTransition(label = "dots")
    val ph by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "ph")
    Canvas(modifier.then(Modifier.size(width = dot * 5.2f, height = dot * 2.6f))) {
        val r = dot.toPx() / 2f
        for (i in 0..2) {
            val x = (ph + (2 - i) * 0.18f) % 1f
            val wave = kotlin.math.sin(x * Math.PI.toFloat()).coerceIn(0f, 1f)
            drawCircle(
                color = androidx.compose.ui.graphics.Color(0xFFD97757).copy(alpha = 0.35f + 0.65f * wave),
                radius = r * (0.8f + 0.5f * wave),
                center = androidx.compose.ui.geometry.Offset(r * 1.3f + i * r * 3.2f, size.height / 2f - wave * r * 0.9f),
            )
        }
    }
}

/** Label that gently fades in and out while something is running (like Claude's "Thinking…"). */
@Composable
fun ShimmerText(text: String, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = androidx.compose.ui.text.TextStyle.Default, color: androidx.compose.ui.graphics.Color) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val a by t.animateFloat(0.45f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "a")
    androidx.compose.material3.Text(text, modifier, color = color.copy(alpha = a), style = style, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}
