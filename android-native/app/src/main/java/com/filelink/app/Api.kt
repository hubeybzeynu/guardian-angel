package com.filelink.app

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** The service answered with an error message (wrong password, room not found, ...). */
class ApiException(message: String, val status: Int) : Exception(message)

data class User(
    val userId: String,
    val userToken: String,
    val username: String,
    val nickname: String?,
    val tierLabel: String,
    /** The picture of the account as a small data URL; null = the first letter of the name. */
    val picture: String? = null,
)

data class RoomSession(
    val code: String,
    val name: String,
    val deviceId: String,
    val deviceToken: String,
    val deviceName: String,
)

data class RoomRow(val code: String, val name: String, val devices: Int, val online: Int)

data class DeviceRow(
    val id: String,
    val name: String,
    val platform: String,
    val online: Boolean,
    val kind: String,
    val version: String,
    val osInfo: String = "",
    /** Every FileLink client running on this PC right now (CLI and desktop app can run together): kind to version. */
    val clients: List<Pair<String, String>> = emptyList(),
    /** When it was last on (ISO time). */
    val seen: String = "",
    /** false only for a device that signed in and was not accepted yet. */
    val accepted: Boolean = true,
)

data class FolderRow(val name: String, val path: String)
data class FileRow(val id: String, val name: String, val size: Long, val from: String, val created: String)

/** One window that can receive typed text on a PC. */
data class AppWindow(val pid: Int, val label: String, val title: String)

