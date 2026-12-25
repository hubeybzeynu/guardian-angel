package com.filelink.app

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** FileLink blue: a PC that is on. */
val Lamp = Color(0xFF2383FF)
/** The case of a drawn PC, on black and on white. */
val FrameOnDark = Color(0xFF55555B)
val FrameOnLight = Color(0xFF18181A)
/** The ground behind the drawings. */
@Composable
fun stageGround() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color.Black else Color(0xFFE1ECFD)

/** Atkinson Hyperlegible: drawn so that 0 and O, or 1, l and I, never get mixed up in a room code. */
val Lettering = FontFamily(Font(R.font.next_400, FontWeight.Normal), Font(R.font.next_600, FontWeight.Medium), Font(R.font.next_600, FontWeight.SemiBold), Font(R.font.next_800, FontWeight.Bold), Font(R.font.next_800, FontWeight.ExtraBold))
val CodeLettering = FontFamily(Font(R.font.mono_400, FontWeight.Normal), Font(R.font.mono_700, FontWeight.Bold))

/** What is written big on a PC's screen: its number when it has one, otherwise its first letters. */
fun screenLabel(name: String): String {
    Regex("(\\d{1,3})(?!.*\\d)").find(name)?.let { return it.value }
    val words = name.split(Regex("[\\s._-]+")).filter { it.isNotEmpty() }
    return (if (words.size > 1) words.joinToString("") { it.take(1) } else name).take(2).uppercase()
}

/** Shows content the way a screen switches on: a line widens, then opens. [p] goes from 0 to 1. */
fun Modifier.switchOn(p: () -> Float): Modifier = drawWithContent {
    val v = p()
    if (v >= 1f) { drawContent(); return@drawWithContent }
    val wide = (v / 0.4f).coerceIn(0f, 1f)
    val open = ((v - 0.4f) / 0.6f).coerceIn(0f, 1f)
    val hw = size.width / 2f * wide
    val hh = maxOf(1.5.dp.toPx(), size.height / 2f * open)
    clipRect(size.width / 2f - hw, size.height / 2f - hh, size.width / 2f + hw, size.height / 2f + hh) { this@drawWithContent.drawContent() }
}

private val snap = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)

/** One PC, drawn as the monitor it is. The screen is lit while the PC is on. */
@Composable
fun Monitor(d: DeviceRow, picture: ImageBitmap?, picked: Boolean, small: Boolean, order: Int, onPick: () -> Unit, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val frame = if (dark) FrameOnDark else FrameOnLight
    val off = if (dark) Color(0xFF111113) else Color(0xFF2B2D33)
    val lit = remember { Animatable(if (small && d.online) 1f else 0f) }
    LaunchedEffect(d.online) {
        if (d.online && lit.value < 1f) { if (!small) delay(minOf(order, 12) * 60L); lit.animateTo(1f, tween(480, easing = snap)) }
        else if (!d.online && lit.value > 0f) lit.animateTo(0f, tween(300))
    }
    val src = remember { MutableInteractionSource() }
    val shot = screens[d.name]
    Column(modifier.semantics { contentDescription = "${d.name}, ${if (d.online) "on" else "off"}" }.clickable(src, null, onClick = onPick)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth
            val label = screenLabel(d.name)
            val size = (w.value * if (label.length > 2) 0.27f else 0.4f).sp
            @Composable
            fun Words(c: Color) = Text(label, Modifier.offset(x = if (picture != null) -w * 0.11f else 0.dp), color = c, fontSize = size, lineHeight = size, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.04f * size.value).sp)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 10.5f).clip(RoundedCornerShape(w * 0.05f)).background(frame).padding(w * 0.036f)) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(w * 0.024f)).background(off), contentAlignment = Alignment.Center) {
                        Words(Color(0xFF8B8B92))
                        if (lit.value > 0f) Box(Modifier.fillMaxSize().switchOn { lit.value }.background(Lamp), contentAlignment = Alignment.Center) { if (shot == null) Words(Color.White) }
                        if (shot != null) {
                            Image(shot, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, colorFilter = if (d.online) null else androidx.compose.ui.graphics.ColorFilter.tint(Color(0xFF6A6A70), androidx.compose.ui.graphics.BlendMode.Multiply))
                            Text(label, Modifier.align(Alignment.TopStart).padding(w * 0.02f).background(Color(0xB8000000), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp), color = Color.White, fontSize = if (small) 10.sp else 14.sp, lineHeight = if (small) 13.sp else 18.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        if (picture != null) Image(picture, null, Modifier.align(Alignment.BottomEnd).padding(w * 0.04f).size(w * 0.22f).clip(CircleShape).border(1.dp, Color.White, CircleShape), contentScale = ContentScale.Crop)
                    }
                }
                Box(Modifier.width(w * 0.2f).height(w * 0.08f).background(frame))
                Box(Modifier.width(w * 0.44f).height(w * 0.026f).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(frame))
            }
        }
        Spacer(Modifier.height(if (small) 4.dp else 7.dp))
        Text(d.name, Modifier.fillMaxWidth(), fontSize = if (small) 12.sp else 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = if (small) TextAlign.Center else TextAlign.Start)
        if (!small) Text(if (d.online) "On now" else offFor(d.seen), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(3.dp).background(if (picked) MaterialTheme.colorScheme.onBackground else Color.Transparent, RoundedCornerShape(2.dp)))
    }
}

