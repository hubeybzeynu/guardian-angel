package com.filelink.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Pages over the whole app, drawn in the app's own window. A Dialog has a window of its own, and on many phones that window keeps its
 * old size when the phone is turned: half the page was black, the rest hung over the edge, and menus opened outside the screen.
 */
object OnTop {
    internal class Layer(val content: @Composable () -> Unit)
    internal val layers = mutableStateListOf<Layer>()

    /** Once, around the app. */
    @Composable
    fun Host(app: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize()) {
            // Everything ends above the phone's keyboard, so the box that is typed in is never behind it.
            Box(Modifier.fillMaxSize().imePadding()) { app() }
            layers.forEach { l -> key(l) { Box(Modifier.fillMaxSize().pointerInput(Unit) { }) { l.content() } } }
            FailNotice()
        }
    }
}

/** A page over everything until the caller leaves it out again. Back calls [onClose]. */
@Composable
fun FullScreen(onClose: () -> Unit, content: @Composable () -> Unit) {
    val now by rememberUpdatedState(content)
    val close by rememberUpdatedState(onClose)
    val focus = LocalFocusManager.current
    DisposableEffect(Unit) {
        focus.clearFocus()
        val l = OnTop.Layer { BackHandler { close() }; now() }
        OnTop.layers.add(l)
        onDispose { OnTop.layers.remove(l) }
    }
}

internal tailrec fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/** While this is shown: no status and navigation bar, and the page may use the space beside the camera. */
@Composable
fun HideBars() {
    val view = LocalView.current
    val w = LocalContext.current.activity()?.window ?: return
    DisposableEffect(w) {
        val c = WindowCompat.getInsetsController(w, view)
        val cut = if (android.os.Build.VERSION.SDK_INT >= 28) w.attributes.layoutInDisplayCutoutMode else 0
        val soft = w.attributes.softInputMode
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
        if (android.os.Build.VERSION.SDK_INT >= 28) w.attributes = w.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        @Suppress("DEPRECATION") w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose {
            c.show(WindowInsetsCompat.Type.systemBars())
            if (android.os.Build.VERSION.SDK_INT >= 28) w.attributes = w.attributes.also { it.layoutInDisplayCutoutMode = cut }
            w.setSoftInputMode(soft)
        }
    }
}
