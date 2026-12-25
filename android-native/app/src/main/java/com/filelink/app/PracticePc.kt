package com.filelink.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * A small pretend screen for trying the mouse and the keyboard before a PC is chosen. It takes the same commands as a real PC and
 * nothing it does leaves the phone. The website (practicePc.ts) and the Windows app (Views/PracticePc.cs) have the same one.
 */
class PracticePc {
    private class Win(val pid: Int, val title: String, var x: Float, var y: Float, val w: Float, val h: Float, var open: Boolean = true)
    private val wins = mutableListOf( // the last one is in front
        Win(3, "Paint", 170f, 400f, 700f, 240f), Win(2, "Long page", 700f, 40f, 460f, 400f), Win(1, "Notes", 170f, 40f, 500f, 330f),
    )
    private var text = FIRST
    private var clip = ""
    private val before = ArrayDeque<String>()
    private val after = ArrayDeque<String>()
    private var status = "Nothing here is real. Try it."
    private var scroll = 0f
    private var picked = 0
    private var menu: PointF? = null
    private var held: PointF? = null
    private val strokes = ArrayDeque<List<PointF>>()
    private var box: RectF? = null
    var pointer = PointF(420f, 250f); private set

    private fun front(w: Win) { wins.remove(w); wins.add(w) }
    private fun under(p: PointF) = wins.lastOrNull { it.open && p.x >= it.x && p.x < it.x + it.w && p.y >= it.y && p.y < it.y + it.h }
    private fun icon(i: Int) = RectF(30f, 40f + i * 110, 130f, 136f + i * 110)
    private fun byPid(p: Int) = wins.first { it.pid == p }

