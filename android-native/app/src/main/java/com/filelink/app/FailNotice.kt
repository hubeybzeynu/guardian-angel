package com.filelink.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Something the person asked for did not work: shown the same way on every page (the website: failNotice.ts). */
object Fails {
    class Fail(val text: String, val at: Long = System.currentTimeMillis()) { val offline = Regex("offline|did not answer|is off\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }
    var now by mutableStateOf<Fail?>(null)

    private val actions = setOf("rpcExec", "schedulePower", "cancelSchedule", "deleteDevice", "updateDevice", "shareLink", "rm", "cpmv", "mkdir", "rename")
    private val methods = setOf("clipboardWrite", "speak", "playAudio", "write", "write_text", "delete", "rename", "mkdir", "recorder", "pushToRoom", "pullFromRoom", "appAction")
    // Reads, a moving mouse, and shutdown and restart, which have a notice of their own.
    private val quiet = setOf("cursorInfo", "cursorMove", "windowList", "networkAddresses", "updateStatus", "getDns", "terminalRead", "terminalList", "shutdown", "restart")

    fun check(action: String, fields: Map<String, Any?>, e: ApiException) {
        val asked = when (action) { "control" -> fields["command"] !in quiet; "rpc" -> fields["method"] in methods; else -> action in actions }
        val text = e.message ?: return
        if (!asked || (e.status == 409 && text.contains("is using"))) return
        val old = now
        if (old != null && old.text == text && System.currentTimeMillis() - old.at < 3000) return
        now = Fail(text)
    }
}

/** Drops in at the top: a PC shakes once, its screen goes dark, a red cross is drawn, and beside it the reason. */
@Composable
fun BoxScope.FailNotice() {
    val f = Fails.now ?: return
    key(f) {
        val drop = remember { Animatable(-1f) }; val shake = remember { Animatable(0f) }; val dark = remember { Animatable(0f) }; val cross = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            launch { drop.animateTo(0f, spring(0.68f, 420f)) }
            launch { delay(200); dark.animateTo(1f, tween(450)) }
            launch { delay(320); for (x in listOf(-5f, 4f, -3f, 2f, 0f)) shake.animateTo(x, tween(80)) }
            launch { delay(600); cross.animateTo(2f, tween(420, easing = LinearEasing)) }
            delay(6000); drop.animateTo(-1f, tween(240)); if (Fails.now === f) Fails.now = null
        }
        val red = Color(0xFFFF5A5F); val body = MaterialTheme.colorScheme.outline; val lit = MaterialTheme.colorScheme.primary
        Surface(
            Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).padding(12.dp).widthIn(max = 460.dp).fillMaxWidth()
                .graphicsLayer { translationY = drop.value * 320f; alpha = 1f + drop.value }.semantics { liveRegion = LiveRegionMode.Assertive },
            shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, red.copy(alpha = 0.55f)), shadowElevation = 12.dp,
        ) {
            Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(56.dp, 46.dp).graphicsLayer { translationX = shake.value * density }) {
                    val u = size.width / 56f
                    drawRoundRect(body, Offset(3 * u, 2 * u), Size(50 * u, 33 * u), CornerRadius(5 * u))
                    drawRoundRect(lerp(lit, Color(0xFF0B0B0C), dark.value), Offset(6.5f * u, 5.5f * u), Size(43 * u, 26 * u), CornerRadius(2.5f * u))
                    drawRect(body, Offset(24 * u, 35 * u), Size(8 * u, 5 * u)); drawRoundRect(body, Offset(16 * u, 40 * u), Size(24 * u, 4 * u), CornerRadius(2 * u))
                    val a = cross.value.coerceIn(0f, 1f); val b = (cross.value - 1f).coerceIn(0f, 1f)
                    if (a > 0f) drawLine(red, Offset(22 * u, 12.5f * u), Offset((22 + 12 * a) * u, (12.5f + 12 * a) * u), 4 * u, StrokeCap.Round)
                    if (b > 0f) drawLine(red, Offset(34 * u, 12.5f * u), Offset((34 - 12 * b) * u, (12.5f + 12 * b) * u), 4 * u, StrokeCap.Round)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (f.offline) "Not possible now" else "That did not work", fontWeight = FontWeight.Bold)
                    Text(f.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { Fails.now = null }) { Icon(Icons.Filled.Close, "Close") }
            }
        }
    }
}
