package com.filelink.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class PowerState { Waiting, Sending, Going, Failed }

/** Shutting down or restarting PCs now. It lives outside the screens, so the notice stays when another section is opened. */
class PowerJob(val action: String, val names: List<String>, val together: Boolean) {
    val states = mutableStateMapOf<String, PowerState>().apply { names.forEach { put(it, PowerState.Waiting) } }
    val notes = mutableStateMapOf<String, String>()
    var done by mutableStateOf(false)
    val count get() = names.count { states[it] == PowerState.Going || states[it] == PowerState.Failed }

    /** One after the other, or every PC at the same moment. */
    suspend fun run(send: suspend (Int) -> Unit) = kotlinx.coroutines.coroutineScope {
        suspend fun one(i: Int) {
            states[names[i]] = PowerState.Sending
            try { send(i); states[names[i]] = PowerState.Going }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { notes[names[i]] = if (e is ApiException) e.message ?: "It did not work" else "No connection"; states[names[i]] = PowerState.Failed }
        }
        if (together) names.indices.map { launch { one(it) } }.forEach { it.join() }
        else names.indices.forEach { if (it > 0) delay(900); one(it) }
        done = true
    }
}

/** The moments before a planned shutdown at which the notice comes by itself, also when it was closed. Same as the website (powerJob.ts). */
val WARN_AT = listOf(300, 120, 30, 0)
fun warnStep(secondsLeft: Long): Int = WARN_AT.indexOfLast { secondsLeft <= it }

/** A small PC. Its picture folds into a line and goes out, like a screen that is switched off. */
@Composable
fun PowerPc(state: PowerState, restart: Boolean, width: Dp, once: Boolean = false) {
    val t = rememberInfiniteTransition(label = "pc")
    val loop by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "off")
    val one = remember(state) { Animatable(0f) }
    LaunchedEffect(state) { if (once && state == PowerState.Going) one.animateTo(1f, tween(1700)) }
    val k = if (state != PowerState.Going || restart) 0f else if (once) one.value * 0.7f else loop
    val edge = MaterialTheme.colorScheme.outline
    Box(contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.size(width, width * 52f / 64f)) {
            val u = size.width / 64f
            fun r(c: Color, x: Float, y: Float, w: Float, h: Float, q: Float, a: Float = 1f) = drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(q * u), alpha = a)
            r(edge, 0f, 0f, 64f, 42f, 5f); r(Color.Black, 3f, 3f, 58f, 36f, 3f); r(edge, 27f, 42f, 10f, 7f, 0f); r(edge, 18f, 48f, 28f, 4f, 2f)
            fun ease(a: Float, b: Float) = FastOutSlowInEasing.transform(((k - a) / (b - a)).coerceIn(0f, 1f))
            val sy = (1f - ease(0.2f, 0.42f) * 0.94f) * (1f - ease(0.6f, 0.68f)); val sx = 1f - ease(0.42f, 0.62f)
            val a = if (state == PowerState.Sending) 0.55f + 0.45f * kotlin.math.abs(kotlin.math.sin(loop * 12.56f)) else 1f
            if (sx > 0f && sy > 0f) r(if (state == PowerState.Failed) Color(0xFFE5484D) else Color(0xFF2383FF), 5f + 27f * (1 - sx), 5f + 16f * (1 - sy), 54f * sx, 32f * sy, 1.5f, a)
        }
        if (restart && state != PowerState.Failed) Icon(Icons.Filled.Refresh, null, Modifier.padding(top = width * 0.13f).size(width * 0.4f).rotate(if (state == PowerState.Waiting) 0f else loop * 720f), tint = Color.White)
    }
}

@Composable
private fun NoticeCard(content: @Composable ColumnScope.() -> Unit) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    Popup(alignment = Alignment.TopCenter, properties = PopupProperties(focusable = false)) {
        AnimatedVisibility(visibleState = state, enter = slideInVertically { -it * 2 }, exit = slideOutVertically { -it * 2 }) {
            Surface(shape = RoundedCornerShape(14.dp), shadowElevation = 12.dp, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth()) {
                Column(Modifier.padding(16.dp), content = content)
            }
        }
    }
}

@Composable
private fun NoticeHead(title: String, sub: String, state: PowerState, restart: Boolean, onHide: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    PowerPc(state, restart, 64.dp); Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
    IconButton(onClick = onHide) { Icon(Icons.Filled.Close, "Hide") }
}

/** "1 of 5", with every PC of the list step by step. */
@Composable
fun PowerJobNotice(job: PowerJob, onHide: () -> Unit) {
    val restart = job.action == "restart"
    LaunchedEffect(job.done) { if (job.done && job.states.values.all { it == PowerState.Going }) { delay(12_000); onHide() } }
    NoticeCard {
        NoticeHead(if (restart) "Restarting" else "Shutting down", if (job.names.size == 1) job.names[0] else "${if (job.together) "All at once" else "One by one"}, ${job.count} of ${job.names.size}",
            if (job.done && job.states.values.all { it == PowerState.Failed }) PowerState.Failed else PowerState.Going, restart, onHide)
        if (job.names.size > 1) Row(Modifier.padding(top = 12.dp, bottom = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            job.names.forEach { n -> Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(when (job.states[n]) { PowerState.Going -> MaterialTheme.colorScheme.primary; PowerState.Failed -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.outlineVariant })) }
        }
        if (job.names.size > 1 || job.states[job.names[0]] == PowerState.Failed) Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            job.names.forEach { n ->
                val st = job.states[n] ?: PowerState.Waiting
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PowerPc(st, restart, 32.dp, true); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text(n, fontWeight = FontWeight.SemiBold, maxLines = 1); job.notes[n]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
                    Text(when (st) { PowerState.Waiting -> "Waiting"; PowerState.Sending -> "Sending"; PowerState.Going -> "Going down"; PowerState.Failed -> "Failed" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** A planned one: the time that is left, and the button that stops it. */
@Composable
fun PowerPlanNotice(g: PowerGroup, now: Long, onStop: () -> Unit, onHide: () -> Unit) {
    val restart = g.action == "restart"; val left = g.fireAtMs - now
    NoticeCard {
        NoticeHead(if (left <= 0) g.ing else "${if (restart) "Restarts" else "Shuts down"} in ${countdown(left + 999)}", if (g.count > 3) "${g.count} PCs" else g.names, if (left <= 0) PowerState.Going else PowerState.Waiting, restart, onHide)
        if (left > 0) {
            LinearProgressIndicator(progress = { (left / 300_000f).coerceIn(0f, 1f) }, modifier = Modifier.padding(top = 12.dp).fillMaxWidth(), color = Color(0xFFFFB547))
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Save open work on the PC.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (g.mayStop) OutlinedButton(onClick = onStop, shape = RoundedCornerShape(8.dp)) { Text(if (restart) "Don't restart" else "Don't shut down") }
            }
        }
    }
}

/** Starts the job so that it goes on when the screen that started it is left. */
fun startPower(scope: CoroutineScope, session: RoomSession, action: String, team: List<DeviceRow>, together: Boolean) {
    val job = PowerJob(action, team.map { it.name }, together); PowerUi.job = job
    scope.launch { job.run { i -> Api.control(session, team[i].id, action, mapOf("seconds" to 0)) } }
}
