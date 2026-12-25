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

@Composable
fun FileLinkTheme(mode: String = "system", content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    // Evening and day, the same values as the website (src/styles.css).
    val scheme = if (dark) {
        darkColorScheme(
            primary = Lamp, onPrimary = PineInk,
            primaryContainer = Color(0xFF20504A), onPrimaryContainer = Mist,
            secondary = Color(0xFFA9C6BE), onSecondary = Pine,
            secondaryContainer = Color(0xFF20504A), onSecondaryContainer = Mist,
            tertiary = Color(0xFF7FE3B4), onTertiary = Pine,
            tertiaryContainer = Color(0xFF20504A), onTertiaryContainer = Mist,
            background = Pine, onBackground = Mist, surface = Pine, onSurface = Mist,
            surfaceVariant = Color(0xFF20504A), onSurfaceVariant = Color(0xFFA9C6BE),
            surfaceContainerLowest = Color(0xFF0A201D), surfaceContainerLow = Color(0xFF14342F),
            surfaceContainer = Color(0xFF163A35), surfaceContainerHigh = Color(0xFF1A423C), surfaceContainerHighest = Color(0xFF20504A),
            outline = Color(0xFF5C8F85), outlineVariant = Color(0xFF2A5B53),
            error = Color(0xFFFFA391), onError = Color(0xFF2B0B05), errorContainer = Color(0xFF5A2418), onErrorContainer = Color(0xFFFFDAD2),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF0D5A4E), onPrimary = Color.White,
            primaryContainer = Color(0xFFD0E3DC), onPrimaryContainer = PineInk,
            secondary = Color(0xFF466059), onSecondary = Color.White,
            secondaryContainer = Color(0xFFD0E3DC), onSecondaryContainer = PineInk,
            tertiary = Color(0xFF0B7348), onTertiary = Color.White,
            tertiaryContainer = Color(0xFFD0E3DC), onTertiaryContainer = PineInk,
            background = Color(0xFFDFE8E4), onBackground = PineInk, surface = Color(0xFFDFE8E4), onSurface = PineInk,
            surfaceVariant = Color(0xFFDBE6E1), onSurfaceVariant = Color(0xFF466059),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8FBF9),
            surfaceContainer = Color(0xFFF8FBF9), surfaceContainerHigh = Color(0xFFF1F6F4), surfaceContainerHighest = Color(0xFFE8F0EC),
            outline = Color(0xFF7D978F), outlineVariant = Color(0xFFC2D2CB),
            error = Color(0xFFB02F14), onError = Color.White, errorContainer = Color(0xFFFFDDD5), onErrorContainer = Color(0xFF4A1206),
        )
    }
    val shapes = androidx.compose.material3.Shapes(
        extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
        small = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
        medium = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        large = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    )
    val t = Typography()
    fun androidx.compose.ui.text.TextStyle.ours() = copy(fontFamily = Lettering, letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified)
    val type = Typography(
        t.displayLarge.ours(), t.displayMedium.ours(), t.displaySmall.ours(), t.headlineLarge.ours(), t.headlineMedium.ours(), t.headlineSmall.ours(),
        t.titleLarge.ours(), t.titleMedium.ours(), t.titleSmall.ours(), t.bodyLarge.ours(), t.bodyMedium.ours(), t.bodySmall.ours(),
        t.labelLarge.ours(), t.labelMedium.ours(), t.labelSmall.ours(),
    )
    MaterialTheme(colorScheme = scheme, shapes = shapes, typography = type, content = content)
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
        // The demo ends with the app: next time it starts at the sign-in screen again.
        if (!Demo.active && store.cacheGet("demo") != null) { store.clearBg(); store.setUser(null); store.cachePut("introSeen", "1") }
        Notifier.ensureChannel(this)
        Notifier.schedule(this)
        // Someone new sees what the app does before Android asks for permissions.
        if (store.getUser() != null || store.cacheGet("introSeen") != null) askPermissions()
        setContent {
            var mode by remember { mutableStateOf(store.theme()) }
            var splash by rememberSaveable { mutableStateOf(true) }
            var intro by rememberSaveable { mutableStateOf(store.getUser() == null && store.cacheGet("introSeen") == null) }
            FileLinkTheme(mode) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    if (splash) SplashScreen { splash = false }
                    else if (intro) IntroScreen { store.cachePut("introSeen", "1"); intro = false; askPermissions() }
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
                    leave(session); store.clearBg(); store.setUser(null); session = null; user = null; Demo.stop()
                    loggingOut = false
                }
            }) { Text("Log out") }
        },
        dismissButton = { TextButton(onClick = { askLogout = false }) { Text("Cancel") } },
    )
    if (loggingOut) androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(24.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                ClaudeSpinner(Modifier.size(28.dp)); Spacer(Modifier.width(16.dp)); Text("Logging out…")
            }
        }
    }
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // While the app is open, look for join requests every minute.
    LaunchedEffect(u?.userId, s?.code) {
        WatchService.stop(appCtx) // no permanent notification any more
        Transfers.appCtx = appCtx
        if (u == null) return@LaunchedEffect
        if (s != null) store.saveBg(s)
        while (true) { runCatching { Notifier.check(appCtx, store) }; kotlinx.coroutines.delay(60_000) }
    }
    Column(Modifier.fillMaxSize()) {
    if (Demo.active && u != null) {
        Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Demo. The PCs are not real.", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = { MainActivity.live = null; store.clearBg(); store.setUser(null); session = null; user = null; Demo.stop() }) { Text("Leave demo") }
            }
        }
    }
    Box(if (Demo.active && u != null) Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars) else Modifier.weight(1f)) { when {
        u == null -> LoginScreen(onDone = { nu -> store.setUser(nu); if (Demo.active) store.cachePut("demo", "1"); user = nu })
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
    } }
    }
}

/** Cached JSON helpers so lists still show when the phone is offline. */
fun cacheJson(store: Store, key: String, j: JSONObject) = store.cachePut(key, j.toString())
fun cachedJson(store: Store, key: String): JSONObject? =
    store.cacheGet(key)?.let { runCatching { JSONObject(it) }.getOrNull() }
