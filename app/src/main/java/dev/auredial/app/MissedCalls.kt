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
import java.util.concurrent.Executors

private const val MISSED_CHANNEL = "missed_calls"
private const val MISSED_ID = 73
internal const val MISSED_ACTIVITY = "dev.auredial.app.MissedCallsEntry"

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
        val pending = goAsync()
        worker.execute {
            try {
                update(context, count, number)
            } finally {
                pending.finish()
            }
        }
    }

    private fun update(context: Context, count: Int, number: String?) {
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

        val open = Intent().setClassName(context, MISSED_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val immutable = PendingIntent.FLAG_IMMUTABLE
        val notification = Notification.Builder(context, MISSED_CHANNEL)
            .setSmallIcon(R.drawable.aure_miss)
            .setContentTitle(context.getString(if (count == 1) R.string.missed_call else R.string.missed_notification_channel))
            .setContentText(text)
            .setNumber(count)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, MISSED_ID, open, immutable))
            .setDeleteIntent(PendingIntent.getBroadcast(context, MISSED_ID,
                Intent(context, DismissMissedCallsReceiver::class.java), immutable))
        if (Build.VERSION.SDK_INT >= 31) notification.setCategory(Notification.CATEGORY_MISSED_CALL)
        manager.notify(MISSED_ID, notification.build())
    }
}

class DismissMissedCallsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = acknowledgeMissedCalls(context)
}

@SuppressLint("MissingPermission") // The default dialer can acknowledge missed calls through Telecom.
internal fun acknowledgeMissedCalls(context: Context) {
    if (context.isDialer()) {
        try {
            context.getSystemService(TelecomManager::class.java).cancelMissedCallsNotification()
        } catch (_: SecurityException) {
            // The dialer role may have changed since the notification was posted.
        }
    }
}
