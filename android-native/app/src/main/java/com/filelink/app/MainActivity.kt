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
    // The website's colours (src/styles.css): black or near-white ground, graphite or white cards, FileLink blue.
    val scheme = if (dark) {
        darkColorScheme(
            primary = Color(0xFF2383FF), onPrimary = Color.White,
            primaryContainer = Color(0xFF12305C), onPrimaryContainer = Color(0xFFD6E6FF),
            secondary = Color(0xFF7DB4FF), onSecondary = Color(0xFF06182F),
            secondaryContainer = Color(0xFF12305C), onSecondaryContainer = Color(0xFFD6E6FF),
            tertiary = Color(0xFF4AD86B), onTertiary = Color(0xFF04210C),
            background = Color(0xFF000000), onBackground = Color(0xFFF1F2F4),
            surface = Color(0xFF000000), onSurface = Color(0xFFF1F2F4),
            surfaceVariant = Color(0xFF29292B), onSurfaceVariant = Color(0xFFADADB1),
            surfaceContainerLowest = Color(0xFF0B0B0C), surfaceContainerLow = Color(0xFF121214),
            surfaceContainer = Color(0xFF18181A), surfaceContainerHigh = Color(0xFF202022), surfaceContainerHighest = Color(0xFF29292B),
            outline = Color(0xFF6B6B70), outlineVariant = Color(0xFF38383A),
            error = Color(0xFFFF6B6B),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF1B74E8), onPrimary = Color.White,
            primaryContainer = Color(0xFFDCEAFF), onPrimaryContainer = Color(0xFF0A3470),
            secondary = Color(0xFF1B74E8), onSecondary = Color.White,
            secondaryContainer = Color(0xFFDCEAFF), onSecondaryContainer = Color(0xFF0A3470),
            tertiary = Color(0xFF1E9E45), onTertiary = Color.White,
            background = Color(0xFFF9FAFB), onBackground = Color(0xFF0D1117),
            surface = Color(0xFFF9FAFB), onSurface = Color(0xFF0D1117),
            surfaceVariant = Color(0xFFF0F1F4), onSurfaceVariant = Color(0xFF4F545C),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
            surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF5F6F8), surfaceContainerHighest = Color(0xFFF0F1F4),
            outline = Color(0xFF9AA0A8), outlineVariant = Color(0xFFDEDFE2),
            error = Color(0xFFC62828),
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
