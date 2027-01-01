package com.personal.invoicekeeper

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object Notifier {
    private const val CHANNEL = "receipts"

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, Texts.channelName, NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = Texts.channelDescription
                    }
                )
            }
        }
    }

    /** Tapping opens the Receipts tab (or [intent] when given, e.g. the exported zip). */
    fun notify(ctx: Context, tag: String, title: String, text: String, intent: Intent? = null) {
        ensureChannel(ctx)
        val tap = intent ?: Intent(ctx, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, Tab.RECEIPTS.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            ctx, tag.hashCode(), tap,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(tag, 1, n)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS denied (Android 13+): the list still shows the state
        }
    }
}
