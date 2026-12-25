package com.filelink.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a new plan opened: each thing drops into the list and its light comes on, one after the other. */
@Composable
fun PlanWelcome(plan: String, unlocked: List<String>, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 22.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Spacer(Modifier.height(36.dp))
                    Text("Welcome to $plan", fontSize = 46.sp, lineHeight = 46.sp, letterSpacing = (-1.8).sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.height(12.dp))
                    Text("This is open for you now, in every room you own.", fontSize = 18.sp, lineHeight = 24.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(30.dp))
                    unlocked.forEachIndexed { i, line -> Unlocked(line, i) }
                }
                Button(onClick = onClose, modifier = Modifier.padding(vertical = 14.dp).fillMaxWidth().height(56.dp), shape = RoundedCornerShape(10.dp)) {
                    Text("Start using $plan", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun Unlocked(line: String, order: Int) {
    val drop = remember { Animatable(0f) }
    val light = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(350L + order * 170L)
        launch { drop.animateTo(1f, tween(420)) }
        delay(160)
        light.animateTo(1f, tween(520))
    }
    val lamp = MaterialTheme.colorScheme.primary
    Row(
        Modifier.padding(bottom = 22.dp).graphicsLayer { alpha = drop.value; translationY = (drop.value - 1f) * 26.dp.toPx() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (light.value < 0.45f) lerp(Color(0xFF111113), Color.White, light.value / 0.45f) else lerp(Color.White, lamp, (light.value - 0.45f) / 0.55f)
        Box(Modifier.size(46.dp).background(c, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Check, null, tint = Color.White) }
        Spacer(Modifier.width(16.dp))
        Text(line, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)
    }
}