/** Local storage: sign-in, the open room and the last answers (so lists still show without a connection). */
class Store(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("filelink", Context.MODE_PRIVATE)

    fun getUser(): User? = p.getString("user", null)?.let {
        runCatching {
            val j = JSONObject(it)
            User(
                j.getString("userId"), j.getString("userToken"), j.getString("username"),
                j.optString("nickname").ifBlank { null }, j.optString("tierLabel", ""), j.optString("picture").ifBlank { null },
            )
        }.getOrNull()
    }

    fun setUser(u: User?) {
        if (u == null) {
            val e = p.edit().remove("user").remove("session")
            p.all.keys.filter { it.startsWith("session:") || it.startsWith("cache:") }.forEach { e.remove(it) }
            e.apply()
            return
        }
        val j = JSONObject()
            .put("userId", u.userId).put("userToken", u.userToken).put("username", u.username)
            .put("nickname", u.nickname ?: "").put("tierLabel", u.tierLabel).put("picture", u.picture ?: "")
        p.edit().putString("user", j.toString()).apply()
    }

    fun deviceKey(): String {
        val k = p.getString("deviceKey", null)
        if (k != null) return k
        val n = "android-" + UUID.randomUUID().toString()
        p.edit().putString("deviceKey", n).apply()
        return n
    }

    fun cacheGet(key: String): String? = p.getString("cache:$key", null)
    fun cachePut(key: String, value: String) {
        p.edit().putString("cache:$key", value).apply()
    }

    fun saveSession(s: RoomSession) {
        val j = JSONObject().put("code", s.code).put("name", s.name).put("deviceId", s.deviceId)
            .put("deviceToken", s.deviceToken).put("deviceName", s.deviceName)
        p.edit().putString("session:${s.code}", j.toString()).apply()
    }

    fun savedSession(code: String): RoomSession? = p.getString("session:$code", null)?.let {
        runCatching {
            val j = JSONObject(it)
            RoomSession(j.getString("code"), j.getString("name"), j.getString("deviceId"), j.getString("deviceToken"), j.getString("deviceName"))
        }.getOrNull()
    }

    /** Sessions kept for the background watcher (they survive leaving a room). */
    fun saveBg(s: RoomSession) {
        if (Demo.active) return // the background check looks at real rooms only
        val j = JSONObject().put("code", s.code).put("name", s.name).put("deviceId", s.deviceId)
            .put("deviceToken", s.deviceToken).put("deviceName", s.deviceName)
        p.edit().putString("bg:${s.code}", j.toString()).apply()
    }

    fun bgSessions(): List<RoomSession> = p.all.filterKeys { it.startsWith("bg:") }.values.mapNotNull {
        runCatching {
            val j = JSONObject(it as String)
            RoomSession(j.getString("code"), j.getString("name"), j.getString("deviceId"), j.getString("deviceToken"), j.getString("deviceName"))
        }.getOrNull()
    }

    fun clearBg() {
        val e = p.edit(); p.all.keys.filter { it.startsWith("bg:") || it.startsWith("notified:") }.forEach { e.remove(it) }; e.apply()
    }

    fun wasNotified(id: String) = p.getBoolean("notified:$id", false)
    /** True only for the first caller for this id, so two pollers can never both notify the same request. */
    /** Downloaded-files history (newest first), kept on the phone. */
    @Synchronized fun addDownload(name: String, size: Long, uri: String, mime: String) {
        val arr = downloads()
        val o = JSONObject().put("name", name).put("size", size).put("uri", uri).put("mime", mime).put("at", System.currentTimeMillis())
        val out = org.json.JSONArray().put(o)
        for (i in 0 until minOf(arr.length(), 299)) out.put(arr.getJSONObject(i))
        p.edit().putString("downloads", out.toString()).apply()
    }
    fun downloads(): org.json.JSONArray = runCatching { org.json.JSONArray(p.getString("downloads", "[]")) }.getOrDefault(org.json.JSONArray())
    @Synchronized fun removeDownload(at: Long) {
        val arr = downloads(); val out = org.json.JSONArray()
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optLong("at") != at) out.put(arr.getJSONObject(i))
        p.edit().putString("downloads", out.toString()).apply()
    }

    @Synchronized fun claimNotify(id: String): Boolean {
        if (p.getBoolean("notified:$id", false)) return false
        p.edit().putBoolean("notified:$id", true).commit(); return true
    }
    fun unclaimNotify(id: String) { p.edit().remove("notified:$id").apply() }
    fun markNotified(id: String) { p.edit().putBoolean("notified:$id", true).apply() }

    fun forgetSession(code: String) {
        p.edit().remove("session:$code").apply()
    }

    fun number(k: String, d: Float) = p.getFloat(k, d)
    fun setNumber(k: String, v: Float) { p.edit().putFloat(k, v).apply() }
    fun theme(): String = p.getString("theme", "system") ?: "system"
    fun setTheme(t: String) {
        p.edit().putString("theme", t).apply()
    }

    fun getString(key: String): String? = p.getString(key, null)
    fun putString(key: String, v: String) { p.edit().putString(key, v).apply() }
    fun getBool(key: String, def: Boolean) = p.getBoolean(key, def)
    fun putBool(key: String, v: Boolean) {
        p.edit().putBoolean(key, v).apply()
    }

    fun preferredSite(): Int = 0
    fun setPreferredSite(i: Int) {
        p.edit().putInt("site", i).apply()
    }
}

/** Talks to the FileLink service. Tries the main site, then the backup one, when the first does not answer properly. */
object Api {
    // Lovable only: the Vercel site is a different backend (and is paused), so failing over to it breaks sign-in.
    val sites get() = listOf(Demo.site ?: "https://filelinkhub.netlify.app")
    var store: Store? = null

    private fun post(base: String, body: JSONObject, readTimeoutMs: Int): JSONObject {
        val c = URL("$base/api/public/link").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = readTimeoutMs
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            c.setRequestProperty("accept", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val trimmed = text.trim()
            // A paused or broken site answers with a web page, not data: treat that as "not reachable".
            if (!trimmed.startsWith("{")) throw IOException("The service did not answer properly ($code)")
            val j = JSONObject(trimmed)
            if (code >= 400 || (j.has("error") && !j.isNull("error"))) {
                val said = j.optString("error", "Request failed ($code)")
                // The app is newer than the website it talks to.
                throw ApiException(if (said.startsWith("Unknown action")) "This works after the new version of the FileLink website is online." else said, code)
            }
            return j
        } finally {
            c.disconnect()
        }
    }

