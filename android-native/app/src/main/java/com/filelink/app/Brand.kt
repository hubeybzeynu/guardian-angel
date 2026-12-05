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

/** Opening screen: the logo grows in, the name fades up, then the app continues. */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val scale = remember { Animatable(0.6f) }
    val fade = remember { Animatable(0f) }
    val text = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        scale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 180f))
    }
    LaunchedEffect(Unit) { fade.animateTo(1f, tween(350)) }
    LaunchedEffect(Unit) {
        delay(300); text.animateTo(1f, tween(450))
        delay(650); onDone()
    }
    Box(Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FileLinkLogo(112.dp, Modifier.scale(scale.value).alpha(fade.value))
            Spacer(Modifier.height(22.dp))
            Text(
                "FILELINK", modifier = Modifier.alpha(text.value),
                color = Color(0xFF2982F3), fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 8.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Your files and PCs, in one private room",
                modifier = Modifier.alpha(text.value),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
            )
        }
    }
}

/** The loading spinner: one warm-orange arc turning on its own, like Claude's. */
@Composable
fun ClaudeSpinner(
    modifier: Modifier = Modifier,
    strokeWidth: androidx.compose.ui.unit.Dp = 3.dp,
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(0xFFC15F3C),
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
