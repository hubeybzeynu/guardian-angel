package com.filelink.app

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
                description = "Someone asks to join your room, or an AI asks for your OK"
            })
        }
    }

    fun canPost(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun extras(i: Intent, kind: String, code: String, id: String, text: String): Intent =
        i.putExtra("kind", kind).putExtra("code", code).putExtra("id", id).putExtra("text", text)

    fun post(ctx: Context, kind: String, code: String, id: String, title: String, text: String) {
        if (!canPost(ctx)) return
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
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).setContentIntent(box)
            .addAction(0, if (kind == "join") "Approve" else "Allow", act("approve", 1))
            .addAction(0, if (kind == "join") "Deny" else "Deny", act("deny", 2))
        try { NotificationManagerCompat.from(ctx).notify(n, b.build()) } catch (_: SecurityException) { }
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
                if (id.isBlank() || store.wasNotified("join:$id")) continue
                store.markNotified("join:$id")
                val what = listOfNotNull(o.optString("name").ifBlank { null }, o.optString("platform").ifBlank { null }).joinToString(" · ")
                post(ctx, "join", s.code, id, "Join request · ${s.name}", "$what wants to join ${s.name}")
            }
        }
        val ap = runCatching { Api.call("connectorApprovals", user = user, readTimeoutMs = 20_000).optJSONArray("approvals") }.getOrNull()
        if (ap != null) for (i in 0 until ap.length()) {
            val o = ap.getJSONObject(i)
            val id = o.optString("id")
            if (id.isBlank() || store.wasNotified("conn:$id")) continue
            store.markNotified("conn:$id")
            post(ctx, "conn", "", id, "AI asks for your OK", "${o.optString("connector")} wants to run ${o.optString("tool")}")
        }
    }

    suspend fun decide(store: Store, kind: String, code: String, id: String, approve: Boolean) {
        val user = store.getUser() ?: return
        if (kind == "join") {
            val s = store.bgSessions().firstOrNull { it.code == code } ?: return
            Api.call(if (approve) "approveDevice" else "denyDevice", mapOf("targetId" to id), session = s, user = user)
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
                Notifier.decide(store, intent.getStringExtra("kind") ?: "join", intent.getStringExtra("code") ?: "", id, intent.action == "approve")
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
                fun answer(ok: Boolean) {
                    scope.launch(Dispatchers.IO) {
                        try { Notifier.decide(store, kind, code, id, ok) } catch (_: Exception) { }
                        Notifier.cancel(applicationContext, id)
                        launch(Dispatchers.Main) { finish() }
                    }
                }
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text(if (kind == "join") "Join request" else "AI asks for your OK") },
                    text = { Text(text) },
                    confirmButton = { TextButton(onClick = { answer(true) }) { Text(if (kind == "join") "Approve" else "Allow") } },
                    dismissButton = { TextButton(onClick = { answer(false) }) { Text("Deny") } },
                )
            }
        }
    }
}
