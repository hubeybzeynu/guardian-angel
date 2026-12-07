package com.filelink.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

private val Blue = Color(0xFF6AA7FF)

@Composable
fun FileLinkTheme(mode: String = "system", content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    // Warm, quiet palette: cream canvas, white cards, near-black primary, one blue accent for selection.
    val scheme = if (dark) {
        darkColorScheme(
            primary = Color(0xFFF5F4EE), onPrimary = Color(0xFF1A1918),
            primaryContainer = Color(0xFF3A3936), onPrimaryContainer = Color(0xFFF5F4EE),
            secondary = Color(0xFF9DBBF2), onSecondary = Color(0xFF0B1B36),
            secondaryContainer = Color(0xFF3A3936), onSecondaryContainer = Color(0xFFF5F4EE),
            background = Color(0xFF262624), onBackground = Color(0xFFF5F4EE),
            surface = Color(0xFF262624), onSurface = Color(0xFFF5F4EE),
            surfaceVariant = Color(0xFF30302E), onSurfaceVariant = Color(0xFFA9A79F),
            surfaceContainerLowest = Color(0xFF1F1E1D), surfaceContainerLow = Color(0xFF2B2A28),
            surfaceContainer = Color(0xFF30302E), surfaceContainerHigh = Color(0xFF383836), surfaceContainerHighest = Color(0xFF42413E),
            outline = Color(0xFF6B6963), outlineVariant = Color(0xFF42413E),
            error = Color(0xFFFF8A80),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF141413), onPrimary = Color.White,
            primaryContainer = Color(0xFFE9E6DE), onPrimaryContainer = Color(0xFF141413),
            secondary = Color(0xFF2F6BC6), onSecondary = Color.White,
            secondaryContainer = Color(0xFFE6E3DA), onSecondaryContainer = Color(0xFF141413),
            background = Color(0xFFF0EEE8), onBackground = Color(0xFF141413),
            surface = Color(0xFFF0EEE8), onSurface = Color(0xFF141413),
            surfaceVariant = Color(0xFFE9E6DE), onSurfaceVariant = Color(0xFF6B6963),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAF9F6),
            surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFFAF9F6), surfaceContainerHighest = Color(0xFFE9E6DE),
            outline = Color(0xFFB9B6AD), outlineVariant = Color(0xFFDDDAD1),
            error = Color(0xFFB3261E),
        )
    }
    val shapes = androidx.compose.material3.Shapes(
        extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
        small = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        medium = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        large = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
    )
    MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
}

class MainActivity : ComponentActivity() {
    /** Asks once for everything the app can use: notifications, microphone, camera and the phone's files and media. */
    private fun askPermissions() {
        val want = mutableListOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            want += listOf(android.Manifest.permission.POST_NOTIFICATIONS, android.Manifest.permission.READ_MEDIA_IMAGES,
                android.Manifest.permission.READ_MEDIA_VIDEO, android.Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            want += android.Manifest.permission.READ_EXTERNAL_STORAGE
            if (android.os.Build.VERSION.SDK_INT <= 28) want += android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        }
        val missing = want.filter { androidx.core.content.ContextCompat.checkSelfPermission(this, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 7)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = Store(applicationContext)
        Api.store = store
        Notifier.ensureChannel(this)
        Notifier.schedule(this)
        askPermissions()
        setContent {
            var mode by remember { mutableStateOf(store.theme()) }
            var splash by rememberSaveable { mutableStateOf(true) }
            FileLinkTheme(mode) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    if (splash) SplashScreen { splash = false }
                    else FileLinkApp(store, onTheme = { mode = store.theme() })
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Closing the app takes this phone offline at once instead of after the idle timeout.
        val s = live
        if (isFinishing && s != null) {
            live = null
            Api.store?.forgetSession(s.code)
            Thread { runBlocking { Api.leave(s) } }.start()
        }
    }

    companion object {
        @Volatile var live: RoomSession? = null
    }
}

@Composable
fun FileLinkApp(store: Store, onTheme: () -> Unit) {
    val scope = rememberCoroutineScope()
    fun leave(s: RoomSession?) {
        if (s == null) return
        MainActivity.live = null
        store.forgetSession(s.code)
        scope.launch { Api.leave(s) }
    }
    var user by remember { mutableStateOf(store.getUser()) }
    var session by remember { mutableStateOf<RoomSession?>(null) }

    var askLogout by remember { mutableStateOf(false) }
    var loggingOut by remember { mutableStateOf(false) }
    val u = user
    val s = session
    UpdatePrompt()
    if (askLogout) AlertDialog(
        onDismissRequest = { askLogout = false },
        title = { Text("Log out?") },
        text = { Text("Do you want to log out of FileLink on this phone?") },
        confirmButton = {
            TextButton(onClick = {
                askLogout = false; loggingOut = true
                scope.launch {
                    kotlinx.coroutines.delay(700)
                    leave(session); store.clearBg(); store.setUser(null); session = null; user = null
                    loggingOut = false
                }
            }) { Text("Log out") }
        },
        dismissButton = { TextButton(onClick = { askLogout = false }) { Text("Cancel") } },
    )
    if (loggingOut) androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(24.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ClaudeSpinner(Modifier.size(28.dp)); Spacer(Modifier.width(16.dp)); Text("Logging out…")
            }
        }
    }
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // While the app is open, look for join requests every 20 seconds.
    LaunchedEffect(u?.userId, s?.code) {
        WatchService.stop(appCtx) // no permanent notification any more
        Transfers.appCtx = appCtx
        if (u == null) return@LaunchedEffect
        if (s != null) store.saveBg(s)
        while (true) { runCatching { Notifier.check(appCtx, store) }; kotlinx.coroutines.delay(20_000) }
    }
    when {
        u == null -> LoginScreen(onDone = { nu -> store.setUser(nu); user = nu })
        s == null -> RoomsScreen(
            user = u, store = store,
            onEnter = { session = it; MainActivity.live = it; store.saveBg(it) },
            onLogout = { askLogout = true },
            onTheme = onTheme,
            onUser = { nu -> store.setUser(nu); user = nu },
        )
        else -> {
            RoomScreen(session = s, user = u, store = store, onTheme = onTheme, onUser = { nu -> store.setUser(nu); user = nu }, onExit = { leave(s); session = null }, onLogout = { askLogout = true })
        }
    }
}

/** Cached JSON helpers so lists still show when the phone is offline. */
fun cacheJson(store: Store, key: String, j: JSONObject) = store.cachePut(key, j.toString())
fun cachedJson(store: Store, key: String): JSONObject? =
    store.cacheGet(key)?.let { runCatching { JSONObject(it) }.getOrNull() }