/** How long ago a PC was last on. */
fun offFor(iso: String, now: Long = System.currentTimeMillis()): String {
    val at = runCatching {
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(iso.take(19))!!.time
    }.getOrNull() ?: return "Off"
    val min = (now - at) / 60_000
    return when {
        min < 2 -> "Just switched off"
        min < 60 -> "Off for $min min"
        min < 48 * 60 -> "Off for ${min / 60} h"
        else -> "Off for ${min / 1440} days"
    }
}

/** The latest picture of each PC's screen, by PC name (each PC sends one every 20 minutes). */
private val screens = androidx.compose.runtime.mutableStateMapOf<String, ImageBitmap>()

/** The Windows account pictures of the room's PCs. */
@Composable
fun rememberPcPictures(session: RoomSession): Map<String, ImageBitmap> {
    LaunchedEffect(session.code) {
        screens.clear()
        while (true) {
            val now = withContext(Dispatchers.Default) {
                runCatching {
                    val o = Api.call("devicePreviews", session = session).optJSONObject("previews") ?: return@runCatching null
                    o.keys().asSequence().mapNotNull { k ->
                        runCatching { val b = Base64.decode(o.getJSONObject(k).getString("url").substringAfter("base64,"), Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull()?.let { k to it }
                    }.toMap()
                }.getOrNull()
            }
            if (now != null) { screens.keys.retainAll(now.keys); screens.putAll(now) }
            delay(60_000)
        }
    }
    val got by produceState<Map<String, ImageBitmap>>(emptyMap(), session.code) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val o = Api.call("deviceIcons", session = session).optJSONObject("icons") ?: return@runCatching emptyMap()
                o.keys().asSequence().mapNotNull { k ->
                    runCatching { val b = Base64.decode(o.getString(k).substringAfter("base64,"), Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull()?.let { k to it }
                }.toMap()
            }.getOrDefault(emptyMap())
        }
    }
    return got
}

private fun inOrder(list: List<DeviceRow>) = list.sortedWith(compareByDescending<DeviceRow> { it.online }.thenBy { it.name.lowercase() })

private fun Modifier.dashed(c: Color, r: Dp) = drawBehind {
    drawRoundRect(c, Offset.Zero, size, CornerRadius(r.toPx()), Stroke(2.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))))
}

