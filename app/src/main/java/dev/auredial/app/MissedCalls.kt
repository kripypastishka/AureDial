package dev.auredial.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.TelecomManager
import java.util.UUID
import java.util.concurrent.Executors

internal const val MISSED_CHANNEL = "missed_calls"
private const val MISSED_ID = 73
internal const val MISSED_ACTIVITY = "dev.auredial.app.MissedCallsEntry"

// A tap on an older summary must not clear a newer missed call during a slow lookup.
@Volatile private var latestMissedEvent: String? = null
private const val EVENT_KEY = "dev.auredial.app.MISSED_EVENT"

class MissedCallsReceiver : BroadcastReceiver() {
    private companion object {
        // Keep contact lookups off the main thread and process cancellations in broadcast order.
        val worker = Executors.newSingleThreadExecutor()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION) return
        val count = intent.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, -1)
        if (count < 0) return
        val number = intent.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER)
        val event = UUID.randomUUID().toString()
        latestMissedEvent = event
        val pending = goAsync()
        worker.execute {
            try {
                update(context, count, number, event)
            } finally {
                pending.finish()
            }
        }
    }

    private fun update(context: Context, count: Int, number: String?, event: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (count == 0 || !context.isDialer()) {
            manager.cancel(MISSED_ID)
            return
        }
        if (!manager.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 33 &&
                !context.hasPermission(Manifest.permission.POST_NOTIFICATIONS))) return

        manager.createNotificationChannel(NotificationChannel(MISSED_CHANNEL,
            context.getString(R.string.missed_notification_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val text = if (count == 1) {
            number?.takeIf { it.isNotBlank() }?.let {
                runCatching { lookupContactIdentity(context, it).name }.getOrNull() ?: it
            } ?: context.getString(R.string.unknown_caller)
        } else context.getString(R.string.missed_count, count)

        if (latestMissedEvent != event || !context.isDialer()) return
        val open = Intent().setClassName(context, MISSED_ACTIVITY)
            .setIdentifier(event)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val immutable = PendingIntent.FLAG_IMMUTABLE
        val notification = Notification.Builder(context, MISSED_CHANNEL)
            .setSmallIcon(R.drawable.aure_miss)
            .setContentTitle(context.getString(if (count == 1) R.string.missed_call else R.string.missed_notification_channel))
            .setContentText(text)
            .setNumber(count)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addExtras(android.os.Bundle().apply { putString(EVENT_KEY, event) })
            .setContentIntent(PendingIntent.getActivity(context, MISSED_ID, open, immutable))
            .setDeleteIntent(PendingIntent.getBroadcast(context, MISSED_ID,
                Intent(context, DismissMissedCallsReceiver::class.java).setIdentifier(event), immutable))
        if (Build.VERSION.SDK_INT >= 31) notification.setCategory(Notification.CATEGORY_MISSED_CALL)
        manager.notify(MISSED_ID, notification.build())
    }
}

class DismissMissedCallsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = intent.identifier ?: return
        if (latestMissedEvent == null || latestMissedEvent == event) acknowledgeMissedCalls(context)
    }
}

internal fun acknowledgeVisibleMissedCalls(context: Context, event: String) {
    val notifications = context.getSystemService(NotificationManager::class.java)
    val current = notifications.activeNotifications.firstOrNull { it.id == MISSED_ID } ?: return
    if (current.notification.extras.getString(EVENT_KEY) != event) return
    if (latestMissedEvent != null && latestMissedEvent != event) return
    if (acknowledgeMissedCalls(context)) notifications.cancel(MISSED_ID)
}

@SuppressLint("MissingPermission") // The default dialer can acknowledge missed calls through Telecom.
private fun acknowledgeMissedCalls(context: Context): Boolean {
    if (context.isDialer()) {
        try {
            context.getSystemService(TelecomManager::class.java).cancelMissedCallsNotification()
            return true
        } catch (_: SecurityException) {
            // The dialer role may have changed since the notification was posted.
        }
    }
    return false
}
