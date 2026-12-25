package com.filelink.app

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Adding a PC in two steps, like on the website: get the app on the PC, then type a code there. The code is used once and lasts ten
 * minutes; this screen waits and says so when the PC has joined.
 */
@Composable
fun AddPcScreen(session: RoomSession, user: User, onJoined: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val site = Api.sites.first()
    val address = site.removePrefix("https://") + "/get"
    var step by remember { mutableIntStateOf(0) }
    var round by remember { mutableIntStateOf(0) }
    var pairing by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf<String?>(null) }
    var left by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    var lost by remember { mutableStateOf(false) }
    var joined by remember { mutableStateOf<String?>(null) }

    // Opens a code and watches it until the PC has used it.
    LaunchedEffect(step, round) {
        if (step != 1 || joined != null) return@LaunchedEffect
        problem = null; code = null; lost = false
        try {
            val j = Api.call("pairCreate", mapOf("kind" to "desktop"), session = session, user = user, readTimeoutMs = 20_000)
            pairing = j.getString("pairingId"); code = j.getString("code")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { problem = errText(e); return@LaunchedEffect }
        val end = System.currentTimeMillis() + 10 * 60_000
        while (true) {
            left = ((end - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
            if (left % 2 == 0) try {
                val s = Api.call("pairStatus", mapOf("pairingId" to pairing), user = user, readTimeoutMs = 10_000)
                lost = false
                when (s.optString("status")) {
                    "redeemed" -> { pairing = null; joined = s.optJSONObject("device")?.optString("name")?.ifBlank { null } ?: "The PC"; onJoined(); return@LaunchedEffect }
                    "expired", "cancelled" -> { pairing = null; code = null; problem = "This code is no longer valid. Make a new one."; return@LaunchedEffect }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { lost = true }
            if (left == 0) { pairing = null; code = null; problem = "This code is no longer valid. Make a new one."; return@LaunchedEffect }
            delay(1000)
        }
    }
    // Leaving closes a code that nobody used.
    fun drop() { val p = pairing ?: return; pairing = null; CoroutineScope(Dispatchers.IO).launch { runCatching { Api.call("pairCancel", mapOf("pairingId" to p), user = user, readTimeoutMs = 8_000) } } }
    val close = { drop(); onClose() }
    val back = { if (step == 1 && joined == null) { drop(); step = 0 } else close() }

    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (step == 1 && joined == null) IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } else Spacer(Modifier.width(12.dp))
                    Row(Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (n in 0..2) Box(Modifier.weight(1f).height(5.dp).background(if (n <= (if (joined != null) 2 else step)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                    }
                    IconButton(onClick = close) { Icon(Icons.Filled.Close, "Close") }
                }
                AnimatedContent(if (joined != null) 2 else step, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
                    val d = if (targetState > initialState) 1 else -1
                    slideInHorizontally(tween(300)) { it * d } togetherWith slideOutHorizontally(tween(300)) { -it * d }
                }, label = "step") { n ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
                        LinkScene(when { n == 0 -> "install"; n == 2 -> "linked"; else -> "waiting" }, Modifier.fillMaxWidth().padding(vertical = 14.dp))
                        when (n) {
                            0 -> {
                                Head("Get FileLink on the PC")
                                Line(1, "On the PC, open this address in a browser.")
                                CodeBox(address, address, 19)
                                TextButton(onClick = {
                                    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Get FileLink for the PC: $site/get")
                                    runCatching { ctx.startActivity(Intent.createChooser(i, "Send the address")) }
                                }, Modifier.padding(start = 32.dp)) { Icon(Icons.Outlined.Share, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text("Send it to the PC", fontSize = 16.sp) }
                                Line(2, "Press Download. Open the ZIP, choose Extract all, and open FileLink-Setup.")
                                Line(3, "Open FileLink and sign in as ${user.username}.")
                            }
                            1 -> {
                                Head("Type this code on the PC")
                                Text("In FileLink on the PC, press Add a PC and type:", fontSize = 17.sp, lineHeight = 23.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(14.dp))
                                val c = code
                                if (c != null) {
                                    CodeBox(c, c, 25, start = 0)
                                    Spacer(Modifier.height(14.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        ClaudeSpinner(Modifier.size(22.dp)); Spacer(Modifier.width(12.dp))
                                        Text(if (lost) "No connection. Trying again…" else "Waiting for the PC", Modifier.weight(1f), fontSize = 16.sp)
                                        Text("%d:%02d".format(left / 60, left % 60), fontFamily = CodeLettering, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                } else if (problem != null) {
                                    Text(problem!!, fontSize = 16.sp, color = MaterialTheme.colorScheme.error)
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(onClick = { round++ }) { Text("Make a new code") }
                                } else LoadingRow()
                                Spacer(Modifier.height(22.dp))
                                Text("The room code ${session.code} works there too.", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            else -> {
                                Head("${joined ?: "The PC"} is connected")
                                Text("It is on your wall now, and connects by itself every time it starts.", fontSize = 17.sp, lineHeight = 23.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)) {
                    if (joined != null) BigButton("Done", close, Modifier.weight(1f))
                    else if (step == 0) BigButton("Next", { step = 1 }, Modifier.weight(1f))
                    else OutlinedButton(onClick = back, modifier = Modifier.weight(1f).height(56.dp)) { Text("Back", fontSize = 17.sp) }
                }
            }
        }
    }
}

@Composable
private fun Head(t: String) { Text(t, fontSize = 33.sp, lineHeight = 35.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp); Spacer(Modifier.height(14.dp)) }

@Composable
private fun Line(n: Int, t: String) = Row(Modifier.padding(vertical = 8.dp)) {
    Text("$n", Modifier.width(32.dp), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
    Text(t, fontSize = 17.sp, lineHeight = 23.sp)
}

/** Something to type on the PC. A tap copies it. */
@Composable
private fun CodeBox(shown: String, copy: String, size: Int, start: Int = 32) {
    val clip = LocalClipboardManager.current
    var copied by remember(copy) { mutableStateOf(false) }
    Row(
        Modifier.padding(start = start.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
            .clickable { clip.setText(AnnotatedString(copy)); copied = true }.padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Long addresses get smaller letters instead of a second line.
        BoxWithConstraints(Modifier.weight(1f)) {
            val fit = (maxWidth.value / (shown.length * 0.62f)).coerceAtMost(size.toFloat())
            Text(shown, Modifier.fillMaxWidth(), fontFamily = CodeLettering, fontWeight = FontWeight.Bold, fontSize = fit.sp, maxLines = 1, textAlign = if (start == 0) TextAlign.Center else TextAlign.Start)
        }
        Spacer(Modifier.width(10.dp))
        Icon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy, if (copied) "Copied" else "Copy", Modifier.size(22.dp))
    }
}
