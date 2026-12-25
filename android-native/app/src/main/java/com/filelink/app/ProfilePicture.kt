package com.filelink.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Counts up after a new profile picture, so the lists of devices ask for the pictures again. */
var facesAt by mutableIntStateOf(0)

fun pictureOf(data: String?): ImageBitmap? = data?.let {
    runCatching { val b = Base64.decode(it.substringAfter("base64,"), Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull()
}

/** A person's picture, or the first letter of the name when there is none. */
@Composable
fun UserFace(name: String, picture: ImageBitmap?, size: Dp = 44.dp, modifier: Modifier = Modifier) {
    if (picture != null) Image(picture, null, modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    else Box(modifier.size(size).clip(CircleShape).background(Lamp), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.4f).sp)
    }
}

@Composable
fun UserFace(user: User, size: Dp = 44.dp, modifier: Modifier = Modifier) {
    val picture = remember(user.picture) { pictureOf(user.picture) }
    UserFace(user.nickname ?: user.username, picture, size, modifier)
}

private val ICONS = listOf("rocket", "star", "heart", "book-open", "graduation-cap", "laptop", "gamepad-2", "music", "camera", "leaf", "cat", "coffee")
private const val SIDE = 160

/** The middle square of a photo, small enough to send around with every list. */
private fun small(src: Bitmap): String {
    val side = minOf(src.width, src.height)
    val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
    val x = (src.width - side) / 2; val y = (src.height - side) / 2
    Canvas(out).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(src, Rect(x, y, x + side, y + side), Rect(0, 0, SIDE, SIDE), Paint(Paint.FILTER_BITMAP_FLAG)) }
    val b = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 86, it) }.toByteArray()
    return "data:image/jpeg;base64," + Base64.encodeToString(b, Base64.NO_WRAP)
}

/** Reads a photo the right way up, and not bigger than needed. */
private fun read(ctx: Context, uri: Uri): Bitmap {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("The photo could not be opened")
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
    val o = BitmapFactory.Options().apply { inSampleSize = (minOf(size.outWidth, size.outHeight) / (SIDE * 2)).coerceAtLeast(1) }
    val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: error("This file is not a picture this phone can open")
    val turn = runCatching {
        when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
    }.getOrDefault(0f)
    return if (turn == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(turn) }, true)
}

/** Profile: a photo from this phone or one of the ready-made icons. Everybody in the rooms sees it next to the devices. */
@Composable
fun ProfilePicture(user: User, onUser: (User) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(make: suspend () -> String?) {
        if (busy) return
        scope.launch {
            busy = true; error = null
            try {
                val picture = withContext(Dispatchers.IO) { make() }
                val j = Api.call("setPicture", mapOf("picture" to picture), user = user)
                onUser(user.copy(picture = if (j.isNull("picture")) null else j.optString("picture").ifBlank { null }))
                facesAt++
            } catch (e: Exception) { error = e.message ?: "The picture could not be saved. Try again." }
            busy = false
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) save { small(read(ctx, uri)) } }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center) {
                    UserFace(user, 80.dp)
                    if (busy) Box(Modifier.size(80.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) { ClaudeSpinner(Modifier.size(30.dp), strokeWidth = 3.dp) }
                }
                Spacer(Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(user.nickname ?: user.username, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Upload photo") }
                        if (user.picture != null) TextButton(onClick = { save { null } }, enabled = !busy) { Text("Remove") }
                    }
                }
            }
            Text("Or choose an icon", color = MaterialTheme.colorScheme.onSurfaceVariant)
            ICONS.chunked(6).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { n ->
                        val b = remember(n) { runCatching { ctx.assets.open("avatars/$n.png").use { BitmapFactory.decodeStream(it) } }.getOrNull() }
                        Box(Modifier.weight(1f).aspectRatio(1f).clip(CircleShape).semantics { contentDescription = "Icon " + n.removeSuffix("-2").replace('-', ' ') }.clickable(enabled = !busy && b != null) { save { small(b!!) } }) {
                            if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize())
                        }
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
