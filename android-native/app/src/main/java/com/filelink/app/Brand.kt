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

/** Opening screen: the logo switches on, then the screen closes to a line and the app is there. */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val on = remember { Animatable(0f) }
    val off = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        on.animateTo(1f, tween(560, easing = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)))
        delay(650); off.animateTo(1f, tween(380, easing = CubicBezierEasing(0.6f, 0f, 0.3f, 1f))); onDone()
    }
    val ground = stageGround()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).switchOn { 1f - off.value * 0.999f }.background(ground), contentAlignment = Alignment.Center) {
        Row(Modifier.switchOn { on.value }.background(ground).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FileLinkLogo(64.dp)
            Spacer(Modifier.width(16.dp))
            Text("FileLink", color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.ExtraBold, fontSize = 46.sp, letterSpacing = (-1.6).sp)
        }
    }
}

/** The loading spinner: one blue arc turning on its own, in the main colour. */
@Composable
fun ClaudeSpinner(
    modifier: Modifier = Modifier,
    strokeWidth: androidx.compose.ui.unit.Dp = 3.dp,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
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
 * Opens a section the way the website does: a spinner while the account is read from the database again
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
            // An older server does not send a picture at all: keep the one we have.
            val picture = if (!j.has("picture")) user.picture else if (j.isNull("picture")) null else j.optString("picture").ifBlank { null }
            val now = user.copy(
                username = j.optString("username").ifBlank { user.username }, nickname = if (j.isNull("nickname")) null else j.optString("nickname").ifBlank { null },
                tierLabel = tier.ifBlank { user.tierLabel }, picture = picture,
            )
            if (now != user) onUser(now)
        }
        val left = 350 - (System.currentTimeMillis() - started)
        if (left > 0) delay(left)
        ready = true
    }
    if (ready) content() else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        ClaudeSpinner(); Spacer(Modifier.height(14.dp))
        Text("Loading from the database", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}


/** Claude's "working" mark: three small orange dots that bounce and fade in turn. */
@Composable
fun ClaudeDots(modifier: Modifier = Modifier, dot: androidx.compose.ui.unit.Dp = 4.dp) {
    val t = rememberInfiniteTransition(label = "dots")
    val dotColor = MaterialTheme.colorScheme.primary
    val ph by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "ph")
    Canvas(modifier.then(Modifier.size(width = dot * 5.2f, height = dot * 2.6f))) {
        val r = dot.toPx() / 2f
        for (i in 0..2) {
            val x = (ph + (2 - i) * 0.18f) % 1f
            val wave = kotlin.math.sin(x * Math.PI.toFloat()).coerceIn(0f, 1f)
            drawCircle(
                color = dotColor.copy(alpha = 0.35f + 0.65f * wave),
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
