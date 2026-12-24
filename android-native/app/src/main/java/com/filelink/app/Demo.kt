package com.filelink.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * "Try the demo": the real app with pretend PCs. The pretend FileLink server (assets/demo-server.js, the website's own demo)
 * runs in a hidden web view, and the app talks to it at an address that exists on this phone only (127.0.0.1).
 * Nothing is sent over the internet, and it is all gone when the app closes.
 */
object Demo {
    @Volatile var site: String? = null; private set
    val active get() = site != null
    private var web: WebView? = null
    private var server: ServerSocket? = null
    private var login = CompletableDeferred<Pair<String, String>>()

    private class Ask(val id: String, val method: String, val path: String, val body: ByteArray)
    private class Answer(val status: Int, val type: String, val body: ByteArray, val ask: Ask? = null)

    private val asks = LinkedBlockingQueue<Ask>()
    private val waiting = ConcurrentHashMap<String, ArrayBlockingQueue<Answer>>()
    private val ids = AtomicLong()

    /** Starts it and signs in with the demo account. */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun start(ctx: Context): User {
        stop()
        login = CompletableDeferred()
        val app = ctx.applicationContext
        val js = withContext(Dispatchers.IO) { app.assets.open("demo-server.js").use { it.readBytes() } }
        val s = withContext(Dispatchers.IO) { ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) }
        server = s
        val base = "http://127.0.0.1:${s.localPort}"
        val pool = Executors.newCachedThreadPool()
        Thread {
            try { while (true) { val c = s.accept(); pool.execute { runCatching { c.use { handle(it, js) } } } } } catch (_: Exception) { pool.shutdownNow() }
        }.apply { isDaemon = true }.start()
        withContext(Dispatchers.Main) {
            web = WebView(app).apply { settings.javaScriptEnabled = true; loadUrl("$base/__page") }
        }
        try {
            val (name, password) = withTimeout(30_000) { login.await() }
            site = base
            return Api.login(name, password)
        } catch (e: Exception) { stop(); throw e }
    }

    fun stop() {
        site = null
        runCatching { server?.close() }; server = null
        val w = web; web = null
        w?.post { w.destroy() }
        asks.clear(); waiting.clear()
    }

    private const val PAGE = "<!doctype html><meta charset=\"utf-8\"><script>window.__realFetch=window.fetch.bind(window);window.process={env:{NODE_ENV:\"production\",DIRECT_UPLOADS:\"0\",DIRECT_SMALL_UPLOADS:\"0\"}};</script><script src=\"/__demo.js\"></script>"

    private fun line(i: InputStream): String? {
        val o = ByteArrayOutputStream()
        while (true) { val b = i.read(); if (b < 0) return if (o.size() == 0) null else o.toString("UTF-8"); if (b == 10) return o.toString("UTF-8").trimEnd('\r'); o.write(b) }
    }
    private fun exact(i: InputStream, n: Int): ByteArray { val b = ByteArray(n); java.io.DataInputStream(i).readFully(b); return b }

    private fun handle(c: Socket, js: ByteArray) {
        val i = BufferedInputStream(c.getInputStream())
        val first = line(i) ?: return
        val method = first.substringBefore(' ')
        val path = first.substringAfter(' ').substringBeforeLast(' ')
        var length = 0; var chunked = false
        while (true) {
            val h = line(i) ?: return
            if (h.isEmpty()) break
            val k = h.substringBefore(':').lowercase(); val v = h.substringAfter(':').trim()
            if (k == "content-length") length = v.toInt()
            if (k == "transfer-encoding" && v.contains("chunked", true)) chunked = true
        }
        val body = if (!chunked) exact(i, length) else {
            val o = ByteArrayOutputStream()
            while (true) { val n = (line(i) ?: "0").substringBefore(';').trim().toInt(16); if (n == 0) { line(i); break }; o.write(exact(i, n)); line(i) }
            o.toByteArray()
        }
        val a = answer(method, path, body, js)
        val head = StringBuilder("HTTP/1.1 ${a.status} OK\r\nContent-Type: ${a.type}\r\nContent-Length: ${a.body.size}\r\nConnection: close\r\n")
        a.ask?.let { head.append("x-id: ${it.id}\r\nx-method: ${it.method}\r\nx-path: ${it.path}\r\n") }
        c.getOutputStream().run { write(head.append("\r\n").toString().toByteArray()); if (method != "HEAD") write(a.body); flush() }
    }

    private fun answer(method: String, path: String, body: ByteArray, js: ByteArray): Answer {
        fun q(k: String) = Uri.parse("http://x$path").getQueryParameter(k) ?: ""
        val none = ByteArray(0)
        return when (path.substringBefore('?')) {
            "/__page" -> Answer(200, "text/html; charset=utf-8", PAGE.toByteArray())
            "/__demo.js" -> Answer(200, "text/javascript; charset=utf-8", js)
            "/__next" -> { val x = asks.poll(20, TimeUnit.SECONDS); if (x == null) Answer(204, "text/plain", none) else Answer(200, "application/octet-stream", x.body, x) }
            "/__done" -> { waiting.remove(q("id"))?.offer(Answer(q("status").toIntOrNull() ?: 502, q("type"), body)); Answer(200, "text/plain", none) }
            "/__ready" -> { login.complete(q("user") to q("password")); Answer(200, "text/plain", none) }
            else -> {
                val id = ids.incrementAndGet().toString(); val box = ArrayBlockingQueue<Answer>(1)
                waiting[id] = box; asks.add(Ask(id, method, path, body))
                box.poll(60, TimeUnit.SECONDS) ?: Answer(504, "text/plain", "The demo did not answer".toByteArray()).also { waiting.remove(id) }
            }
        }
    }
}
