package com.filelink.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * The direct line to a PC: real video from it, mouse and keyboard to it, without the server in between. On the same Wi-Fi it stays inside
 * that Wi-Fi by itself. The page uses the same code as the website (live/peer.js, made from livePeer.ts); [web] is also what shows the video.
 */
internal class LiveLine(ctx: Context, private val scope: CoroutineScope, private val session: RoomSession, private val target: String) {
    var onSize: (Int, Int) -> Unit = { _, _ -> }
    var onPointer: (Int, Int) -> Unit = { _, _ -> }
    /** Finished when the line is gone. */
    val ended = CompletableDeferred<Unit>()

    private val main = Handler(Looper.getMainLooper())
    private val opened = CompletableDeferred<Unit>()
    private val waiting = HashMap<Int, CompletableDeferred<JSONObject>>()
    private var next = 0
    private var closed = false
    private val hold = Mutex()
    private var heldAt = 0L
    private var newest: Pair<Int, Int>? = null
    private var movedAt = 0L

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    val web: WebView = WebView(ctx).apply {
        setBackgroundColor(android.graphics.Color.BLACK)
        settings.javaScriptEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false
        isClickable = false; isFocusable = false
        addJavascriptInterface(Bridge(), "phone")
        // Without this Android draws a big play button until the first picture is there.
        webChromeClient = object : android.webkit.WebChromeClient() {
            override fun getDefaultVideoPoster(): android.graphics.Bitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        }
    }

    private inner class Bridge {
        @JavascriptInterface fun post(text: String) { main.post { if (!closed) heard(JSONObject(text)) } }
    }

    /** Returns when picture and mouse are there; throws when there is no direct way, or the PC says no. */
    suspend fun start() {
        val ice = try { Api.call("liveIce", session = session, readTimeoutMs = 10_000).optJSONArray("ice") } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        val peer = web.context.assets.open("live/peer.js").bufferedReader().readText()
        web.loadDataWithBaseURL("https://live.filelink.local/", PAGE.replace("/*PEER*/", peer).replace("/*START*/", "start(${ice ?: "null"}, ${JSONArray(addresses())});"), "text/html", "utf-8", null)
        try { withTimeout(75_000) { opened.await() } }
        catch (e: kotlinx.coroutines.TimeoutCancellationException) { throw Exception("No direct connection") }
    }

    private fun heard(m: JSONObject) {
        when (m.optString("t")) {
            "signal" -> scope.launch {
                val n = m.getInt("n")
                try { js("answered($n, ${Api.rpc(session, target, "liveConnect", mapOf("offer" to m.getString("offer")))})") }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { opened.completeExceptionally(e); js("answered($n, null)") }
            }
            "open" -> opened.complete(Unit)
            "failed" -> opened.completeExceptionally(Exception(m.optString("text")))
            "size" -> onSize(m.optInt("w"), m.optInt("h"))
            "pointer" -> if (System.currentTimeMillis() - movedAt > 250) onPointer(m.optInt("x"), m.optInt("y"))
            "end" -> ended.complete(Unit)
            "done" -> waiting.remove(m.optInt("id"))?.let { w -> if (m.isNull("error")) w.complete(JSONObject().put("result", m.opt("result"))) else w.completeExceptionally(ApiException(m.optString("error"), 400)) }
        }
    }

    private fun js(code: String) { if (!closed) web.evaluateJavascript(code, null) }

    /** The server is told now and then who uses the PC, so that two never do at once. */
    private suspend fun held() {
        val ago = System.currentTimeMillis() - heldAt
        if (ago > 15_000) hold.withLock { if (System.currentTimeMillis() - heldAt > 15_000) tellHold() }
        else if (ago > 8_000 && hold.tryLock()) scope.launch { try { tellHold() } catch (e: CancellationException) { throw e } catch (_: Exception) { heldAt = 0 } finally { hold.unlock() } }
    }
    private suspend fun tellHold() { Api.call("pcHold", mapOf("target" to target), session = session, readTimeoutMs = 15_000); heldAt = System.currentTimeMillis() }