/** The first screen of a room: every PC on one wall. */
@Composable
fun WallTab(session: RoomSession, pcs: List<DeviceRow>, loading: Boolean, offline: Boolean, chosen: String?, pictures: Map<String, ImageBitmap>, onOpen: (DeviceRow) -> Unit, onFiles: () -> Unit, onAsk: () -> Unit, onRefresh: () -> Unit) {
    var help by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val clip = LocalClipboardManager.current
    val ink = MaterialTheme.colorScheme.onBackground
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    // The wall stays true while it is looked at.
    LaunchedEffect(Unit) { while (true) { delay(20_000); onRefresh() } }
    val on = pcs.count { it.online }
    val line = when {
        pcs.isEmpty() && loading -> "Looking for your PCs"
        pcs.isEmpty() -> "No PC here yet"
        on == 0 -> if (pcs.size == 1) "Your PC is off" else "All ${pcs.size} PCs are off"
        else -> "$on of ${pcs.size} ${if (pcs.size == 1) "PC is" else "PCs are"} on"
    }
    val sorted = inOrder(pcs)
    LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 12.dp, 20.dp, 28.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                if (offline) OfflineBanner(true)
                Text(line, fontSize = 38.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.2).sp)
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).border(2.dp, ink.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
                        .clickable { clip.setText(AnnotatedString(session.code)); copied = true }.padding(horizontal = 14.dp).height(48.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(if (copied) "Copied" else "Room code", fontSize = 14.sp, color = quiet)
                    Text(session.code, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = CodeLettering)
                    Icon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy, "Copy the room code", Modifier.size(20.dp))
                }
            }
        }
        itemsIndexed(sorted, key = { _, d -> d.id }) { i, d -> Monitor(d, pictures[d.name] ?: pictures[d.id], d.id == chosen, false, i, { onOpen(d) }) }
        item {
            Column(Modifier.clickable { help = true }) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 10.5f).dashed(ink.copy(alpha = 0.4f), 8.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Add, null, Modifier.size(34.dp)) }
                Spacer(Modifier.height(24.dp))
                Text("Add a PC", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("With the room code", fontSize = 14.sp, color = quiet)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Box(Modifier.fillMaxWidth().height(3.dp).background(if (MaterialTheme.colorScheme.background.luminance() < 0.5f) FrameOnDark else FrameOnLight))
                Spacer(Modifier.height(10.dp))
                @Composable
                fun Way(icon: androidx.compose.ui.graphics.vector.ImageVector, t: String, s: String, go: () -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = go).padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(icon, null, Modifier.size(26.dp))
                    Column { Text(t, fontSize = 18.sp, fontWeight = FontWeight.Bold); Text(s, fontSize = 15.sp, color = quiet) }
                }
                Way(Icons.Outlined.Upload, "Send files", "A PC that is off gets them when it switches on.", onFiles)
                Way(Icons.Outlined.AutoAwesome, "Ask for something", "Find a file, check a PC, or run a job on several at once.", onAsk)
            }
        }
    }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text("Add a PC") },
        text = { Text("On the PC, open ${Api.sites.first().removePrefix("https://")} and choose \"Get the Windows app\", or run the FileLink command line. Then type the room code ${session.code}. The PC appears on this wall and switches on.") },
        confirmButton = { TextButton(onClick = { help = false; onRefresh() }) { Text("Done") } },
    )
}

/** The PCs again, small, above whatever tool is open. */
@Composable
fun PcRail(pcs: List<DeviceRow>, chosen: String?, room: Boolean?, pictures: Map<String, ImageBitmap>, onRoom: () -> Unit, onChoose: (DeviceRow) -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground
    Column {
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (room != null) item {
                Column(Modifier.width(74.dp).clickable(remember { MutableInteractionSource() }, null, onClick = onRoom).semantics { contentDescription = "Room storage" }) {
                    Box(Modifier.fillMaxWidth().height(56.5.dp).border(2.dp, ink.copy(alpha = 0.35f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Cloud, null, Modifier.size(28.dp)) }
                    Spacer(Modifier.height(4.dp))
                    Text("Room", Modifier.fillMaxWidth(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(3.dp).background(if (room) ink else Color.Transparent, RoundedCornerShape(2.dp)))
                }
            }
            items(inOrder(pcs), key = { it.id }) { d -> Monitor(d, pictures[d.name] ?: pictures[d.id], d.id == chosen && room != true, true, 0, { onChoose(d) }, Modifier.width(74.dp)) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** A device as a small lit or dark screen, for lists. */
@Composable
fun DeviceFace(name: String, on: Boolean, size: Dp = 44.dp) =
    Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(if (on) Lamp else Color(0xFF2B2D33)), contentAlignment = Alignment.Center) {
        Text(screenLabel(name), color = if (on) Color.White else Color(0xFFADADB1), fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.38f).sp)
    }

/* The app's own buttons: squared, with one shape everywhere. They stand in for Material's pills in this package. */
private val buttonShape = RoundedCornerShape(8.dp)

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = buttonShape, colors: ButtonColors = ButtonDefaults.buttonColors(), contentPadding: PaddingValues = ButtonDefaults.ContentPadding, interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(onClick, modifier, enabled, buttonShape, colors, null, null, contentPadding, interactionSource, content)

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = buttonShape, colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground), contentPadding: PaddingValues = ButtonDefaults.ContentPadding, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.OutlinedButton(onClick, modifier, enabled, buttonShape, colors, null, BorderStroke(2.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (enabled) 1f else 0.4f)), contentPadding, null, content)

@Composable
fun FilledTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = buttonShape, colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface), contentPadding: PaddingValues = ButtonDefaults.ContentPadding, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.FilledTonalButton(onClick, modifier, enabled, buttonShape, colors, null, null, contentPadding, null, content)
