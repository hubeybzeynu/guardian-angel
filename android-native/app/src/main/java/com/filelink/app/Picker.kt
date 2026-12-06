package com.filelink.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private class Media(val uri: Uri, val video: Boolean, val name: String, val taken: Long)

private fun hasMediaAccess(ctx: Context): Boolean {
    fun ok(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    return if (Build.VERSION.SDK_INT >= 33) ok(Manifest.permission.READ_MEDIA_IMAGES) || ok(Manifest.permission.READ_MEDIA_VIDEO)
    else ok(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

private fun queryMedia(ctx: Context, video: Boolean): List<Media> {
    val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val out = ArrayList<Media>()
    runCatching {
        ctx.contentResolver.query(base, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED), null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
            while (c.moveToNext() && out.size < 400) out.add(Media(ContentUris.withAppendedId(base, c.getLong(0)), video, c.getString(1) ?: "", c.getLong(2)))
        }
    }
    return out
}

@Composable
private fun Thumb(m: Media, selected: Boolean, onClick: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bmp by produceState<Bitmap?>(null, m.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(m.uri, Size(256, 256), null)
                else {
                    val id = ContentUris.parseId(m.uri)
                    if (m.video) MediaStore.Video.Thumbnails.getThumbnail(ctx.contentResolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                    else MediaStore.Images.Thumbnails.getThumbnail(ctx.contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
                }
            }.getOrNull()
        }
    }
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Icon(if (m.video) Icons.Filled.Videocam else Icons.Filled.Image, null, Modifier.align(Alignment.Center))
        if (m.video) Icon(Icons.Filled.PlayCircle, null, Modifier.align(Alignment.BottomStart).padding(4.dp).size(20.dp), tint = androidx.compose.ui.graphics.Color.White)
        if (selected) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(4.dp), tint = androidx.compose.ui.graphics.Color.White)
        }
    }
}

/** FileLink's own picker: photos, videos, or "Browse phone" for any file. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileLinkPicker(onDismiss: () -> Unit, onPicked: (List<Uri>) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tab by remember { mutableStateOf(0) } // 0 photos, 1 videos, 2 files
    var allowed by remember { mutableStateOf(hasMediaAccess(ctx)) }
    val asked = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { allowed = hasMediaAccess(ctx) || it.values.any { v -> v } }
    val browse = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> if (uris.isNotEmpty()) onPicked(uris) }
    val picked = remember { mutableStateListOf<Uri>() }
    var items by remember { mutableStateOf<List<Media>>(emptyList()) }
    LaunchedEffect(tab, allowed) {
        if (tab < 2 && allowed) items = withContext(Dispatchers.IO) { queryMedia(ctx, tab == 1) }
    }
    LaunchedEffect(Unit) { if (!allowed) asked.launch(mediaPermissions()) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(min = 360.dp, max = 640.dp).padding(horizontal = 16.dp)) {
            Text("Choose with FileLink", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(tab == 0, { tab = 0 }, label = { Text("Photos") }, leadingIcon = { Icon(Icons.Filled.Image, null, Modifier.size(18.dp)) })
                FilterChip(tab == 1, { tab = 1 }, label = { Text("Videos") }, leadingIcon = { Icon(Icons.Filled.Videocam, null, Modifier.size(18.dp)) })
                FilterChip(tab == 2, { tab = 2 }, label = { Text("Files") }, leadingIcon = { Icon(Icons.Filled.Folder, null, Modifier.size(18.dp)) })
            }
            Spacer(Modifier.height(8.dp))
            if (tab == 2) {
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Documents, music, archives, downloads and anything else on this phone.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { browse.launch("*/*") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) {
                        Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Browse phone files")
                    }
                    OutlinedButton(onClick = { browse.launch("application/*") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) { Text("Documents and archives") }
                    OutlinedButton(onClick = { browse.launch("audio/*") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) { Text("Audio") }
                }
            } else if (!allowed) {
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Allow FileLink to see your photos and videos to pick them here, or browse the phone instead.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { asked.launch(mediaPermissions()) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) { Text("Allow access") }
                    OutlinedButton(onClick = { browse.launch(if (tab == 1) "video/*" else "image/*") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) { Text("Browse phone") }
                }
            } else {
                if (items.isEmpty()) Text("Nothing found.", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(items, key = { it.uri.toString() }) { m -> Thumb(m, m.uri in picked) { if (m.uri in picked) picked.remove(m.uri) else picked.add(m.uri) } }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { browse.launch("*/*") }) { Text("Browse phone") }
                Spacer(Modifier.weight(1f))
                Button(enabled = picked.isNotEmpty(), onClick = { onPicked(picked.toList()) }) { Text("Select${if (picked.isNotEmpty()) " (${picked.size})" else ""}") }
            }
        }
    }
}

/** Sends one phone file to a PC over the room (in order, hashed) and returns its absolute path on the PC. */
suspend fun Api.pushFileToPc(ctx: Context, s: RoomSession, device: DeviceRow, uri: Uri, onProgress: (Long, Long) -> Unit): String = withContext(Dispatchers.IO) {
    var name = "file"; var size = 0L
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val a = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (a >= 0) name = c.getString(a) ?: name
            val b = c.getColumnIndex(android.provider.OpenableColumns.SIZE); if (b >= 0 && !c.isNull(b)) size = c.getLong(b)
        }
    }
    name = name.replace('/', '_').replace('\\', '_')
    val root = rpc(s, device.id, "info").optString("root")
    val rel = "FileLink Received/$name"
    val md = java.security.MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(256 * 1024)
    var off = 0L
    ctx.contentResolver.openInputStream(uri)!!.use { ins ->
        while (true) {
            val n = ins.read(buf); if (n <= 0) break
            md.update(buf, 0, n)
            val b64 = android.util.Base64.encodeToString(buf, 0, n, android.util.Base64.NO_WRAP)
            val r = rpc(s, device.id, "write", mapOf("path" to rel, "chunk" to b64, "offset" to off, "first" to (off == 0L)))
            val e = r.optString("error"); if (e.isNotBlank()) throw ApiException(e, 500)
            off += n; onProgress(off, size)
        }
    }
    if (off == 0L) rpc(s, device.id, "write", mapOf("path" to rel, "chunk" to "", "offset" to 0, "first" to true))
    val hex = md.digest().joinToString("") { "%02x".format(it) }
    val fin = rpc(s, device.id, "write", mapOf("path" to rel, "chunk" to "", "offset" to off, "final" to true, "size" to off, "sha256" to hex))
    val e = fin.optString("error"); if (e.isNotBlank()) throw ApiException(e, 500)
    val sep = if (root.contains('\\')) "\\" else "/"
    root.trimEnd('/', '\\') + sep + rel.replace("/", sep)
}