    /** A click, a key, the wheel. The answer looks like the one of Api.control. */
    suspend fun call(command: String, extra: Map<String, Any?>): JSONObject {
        movedAt = System.currentTimeMillis()
        held()
        if (closed) throw ApiException("The connection to the PC was lost", 503)
        val id = ++next; val w = CompletableDeferred<JSONObject>(); waiting[id] = w
        js("call($id, ${JSONObject.quote(command)}, ${JSONObject(extra)})")
        return withTimeout(20_000) { w.await() }
    }

    /** The pointer goes here. Nothing waits for it; only the newest place counts. */
    suspend fun move(x: Int, y: Int) {
        movedAt = System.currentTimeMillis(); newest = x to y
        held()
        newest?.let { (nx, ny) -> newest = null; js("peer.move($nx, $ny)") }
    }

    fun close() {
        if (closed) return
        closed = true
        waiting.values.forEach { it.completeExceptionally(ApiException("The connection to the PC was lost", 503)) }; waiting.clear()
        ended.complete(Unit)
        web.evaluateJavascript("peer && peer.close()", null)
        (web.parent as? ViewGroup)?.removeView(web)
        // A moment, so that the goodbye reaches the PC.
        main.postDelayed({ web.destroy() }, 400)
    }

    /** The addresses of this phone in its Wi-Fi. The page alone cannot know them. */
    private fun addresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { n -> n.isUp && !n.isLoopback && listOf("wlan", "swlan", "eth", "ap", "rndis").any { n.name.startsWith(it) } }
            .flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && it.isSiteLocalAddress }.mapNotNull { it.hostAddress }
    } catch (_: Exception) { emptyList() }

    private companion object {
        const val PAGE = """<!doctype html><meta name="viewport" content="width=device-width"><style>html,body{margin:0;height:100%;background:#000;overflow:hidden}video{width:100%;height:100%;object-fit:fill;display:block}</style>
<video muted autoplay playsinline disablepictureinpicture></video><script>/*PEER*/</script><script>
const post = (m) => phone.post(JSON.stringify(m));
const asked = new Map(); let peer, n = 0;
const video = document.querySelector("video");
document.addEventListener("visibilitychange", () => { if (!document.hidden && video.srcObject) video.play().catch(() => {}); });
function answered(i, a) { const y = asked.get(i); asked.delete(i); if (y) y(a || {}); }
function call(id, command, params) {
  peer.call(command, params).then((result) => post({ t: "done", id, result: result === undefined ? null : result }), (e) => post({ t: "done", id, error: e.message }));
}
async function start(ice, ips) {
  try {
    peer = new FileLinkLive.LivePeer({
      video, ice: ice || undefined, ips,
      signal: (offer) => new Promise((yes) => { asked.set(++n, yes); post({ t: "signal", n, offer }); }),
      onSize: (w, h) => post({ t: "size", w, h }), onPointer: (x, y) => post({ t: "pointer", x, y }), onEnd: () => post({ t: "end" }),
    });
    await peer.start();
    // Connected, but no picture arrives: the old way is better than a black screen.
    for (let i = 0; i < 60 && !video.videoWidth; i++) await new Promise((r) => setTimeout(r, 100));
    if (!video.videoWidth) { peer.close(); throw new Error("No video arrived"); }
    post({ t: "open" });
  } catch (e) { post({ t: "failed", text: String((e && e.message) || e) }); }
}
/*START*/</script>"""
    }
}

/** The video of the line. The same view moves between the small and the full screen. */
@Composable
internal fun LiveVideo(web: WebView, modifier: Modifier) {
    AndroidView(
        factory = { c -> FrameLayout(c) },
        modifier = modifier,
        update = { box ->
            if (web.parent !== box) {
                (web.parent as? ViewGroup)?.removeView(web)
                box.removeAllViews()
                box.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        },
    )
}