    private fun along(pts: List<PointF>) {
        val a = pts.firstOrNull() ?: return; val b = pts.last(); pointer = b; menu = null
        val w = under(a); if (w != null) front(w)
        if (w != null && a.y < w.y + BAR) {
            w.x = (w.x + b.x - a.x).coerceIn(80 - w.w, W - 80f); w.y = (w.y + b.y - a.y).coerceIn(0f, H - 90f); status = "${w.title} was moved"
        } else if (w?.pid == 3) { strokes.addLast(pts.map { PointF(it.x - w.x, it.y - w.y) }); if (strokes.size > 40) strokes.removeFirst(); status = "Drawn" }
        else { box = RectF(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)); status = "Dragged" }
    }
    private fun change(t: String, s: String) { before.addLast(text); if (before.size > 50) before.removeFirst(); after.clear(); text = t; status = s }
    private fun write(t: String) { val n = byPid(1); n.open = true; front(n); change((if (text == FIRST) t else text + t).takeLast(600), "Typed") }

    fun run(command: String, e: Map<String, Any?>) {
        fun n(k: String, or: Float) = (e[k] as? Number)?.toFloat() ?: or
        fun at(k: String = "") = PointF(n("x$k", pointer.x), n("y$k", pointer.y))
        if (command != "cursorMove") box = null
        when (command) {
            "cursorMove" -> pointer = at()
            "cursorClick" -> {
                val p = at(); pointer = p; val button = e["button"]?.toString() ?: "left"; val twice = e["double"] == true
                status = "${if (twice) "Double" else button.replaceFirstChar { it.uppercase() }} click at ${p.x.toInt()}, ${p.y.toInt()}"
                menu = if (button == "right") p else null
                val w = under(p); if (w != null) front(w)
                picked = if (w != null) 0 else (1..3).firstOrNull { icon(it - 1).contains(p.x, p.y) } ?: 0
                if (w != null && button == "left" && p.y < w.y + BAR && p.x > w.x + w.w - 44) w.open = false
                if (picked > 0 && twice) { val o = byPid(picked); o.open = true; front(o); status = "${o.title} is open" }
            }
            "cursorDown" -> { pointer = at(); held = pointer; status = "The button is held down" }
            "cursorUp" -> { held?.let { along(listOf(it, at())) }; held = null }
            "cursorDrag" -> along(listOf(at(), at("2")))
            "cursorPath" -> along((e["points"] as? List<*>).orEmpty().mapNotNull { m -> (m as? Map<*, *>)?.let { PointF((it["x"] as Number).toFloat(), (it["y"] as Number).toFloat()) } })
            "cursorScroll" -> { pointer = at(); val by = n("amount", 0f); scroll = (scroll - by * 0.6f).coerceIn(0f, 1500f); status = if (by > 0) "Scrolled up" else "Scrolled down"; byPid(2).open = true }
            "keyboardType", "paste" -> write(e["text"].toString() + if (e["enter"] == true) "\n" else "")
            "keyboardShortcut" -> {
                val k = e["keys"].toString().lowercase(); status = "Pressed $k"
                when (k) {
                    "enter" -> write("\n"); "space" -> write(" "); "backspace" -> change(text.dropLast(1), "Deleted")
                    "ctrl+c" -> clip = text
                    "ctrl+x" -> { clip = text; change("", "Cut") }
                    "ctrl+v" -> write(clip)
                    "ctrl+z" -> before.removeLastOrNull()?.let { after.addLast(text); text = it; status = "Undone" }
                    "ctrl+y" -> after.removeLastOrNull()?.let { before.addLast(text); text = it; status = "Done again" }
                    "alt+tab" -> { wins.add(0, wins.removeAt(wins.size - 1)); wins.last().open = true }
                    "alt+f4" -> wins.last().open = false
                    "win+d" -> wins.forEach { it.open = false }
                    "esc" -> menu = null
                }
            }
        }
    }

    fun picture(): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); val g = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val t = TextPaint(Paint.ANTI_ALIAS_FLAG)
        fun fill(c: String, x: Float, y: Float, w: Float, h: Float, r: Float = 0f) { p.style = Paint.Style.FILL; p.color = Color.parseColor(c); g.drawRoundRect(x, y, x + w, y + h, r, r, p) }
        fun say(s: String, x: Float, y: Float, c: String, px: Float, bold: Boolean = false, mid: Boolean = false) { t.color = Color.parseColor(c); t.textSize = px; t.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT; t.textAlign = if (mid) Paint.Align.CENTER else Paint.Align.LEFT; g.drawText(s, x, y, t) }
        fun pen(c: String, w: Float) { p.style = Paint.Style.STROKE; p.color = Color.parseColor(c); p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND }
        fill("#10386F", 0f, 0f, W.toFloat(), H.toFloat()); fill("#1A56A8", 700f, -160f, 760f, 760f, 380f)
        listOf("Notes" to "#FFD257", "Long page" to "#FFFFFF", "Paint" to "#5AD08A").forEachIndexed { i, (name, c) ->
            val r = icon(i); if (picked == i + 1) fill("#33FFFFFF", r.left, r.top, 100f, 96f, 8f)
            fill(c, r.left + 28, r.top + 10, 44f, 48f, 7f); say(name, r.left + 50, r.top + 84, "#FFFFFF", 16f, true, true)
        }
        wins.forEachIndexed { n, w ->
            if (!w.open) return@forEachIndexed
            val front = n == wins.size - 1; val head = if (front) "#2383FF" else "#8794A6"
            fill("#47000000", w.x - 3, w.y + 5, w.w + 6, w.h + 4, 12f); fill("#FFFFFF", w.x, w.y, w.w, w.h, 9f); fill(head, w.x, w.y, w.w, BAR, 9f); fill(head, w.x, w.y + 14, w.w, BAR - 14)
            say(w.title, w.x + 14, w.y + 23, "#FFFFFF", 16f, true)
            pen("#FFFFFF", 2f); g.drawLine(w.x + w.w - 27, w.y + 12, w.x + w.w - 17, w.y + 22, p); g.drawLine(w.x + w.w - 17, w.y + 12, w.x + w.w - 27, w.y + 22, p)
            g.save(); g.clipRect(w.x, w.y + BAR, w.x + w.w, w.y + w.h - 4)
            when (w.pid) {
                1 -> {
                    t.color = Color.parseColor("#1B1D21"); t.textSize = 21f; t.typeface = Typeface.DEFAULT; t.textAlign = Paint.Align.LEFT
                    val s = text + if (front) "|" else ""
                    @Suppress("DEPRECATION") val l = StaticLayout(s, t, (w.w - 40).toInt(), Layout.Alignment.ALIGN_NORMAL, 1.15f, 0f, false)
                    g.translate(w.x + 18, w.y + 48 - maxOf(0f, l.height - (w.h - BAR - 24))); l.draw(g)
                }
                2 -> {
                    val top = w.y + BAR
                    for (i in 0 until 50) { val y = top + 14 + i * 38 - scroll; if (y < top - 40 || y > w.y + w.h) continue; fill(if (i % 2 == 1) "#F1F5FA" else "#DFEAFB", w.x + 14, y, w.w - 46, 32f, 6f); say("Line ${i + 1}", w.x + 28, y + 22, "#1B1D21", 17f) }
                    val track = w.h - BAR - 24; fill("#E2E7EE", w.x + w.w - 18, top + 10, 8f, track, 4f); fill("#7F8DA0", w.x + w.w - 18, top + 10 + scroll / 1500 * (track - 60), 8f, 60f, 4f)
                }
                else -> {
                    pen("#1666D8", 5f)
                    strokes.forEach { s -> for (i in 1 until s.size) g.drawLine(w.x + s[i - 1].x, w.y + s[i - 1].y, w.x + s[i].x, w.y + s[i].y, p) }
                    if (strokes.isEmpty()) say("Slide to draw here", w.x + 18, w.y + 66, "#69727F", 18f)
                }
            }
            g.restore()
        }
        box?.let { fill("#402383FF", it.left, it.top, it.width(), it.height()); pen("#6FB0FF", 2f); g.drawRect(it, p) }
        menu?.let { m ->
            val x = minOf(m.x, W - 190f); val y = minOf(m.y, H - 190f); fill("#4D000000", x - 2, y + 4, 184f, 128f, 10f); fill("#FFFFFF", x, y, 180f, 126f, 9f)
            listOf("Open", "Copy", "Properties").forEachIndexed { i, s -> say(s, x + 18, y + 31 + i * 37, "#1B1D21", 17f) }
        }
        fill("#0B1A30", 0f, H - 44f, W.toFloat(), 44f); say("Practice", 18f, H - 16f, "#7FB6FF", 17f, true); say(status, 110f, H - 16f, "#FFFFFF", 17f)
        return bmp
    }

    companion object { const val W = 1280; const val H = 720; private const val BAR = 34f; private const val FIRST = "Tap here and type." }
}
