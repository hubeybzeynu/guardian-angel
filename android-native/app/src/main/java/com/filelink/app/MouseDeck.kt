package com.filelink.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the PC got last, so the mouse can light up the same button. */
data class Did(val what: String, val id: Long = System.nanoTime())

/**
 * A mouse to hold: its buttons click, its wheel scrolls and its back is a trackpad. Whatever is done on the screen above lights up the
 * same button here. The website has the same one (MouseDeck.tsx).
 */
@Composable
fun MouseDeck(did: Did?, held: Boolean, onClick: (String, Boolean) -> Unit, onHold: () -> Unit, onScroll: (Int) -> Unit, onSlide: (Offset) -> Unit) {
    val c = MaterialTheme.colorScheme
    var lit by remember { mutableStateOf<String?>(null) }
    var turns by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(did) { if (did != null) { lit = did.what; if (did.what == "up") turns += 1f else if (did.what == "down") turns -= 1f; delay(320); lit = null } }
    val turn by animateFloatAsState(turns, tween(350), label = "wheel")
    @Composable fun paint(on: Boolean) = animateColorAsState(if (on) c.primary else c.surfaceContainerHigh, tween(if (on) 40 else 320), label = "key").value
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(264.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Box(Modifier.width(184.dp).fillMaxHeight().clip(RoundedCornerShape(92.dp)).background(c.surfaceContainerHighest).border(2.dp, c.outlineVariant, RoundedCornerShape(92.dp))) {
                    Column {
                        Row(Modifier.fillMaxWidth().weight(0.46f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Key("Left click", paint(lit == "left" || lit == "double" || held), Modifier.weight(1f)) { onClick("left", false) }
                            Key("Right click", paint(lit == "right"), Modifier.weight(1f)) { onClick("right", false) }
                        }
                        Box(Modifier.fillMaxWidth().height(2.dp).background(c.outlineVariant))
                        Box(
                            Modifier.fillMaxWidth().weight(0.54f).pointerInput(Unit) {
                                awaitEachGesture {
                                    val first = awaitFirstDown(); first.consume(); var far = 0f
                                    while (true) {
                                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                                        if (!ch.pressed) { ch.consume(); if (far < viewConfiguration.touchSlop) onClick("left", false); break }
                                        val d = ch.position - ch.previousPosition; far += d.getDistance(); ch.consume(); if (d != Offset.Zero) onSlide(d)
                                    }
                                }
                            }, contentAlignment = Alignment.Center,
                        ) { Text("Slide here to move\nthe pointer", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = c.onSurfaceVariant, modifier = Modifier.padding(bottom = 14.dp)) }
                    }
                    val wheel = animateColorAsState(if (lit == "middle") c.primary else c.outline, label = "w").value
                    Canvas(
                        Modifier.align(Alignment.TopCenter).padding(top = 24.dp).size(36.dp, 76.dp).clip(RoundedCornerShape(18.dp)).background(wheel)
                            .semantics { contentDescription = "Middle click"; role = Role.Button; onClick { onClick("middle", false); true } }
                            .pointerInput(Unit) { detectTapGestures { onClick("middle", false) } },
                    ) {
                        val gap = 11.dp.toPx(); val off = ((-turn * 2 * gap) % gap + gap) % gap
                        var y = off - gap; while (y < size.height) { drawRoundRect(Color.White.copy(alpha = 0.85f), Offset(7.dp.toPx(), y), Size(size.width - 14.dp.toPx(), 3.dp.toPx()), CornerRadius(4f)); y += gap }
                    }
                }
            }
            // The wheel as a strip: slide it, or keep an arrow pressed.
            Column(Modifier.width(76.dp).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(c.surfaceContainerHighest).border(2.dp, c.outlineVariant, RoundedCornerShape(18.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Arrow("Scroll up", Icons.Filled.KeyboardArrowUp, paint(lit == "up"), lit == "up") { onScroll(240) }
                var pull by remember { mutableFloatStateOf(0f) }
                val bump = if (lit == "up") -10f else if (lit == "down") 10f else 0f
                val at by animateFloatAsState(if (pull != 0f) pull else bump, tween(if (pull != 0f) 0 else 260), label = "grip")
                Box(
                    Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                        var sum = 0f
                        detectVerticalDragGestures(onDragStart = { sum = 0f }, onDragEnd = { pull = 0f }, onDragCancel = { pull = 0f }) { ch, dy ->
                            ch.consume(); pull = (pull + dy).coerceIn(-36.dp.toPx(), 36.dp.toPx()); sum += dy
                            if (kotlin.math.abs(sum) > 22f) { onScroll((-sum * 5).toInt().coerceIn(-1200, 1200)); sum = 0f }
                        }
                    }, contentAlignment = Alignment.Center,
                ) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    Column(Modifier.offset(y = with(density) { (if (pull != 0f) at else at * density.density).toDp() }).fillMaxWidth().height(56.dp).clip(RoundedCornerShape(12.dp)).background(c.primary), verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                        repeat(3) { Box(Modifier.size(24.dp, 2.dp).background(c.onPrimary)) }
                    }
                }
                Arrow("Scroll down", Icons.Filled.KeyboardArrowDown, paint(lit == "down"), lit == "down") { onScroll(-240) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("Double click", Icons.Filled.AdsClick, lit == "double", Modifier.weight(1f)) { onClick("left", true) }
            Tile(if (held) "Let go" else "Hold", Icons.Filled.PanTool, held, Modifier.weight(1f), onHold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile("Right click", Icons.Filled.Mouse, lit == "right", Modifier.weight(1f)) { onClick("right", false) }
            Tile("Middle click", Icons.Filled.Mouse, lit == "middle", Modifier.weight(1f)) { onClick("middle", false) }
        }
    }
}

@Composable
private fun Key(name: String, ground: Color, m: Modifier, onPress: () -> Unit) = Box(
    m.fillMaxHeight().background(ground).semantics { contentDescription = name; role = Role.Button; onClick { onPress(); true } }.pointerInput(Unit) { detectTapGestures(onPress = { if (tryAwaitRelease()) onPress() }) },
)

@Composable
private fun Arrow(name: String, icon: ImageVector, ground: Color, on: Boolean, onStep: () -> Unit) {
    val scope = rememberCoroutineScope(); val step by rememberUpdatedState(onStep)
    Box(
        Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(12.dp)).background(ground).semantics { role = Role.Button; onClick { step(); true } }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                val job = scope.launch { while (true) { step(); delay(170) } }
                waitForUpOrCancellation(); job.cancel()
            }
        }, contentAlignment = Alignment.Center,
    ) { Icon(icon, name, tint = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun Tile(title: String, icon: ImageVector, on: Boolean, m: Modifier, onPress: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val ground by animateColorAsState(if (on) c.primary else c.surfaceContainer, tween(if (on) 40 else 320), label = "tile")
    Surface(onClick = onPress, shape = RoundedCornerShape(12.dp), color = ground, contentColor = if (on) c.onPrimary else c.onSurface, border = BorderStroke(2.dp, if (on) c.primary else c.outlineVariant), modifier = m.height(62.dp)) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1) }
    }
}
