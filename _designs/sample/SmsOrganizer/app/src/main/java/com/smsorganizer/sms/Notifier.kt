package com.smsorganizer.sms

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.smsorganizer.MainActivity
import com.smsorganizer.data.MessageEntity
import com.smsorganizer.data.ReminderEntity
import com.smsorganizer.logic.Category
import com.smsorganizer.logic.Classifier

object Notifier {
    private const val CH_MESSAGES = "messages"
    private const val CH_OTP = "otp"
    private const val CH_REMINDERS = "reminders"
    const val CH_RELAY = "relay"

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RELAY, "Web sending", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_OTP, "OTP codes", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openIntent(ctx: Context, address: String?, requestCode: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (address != null) putExtra(MainActivity.EXTRA_ADDRESS, address)
        }
        return PendingIntent.getActivity(
            ctx, requestCode, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun notifyMessage(ctx: Context, m: MessageEntity) {
        if (m.blocked) return
        val isOtp = m.category == Category.OTP.name && m.otp != null
        val b = NotificationCompat.Builder(ctx, if (isOtp) CH_OTP else CH_MESSAGES)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(Classifier.senderName(m.address))
            .setContentText(m.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(m.body))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openIntent(ctx, m.address, m.address.hashCode()))

        if (isOtp) {
            val copy = Intent(ctx, CopyOtpReceiver::class.java).putExtra(CopyOtpReceiver.EXTRA_OTP, m.otp)
            val pi = PendingIntent.getBroadcast(
                ctx, m.address.hashCode() + 1, copy, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            b.addAction(0, "Copy ${m.otp}", pi)
        }
        runCatching { NotificationManagerCompat.from(ctx).notify(m.address.hashCode(), b.build()) }
    }

    fun notifyReminder(ctx: Context, r: ReminderEntity) {
        val n = NotificationCompat.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Reminder")
            .setContentText(r.title)
            .setAutoCancel(true)
            .setContentIntent(openIntent(ctx, null, 7000 + r.id.toInt()))
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(10_000 + r.id.toInt(), n) }
    }
}