    suspend fun call(
        action: String,
        fields: Map<String, Any?> = emptyMap(),
        session: RoomSession? = null,
        user: User? = null,
        readTimeoutMs: Int = 60_000,
    ): JSONObject = withContext(Dispatchers.IO) {
        if (fields["target"] == "") throw ApiException("Select at least one PC first", 400) // the sections are shown without a PC too
        val body = JSONObject().put("action", action)
        if (session != null) {
            body.put("deviceId", session.deviceId).put("deviceToken", session.deviceToken)
        }
        if (user != null) body.put("userId", user.userId).put("userToken", user.userToken)
        for ((k, v) in fields) body.put(k, toJson(v))
        // The server sees that it is the owner of the room, so the PC does not ask this same phone.
        if (user == null && (action == "rpc" || action == "control" || action == "rpcExec")) store?.getUser()?.let { body.put("userId", it.userId).put("userToken", it.userToken) }
        val first = store?.preferredSite() ?: 0
        val order = sites.indices.sortedBy { if (it == first) -1 else it }
        var last: Exception = IOException("No connection")
        for (i in order) {
            try {
                val r = post(sites[i], body, readTimeoutMs)
                if (i != first) store?.setPreferredSite(i)
                return@withContext r
            } catch (e: ApiException) {
                Fails.check(action, fields, e)
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last
    }

    private fun toJson(v: Any?): Any? = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, x) -> o.put(k.toString(), toJson(x)) } }
        is List<*> -> JSONArray().also { a -> v.forEach { a.put(toJson(it)) } }
        else -> v
    }

    // ---- account ----

    private fun parseUser(j: JSONObject) = User(
        j.getString("userId"), j.getString("userToken"), j.getString("username"),
        j.optString("nickname").ifBlank { null }, j.optString("tierLabel", ""),
        picture = if (j.isNull("picture")) null else j.optString("picture").ifBlank { null },
    )

    suspend fun login(username: String, password: String): User =
        parseUser(call("userLogin", mapOf("username" to username, "password" to password)))

    suspend fun signup(username: String, password: String): Pair<User, String> {
        val j = call("signup", mapOf("username" to username, "password" to password))
        return parseUser(j) to j.optString("recoveryCode", "")
    }

    suspend fun recover(username: String, code: String, newPassword: String): Pair<User, String> {
        val j = call("recoverAccount", mapOf("username" to username, "recoveryCode" to code, "newPassword" to newPassword))
        return parseUser(j) to j.optString("recoveryCode", "")
    }

    suspend fun myRooms(user: User): List<RoomRow> {
        val j = call("myRooms", user = user)
        return roomsFrom(j)
    }

    fun roomsFrom(j: JSONObject): List<RoomRow> {
        val a = j.optJSONArray("rooms") ?: return emptyList()
        return (0 until a.length()).map {
            val r = a.getJSONObject(it)
            RoomRow(r.getString("code"), r.optString("name", "Room"), r.optInt("devices"), r.optInt("onlineDevices"))
        }
    }

    /** Joins a room as this phone. Returns the session, or throws when the owner has to approve first. */
    suspend fun join(code: String, user: User?, deviceKey: String): RoomSession {
        // This phone is named after the signed-in account (the nickname, else the username), never the phone model.
        val name = (user?.nickname?.takeIf { it.isNotBlank() } ?: user?.username?.takeIf { it.isNotBlank() } ?: "Android phone").take(23)
        val fields = mutableMapOf<String, Any?>(
            "code" to code, "deviceName" to name, "platform" to "Android",
            "clientKind" to "web", "deviceKey" to deviceKey, "takeover" to true,
            "osInfo" to "Android ${android.os.Build.VERSION.RELEASE}",
        )
        val j = call("register", fields, user = user)
        val room = j.getJSONObject("room")
        val dev = j.getJSONObject("device")
        if (!dev.optBoolean("approved", true)) {
            throw ApiException("The room owner has to approve this phone first. Ask them, then try again.", 403)
        }
        return RoomSession(room.getString("code"), room.optString("name", "Room"), dev.getString("id"), dev.getString("token"), dev.optString("name", name))
    }

    /** Opens a room: reuses this phone's saved session when it still works, otherwise registers again. */
    suspend fun enterRoom(code: String, user: User, store: Store): RoomSession {
        val saved = store.savedSession(code)
        if (saved != null) {
            try {
                devices(saved)
                return saved
            } catch (e: ApiException) {
                store.forgetSession(code)
            } catch (e: Exception) {
                // No connection: still open the room from what is saved, lists come from the saved copy.
                return saved
            }
        }
        val s = join(code, user, store.deviceKey())
        store.saveSession(s)
        return s
    }

    // ---- files and devices ----

    private fun clean(d: JSONObject, key: String): String {
        if (d.isNull(key)) return ""
        val v = d.optString(key, "").trim()
        return if (v.equals("null", true) || v.equals("unknown", true)) "" else v
    }

    fun devicesFrom(j: JSONObject): List<DeviceRow> {
        val a = j.optJSONArray("devices") ?: return emptyList()
        return (0 until a.length()).map {
            val d = a.getJSONObject(it)
            DeviceRow(
                d.getString("id"), clean(d, "name").ifBlank { "Device" }, clean(d, "platform"),
                d.optBoolean("online"), clean(d, "clientKind"), clean(d, "agentVersion"), clean(d, "osInfo"),
                d.optJSONArray("clients")?.let { c -> (0 until c.length()).map { i -> c.getJSONObject(i).let { o -> o.optString("kind") to clean(o, "version") } } } ?: emptyList(),
                clean(d, "lastSeen"), d.optBoolean("acknowledged", true),
            )
        }
    }

    suspend fun renameDevice(s: RoomSession, id: String, name: String): JSONObject =
        call("updateDevice", mapOf("targetId" to id, "name" to name), session = s)

    suspend fun deleteDevice(s: RoomSession, id: String): JSONObject =
        call("deleteDevice", mapOf("targetId" to id), session = s, readTimeoutMs = 90_000)

    /** Tell the service this phone is leaving the room so it shows offline at once. Never throws. */
    suspend fun leave(s: RoomSession) {
        try {
            call("leaveRoom", session = s, readTimeoutMs = 8_000)
        } catch (_: Exception) {
        }
    }

    suspend fun connectors(user: User): JSONObject = call("connectorList", user = user)

    suspend fun devices(s: RoomSession): JSONObject = call("devices", session = s)

    suspend fun ls(s: RoomSession, path: String, user: User?): JSONObject =
        call("ls", mapOf("path" to path), session = s, user = user)

    fun filesFrom(j: JSONObject): Pair<List<FolderRow>, List<FileRow>> {
        val fo = j.optJSONArray("folders") ?: JSONArray()
        val fi = j.optJSONArray("files") ?: JSONArray()
        val folders = (0 until fo.length()).map { val f = fo.getJSONObject(it); FolderRow(f.getString("name"), f.getString("path")) }
        val files = (0 until fi.length()).map {
            val f = fi.getJSONObject(it)
            FileRow(f.getString("id"), f.getString("file_name"), f.optLong("size_bytes"), f.optString("from_name", ""), f.optString("created_at", ""))
        }
        return folders to files
    }

    suspend fun downloadUrl(s: RoomSession, id: String, user: User?): String =
        call("download", mapOf("transferId" to id), session = s, user = user).getString("url").replace(" ", "%20")

    // ---- control ----

    suspend fun rpc(s: RoomSession, target: String, method: String, params: Map<String, Any?> = emptyMap(), readTimeoutMs: Int = 75_000): JSONObject {
        val j = call("rpc", mapOf("target" to target, "method" to method, "params" to params), session = s, readTimeoutMs = readTimeoutMs)
        return j.optJSONObject("result") ?: JSONObject()
    }

    suspend fun control(s: RoomSession, target: String, command: String, extra: Map<String, Any?> = emptyMap()): JSONObject {
        val f = mutableMapOf<String, Any?>("target" to target, "command" to command)
        f.putAll(extra)
        return call("control", f, session = s, readTimeoutMs = 75_000)
    }

    suspend fun screenSize(s: RoomSession, target: String): Pair<Int, Int> {
        val r = control(s, target, "cursorInfo").optJSONObject("result")
        val w = r?.optInt("width") ?: 0
        val h = r?.optInt("height") ?: 0
        return (if (w > 0) w else 1920) to (if (h > 0) h else 1080)
    }

    /** One picture of the PC screen as base64 JPEG. */
    /** How big and how fast the pointer is on the live screen. Kept on this phone. */
    val pointerSize get() = store?.number("pointerSize", 0.8f) ?: 0.8f
    /** The live screen the old way: single pictures through the server. */
    var livePictures: Boolean
        get() = (store?.number("livePictures", 0f) ?: 0f) > 0f
        set(v) { store?.setNumber("livePictures", if (v) 1f else 0f) }
    val pointerSpeed get() = store?.number("pointerSpeed", 1f) ?: 1f
    fun keepPointer(size: Float? = null, speed: Float? = null) { size?.let { store?.setNumber("pointerSize", it) }; speed?.let { store?.setNumber("pointerSpeed", it) } }

    /** One frame of the live view. `image` is null when nothing changed on the screen since the last frame. */
    class LiveFrame(val seq: Int, val width: Int, val height: Int, val px: Int, val py: Int, val image: String?, val wait: Int = 0)

    suspend fun liveFrame(s: RoomSession, target: String): LiveFrame {
        val r = rpc(s, target, "liveFrame", mapOf("scale" to 0.62, "quality" to 62, "fps" to 10))
        val p = r.optJSONObject("pointer")
        return LiveFrame(r.optInt("seq"), r.optInt("width"), r.optInt("height"), p?.optInt("x", -1) ?: -1, p?.optInt("y", -1) ?: -1, r.optString("image").ifBlank { null }, r.optInt("wait"))
    }

    suspend fun screenshot(s: RoomSession, target: String): String {
        val r = rpc(s, target, "screenshot", mapOf("preview" to true, "scale" to 0.72, "quality" to 78))
        val err = r.optString("error")
        if (err.isNotBlank()) throw ApiException(err, 500)
        val img = r.optString("image").ifBlank { r.optString("data") }
        if (img.isBlank()) throw ApiException("The PC sent no picture", 500)
        return img.substringAfter("base64,")
    }

    private val skip = setOf(
        "textinputhost.exe", "applicationframehost.exe", "searchhost.exe",
        "startmenuexperiencehost.exe", "shellexperiencehost.exe", "systemsettings.exe",
    )

    /** Apps that have a window, i.e. the ones that can receive typed text. */
    suspend fun typeTargets(s: RoomSession, target: String): List<AppWindow> {
        val r = rpc(s, target, "tasklist")
        val a = r.optJSONArray("processes") ?: return emptyList()
        val seen = HashSet<Int>()
        val out = ArrayList<AppWindow>()
        for (i in 0 until a.length()) {
            val p = a.getJSONObject(i)
            val title = p.optString("windowTitle").trim()
            val pid = p.optString("pid").toIntOrNull() ?: continue
            val exe = p.optString("name").lowercase()
            if (title.isEmpty() || pid <= 0 || !seen.add(pid) || exe in skip) continue
            val label = p.optString("name").removeSuffix(".exe").removeSuffix(".EXE").replaceFirstChar { it.uppercase() }
            out.add(AppWindow(pid, label, title))
        }
        return out.sortedWith(compareBy({ it.label }, { it.title }))
    }
}
