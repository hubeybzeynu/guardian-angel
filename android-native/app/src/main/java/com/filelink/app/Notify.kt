package com.filelink.app

import androidx.compose.foundation.layout.Row
import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Join requests and connector approvals, shown as phone notifications with an Approve box. */
object Notifier {
    const val CHANNEL = "requests"

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Requests", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Someone asks to join your room or to control a PC, or an AI asks for your OK"
            })
        }
    }

    fun canPost(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun extras(i: Intent, kind: String, code: String, id: String, text: String): Intent =
        i.putExtra("kind", kind).putExtra("code", code).putExtra("id", id).putExtra("text", text)

    fun post(ctx: Context, kind: String, code: String, id: String, title: String, text: String): Boolean {
        if (!canPost(ctx)) return false
        ensureChannel(ctx)
        val n = id.hashCode()
        fun act(op: String, req: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, n + req,
            extras(Intent(ctx, ActionReceiver::class.java).setAction(op), kind, code, id, text),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Tapping the message opens only the small Approve box, not the app.
        val box = PendingIntent.getActivity(
            ctx, n,
            extras(Intent(ctx, ApproveActivity::class.java), kind, code, id, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(ctx.resources, R.mipmap.ic_launcher))
            .setColor(0xFF1F6FEB.toInt())
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(box)
            .addAction(0, if (kind == "join") "Approve" else "Allow", act("approve", 1))
            .addAction(0, "Deny", act("deny", 2))
        if (kind == "join") b.addAction(0, "Block", act("block", 3))
        return try { NotificationManagerCompat.from(ctx).notify(n, b.build()); true } catch (_: SecurityException) { false }
    }

    fun cancel(ctx: Context, id: String) = NotificationManagerCompat.from(ctx).cancel(id.hashCode())

    /** Looks for new requests and notifies once per request. Never throws. */
    suspend fun check(ctx: Context, store: Store) {
        val user = store.getUser() ?: return
        for (s in store.bgSessions()) {
            val r = runCatching { Api.call("listPendingDevices", session = s, user = user, readTimeoutMs = 20_000) }.getOrNull() ?: continue
            val a = r.optJSONArray("pending") ?: continue
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val id = o.optString("id")
                if (id.isBlank() || !store.claimNotify("join:$id")) continue
                val what = listOfNotNull(o.optString("name").ifBlank { null }, o.optString("platform").ifBlank { null }).joinToString(" · ")
                if (!post(ctx, "join", s.code, id, "Join request · ${s.name}", "$what wants to join ${s.name}")) store.unclaimNotify("join:$id")
            }
        }
        val both = runCatching { Api.call("connectorApprovals", user = user, readTimeoutMs = 20_000) }.getOrNull()
        val asks = both?.optJSONArray("asks")
        if (asks != null) for (i in 0 until asks.length()) {
            val o = asks.getJSONObject(i)
            val id = o.optString("id")
            if (id.isBlank() || o.optString("kind") == "join" || !store.claimNotify("pc:$id")) continue
            val control = o.optString("kind") == "control"
            val title = if (control) "${o.optString("who")} wants to control ${o.optString("device")}" else "${o.optString("who")} asks, on ${o.optString("device")}"
            if (!post(ctx, "pc", "", id, title, o.optString("text").ifBlank { "Allow the mouse and keyboard?" })) store.unclaimNotify("pc:$id")
        }
        val ap = both?.optJSONArray("approvals")
        if (ap != null) for (i in 0 until ap.length()) {
            val o = ap.getJSONObject(i)
            val id = o.optString("id")
            if (id.isBlank() || !store.claimNotify("conn:$id")) continue
            if (!post(ctx, "conn", "", id, "AI asks for your OK", "${o.optString("connector")} wants to run ${o.optString("tool")}")) store.unclaimNotify("conn:$id")
        }
    }

    suspend fun decide(store: Store, kind: String, code: String, id: String, approve: Boolean, block: Boolean = false) {
        val user = store.getUser() ?: return
        if (kind == "join") {
            val s = store.bgSessions().firstOrNull { it.code == code } ?: return
            Api.call(if (approve) "approveDevice" else "denyDevice", mapOf("targetId" to id, "block" to block), session = s, user = user)
        } else if (kind == "pc") {
            Api.call("pcAskAnswer", mapOf("id" to id, "yes" to approve, "note" to ""), user = user)
        } else {
            Api.call("connectorDecide", mapOf("id" to id, "approve" to approve), user = user)
        }
    }

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<RequestWatcher>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("requests", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

class RequestWatcher(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val store = Api.store ?: Store(applicationContext).also { Api.store = it }
        Notifier.check(applicationContext, store)
        return Result.success()
    }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val store = Api.store ?: Store(context.applicationContext).also { Api.store = it }
        val id = intent.getStringExtra("id") ?: ""
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Notifier.decide(store, intent.getStringExtra("kind") ?: "join", intent.getStringExtra("code") ?: "", id, intent.action == "approve", intent.action == "block")
            } catch (_: Exception) {
            }
            Notifier.cancel(context, id)
            pending.finish()
        }
    }
}

