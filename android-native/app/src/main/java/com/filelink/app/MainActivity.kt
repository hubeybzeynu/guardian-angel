package com.filelink.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

private val Blue = Color(0xFF6AA7FF)

@Composable
fun FileLinkTheme(mode: String = "system", content: @Composable () -> Unit) {
    val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val scheme = if (dark) {
        darkColorScheme(
            primary = Blue, onPrimary = Color(0xFF06142B),
            primaryContainer = Color(0xFF1B3A66), onPrimaryContainer = Color(0xFFD6E6FF),
            background = Color(0xFF0A0A0A), surface = Color(0xFF111111), onSurface = Color(0xFFF2F2F2),
            surfaceVariant = Color(0xFF1C1C1E), onSurfaceVariant = Color(0xFFA3A3A3),
            surfaceContainer = Color(0xFF161616), surfaceContainerHigh = Color(0xFF1F1F21),
            outlineVariant = Color(0xFF2A2A2C),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF1F6FEB), onPrimary = Color.White,
            primaryContainer = Color(0xFFD8E6FF), onPrimaryContainer = Color(0xFF001B3E),
            background = Color(0xFFF7F8FA), surface = Color(0xFFFFFFFF),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = Store(applicationContext)
        Api.store = store
        Notifier.ensureChannel(this)
        Notifier.schedule(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !Notifier.canPost(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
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

    val u = user
    val s = session
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // While the app is open, look for join requests every 20 seconds.
    LaunchedEffect(u?.userId, s?.code) {
        if (u == null) { WatchService.stop(appCtx); return@LaunchedEffect }
        WatchService.start(appCtx)
        while (true) {
            if (s != null) store.saveBg(s)
            Notifier.check(appCtx, store)
            kotlinx.coroutines.delay(20_000)
        }
    }
    when {
        u == null -> LoginScreen(onDone = { nu -> store.setUser(nu); user = nu })
        s == null -> RoomsScreen(
            user = u, store = store,
            onEnter = { session = it; MainActivity.live = it; store.saveBg(it) },
            onLogout = {
                store.clearBg()
                store.setUser(null)
                user = null
            },
            onTheme = onTheme,
            onUser = { nu -> store.setUser(nu); user = nu },
        )
        else -> {
            RoomScreen(session = s, user = u, store = store, onTheme = onTheme, onUser = { nu -> store.setUser(nu); user = nu }, onExit = { leave(s); session = null }, onLogout = {
                leave(s)
                store.clearBg()
                store.setUser(null)
                session = null
                user = null
            })
        }
    }
}

/** Cached JSON helpers so lists still show when the phone is offline. */
fun cacheJson(store: Store, key: String, j: JSONObject) = store.cachePut(key, j.toString())
fun cachedJson(store: Store, key: String): JSONObject? =
    store.cacheGet(key)?.let { runCatching { JSONObject(it) }.getOrNull() }
