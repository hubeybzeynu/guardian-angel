package com.filelink.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser

/**
 * The pointer over a PC's screen: a blue arrow, a ring with a dot at its tip for a click, and arrows for the wheel. The website
 * (LivePointer.tsx) and the Windows app (Views/LivePointer.cs) draw the same shapes. The tip is at 0,0.
 */
private fun shape(d: String): Path = PathParser().parsePathString(d).toPath()

private val ARROW by lazy { shape("M3 3L41 17.6L25.6 23.4Q24 24 23.4 25.6L17.6 41Z") }
private val UP by lazy { shape("M-9 -8L0 -16L9 -8M-9 -18L0 -26L9 -18") }
private val DOWN by lazy { shape("M-9 8L0 16L9 8M-9 18L0 26L9 18") }

/** What the pointer shows for a moment after something was sent to the PC. */
class PointerMark {
    enum class Kind { Click, RightClick, Up, Down }

    var kind by mutableStateOf(Kind.Click)
        private set
    private val run = Animatable(1f)
    val at: Float get() = run.value

    suspend fun show(k: Kind) {
        kind = k
        run.snapTo(0f)
        run.animateTo(1f, tween(if (k == Kind.Up || k == Kind.Down) 520 else 600, easing = LinearEasing))
    }
}

/** [unit] is the size of one step of the drawing, in pixels; the arrow is about 45 steps high. */
fun DrawScope.livePointer(tip: Offset, unit: Float, mark: PointerMark) {
    val blue = Color(0xFF2383FF)
    fun line(p: Path, c: Color, w: Float, a: Float = 1f) = drawPath(p, c, alpha = a, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val t = mark.at
    val wheel = mark.kind == PointerMark.Kind.Up || mark.kind == PointerMark.Kind.Down
    val fade = if (t >= 1f) 0f else minOf(1f, t * 5f, (1f - t) * 3f)
    withTransform({ translate(tip.x, tip.y); scale(unit, unit, Offset.Zero) }) {
        if (t < 1f && !wheel) {
            val out = 1f - (1f - t) * (1f - t) * (1f - t)
            val c = if (mark.kind == PointerMark.Kind.RightClick) Color(0xFFFFB547) else Color(0xFF7FB6FF)
            val mid = Offset(-0.5f, -0.5f)
            withTransform({ scale(0.2f + 1.05f * out, 0.2f + 1.05f * out, Offset.Zero) }) {
                drawCircle(Color.White, 17.5f, mid, fade, Stroke(6.4f)); drawCircle(Color.White, 8f, mid, fade)
                drawCircle(c, 17.5f, mid, fade, Stroke(4f)); drawCircle(c, 6.6f, mid, fade)
            }
        }
        if (t < 1f && wheel) {
            val up = mark.kind == PointerMark.Kind.Up
            val p = if (up) UP else DOWN
            withTransform({ translate(-15f, (if (up) 0f else 14f) + (if (up) 1 else -1) * 10f * (1f - 2f * t)) }) {
                line(p, Color.White, 6.4f, fade); line(p, blue, 4f, fade)
            }
        }
        // A press makes the arrow a little smaller for a moment.
        val s = if (t < 0.4f && !wheel) 1f - 0.28f * (1f - kotlin.math.abs(t / 0.2f - 1f)) else 1f
        withTransform({ scale(s, s, Offset.Zero) }) {
            line(ARROW, Color.White, 8.4f); line(ARROW, blue, 3.8f); drawPath(ARROW, blue, style = Fill)
        }
    }
}