/** A small box over whatever is on screen: Approve or Deny, nothing else opens. */
class ApproveActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Api.store ?: Store(applicationContext).also { Api.store = it }
        val kind = intent.getStringExtra("kind") ?: "join"
        val code = intent.getStringExtra("code") ?: ""
        val id = intent.getStringExtra("id") ?: ""
        val text = intent.getStringExtra("text") ?: ""
        setContent {
            FileLinkTheme(store.theme()) {
                val scope = rememberCoroutineScope()
                fun answer(ok: Boolean, block: Boolean = false) {
                    scope.launch(Dispatchers.IO) {
                        try { Notifier.decide(store, kind, code, id, ok, block) } catch (_: Exception) { }
                        Notifier.cancel(applicationContext, id)
                        launch(Dispatchers.Main) { finish() }
                    }
                }
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text(when (kind) { "join" -> "Join request"; "pc" -> "A PC asks you"; else -> "AI asks for your OK" }) },
                    text = { Text(text) },
                    confirmButton = { TextButton(onClick = { answer(true) }) { Text(if (kind == "join") "Approve" else "Allow") } },
                    dismissButton = {
                        Row {
                            TextButton(onClick = { answer(false) }) { Text("Deny") }
                            if (kind == "join") TextButton(onClick = { answer(false, true) }) { Text("Block", color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
                        }
                    },
                )
            }
        }
    }
}


/** The only poller: checks for requests every 15 seconds, also in the background, and notifies each request once. */
class WatchService : android.app.Service() {
    private var scope: CoroutineScope? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifier.ensureChannel(this)
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("watch", "Watching for requests", NotificationManager.IMPORTANCE_MIN))
        }
        val n = NotificationCompat.Builder(this, "watch")
            .setSmallIcon(R.drawable.ic_stat)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher))
            .setColor(0xFF1F6FEB.toInt())
            .setContentTitle("FileLink is connected")
            .setContentText("Watching for join requests")
            .setPriority(NotificationCompat.PRIORITY_MIN).setOngoing(true).build()
        startForeground(1, n)
        if (scope == null) {
            val store = Api.store ?: Store(applicationContext).also { Api.store = it }
            scope = CoroutineScope(Dispatchers.IO).also { sc ->
                sc.launch {
                    while (true) {
                        if (store.getUser() == null) { stopSelf(); break }
                        Notifier.check(applicationContext, store)
                        kotlinx.coroutines.delay(15_000)
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() { scope?.coroutineContext?.get(kotlinx.coroutines.Job)?.cancel(); scope = null; super.onDestroy() }

    companion object {
        fun start(ctx: Context) { try { ContextCompat.startForegroundService(ctx, Intent(ctx, WatchService::class.java)) } catch (_: Exception) { } }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WatchService::class.java)) }
    }
}


/** Foreground only while something is sending or receiving: one notification with progress, size and speed. */
class TransferService : android.app.Service() {
    private var job: kotlinx.coroutines.Job? = null
    override fun onBind(intent: Intent?) = null

    private fun channel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("transfers", "File transfers", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    }

    private fun base(title: String, text: String) = NotificationCompat.Builder(this, "transfers")
        .setSmallIcon(R.drawable.ic_stat)
        .setLargeIcon(android.graphics.BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher))
        .setColor(0xFF1F6FEB.toInt())
        .setContentTitle(title).setContentText(text)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    private fun progress(live: List<TransferJob>): android.app.Notification {
        val one = live.size == 1
        val bytes = live.sumOf { it.bytes }; val total = live.sumOf { it.total }; val speed = live.sumOf { it.speed }
        val pct = if (total > 0) (bytes * 100 / total).toInt().coerceIn(0, 100) else 0
        val title = if (one) "${if (live[0].kind == "send") "Sending" else "Downloading"} ${live[0].name}" else "${live.size} transfers running"
        val size = if (total > 0) "${fmtSize(bytes)} / ${fmtSize(total)}" else fmtSize(bytes)
        val text = (if (total > 0) "$pct% · " else "") + size + (if (speed > 0) " · ${fmtSize(speed)}/s" else "")
        return base(title, text).setProgress(100, pct, total <= 0).setOngoing(true).setOnlyAlertOnce(true).setPriority(NotificationCompat.PRIORITY_LOW).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel()
        startForeground(7, progress(Transfers.jobs.filter { it.live }.ifEmpty { listOf(TransferJob("file", "receive", "")) }))
        if (job == null) {
            val seen = Transfers.jobs.filter { !it.live }.map { it.id }.toMutableSet()
            val nm = NotificationManagerCompat.from(this)
            job = CoroutineScope(Dispatchers.Main).launch {
                while (true) {
                    Transfers.jobs.filter { !it.live && seen.add(it.id) }.forEach { j ->
                        if (j.status == "done" && Notifier.canPost(this@TransferService)) {
                            runCatching { nm.notify(j.id.hashCode(), base(if (j.kind == "send") "Sent ${j.name}" else "Downloaded ${j.name}", fmtSize(if (j.total > 0) j.total else j.bytes)).setAutoCancel(true).build()) }
                        } else if (j.status == "failed" && !j.note.contains("ancel", true) && Notifier.canPost(this@TransferService)) {
                            runCatching { nm.notify(j.id.hashCode(), base("${j.name} failed", j.note).setAutoCancel(true).build()) }
                        }
                    }
                    val live = Transfers.jobs.filter { it.live }
                    if (live.isEmpty()) break
                    if (Notifier.canPost(this@TransferService)) runCatching { nm.notify(7, progress(live)) }
                    kotlinx.coroutines.delay(1000)
                }
                stopForeground(true); stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { job?.cancel(); job = null; super.onDestroy() }

    companion object {
        fun start(ctx: Context) { try { ContextCompat.startForegroundService(ctx, Intent(ctx, TransferService::class.java)) } catch (_: Exception) { } }
    }
}
