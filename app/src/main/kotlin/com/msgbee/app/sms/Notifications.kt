package com.msgbee.app.sms

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.msgbee.app.R
import com.msgbee.app.ui.MainActivity
import com.msgbee.core.Analyzed
import com.msgbee.core.Category
import com.msgbee.core.Money

object Notifications {
    private const val PERSONAL = "personal"
    private const val IMPORTANT = "important"
    private const val QUIET = "quiet"
    const val LINK = "link"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(PERSONAL, "Personal messages", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(IMPORTANT, "OTPs, money and travel", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(QUIET, "Promotions and updates", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(LINK, "Linked browser", NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    private fun open(context: Context, address: String?, request: Int) = PendingIntent.getActivity(
        context, request, Intent(context, MainActivity::class.java).putExtra("address", address),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @SuppressLint("MissingPermission") // checked with areNotificationsEnabled
    fun message(context: Context, item: Analyzed, contactName: String?, hideOtp: Boolean) {
        val manager = NotificationManagerCompat.from(context)
        val a = item.analysis
        if (a.category == Category.SPAM || !manager.areNotificationsEnabled()) return
        val address = item.sms.address
        val id = address.hashCode()
        val title = contactName ?: address
        val channel = when (a.category) {
            Category.PERSONAL -> PERSONAL
            Category.OTP, Category.TRANSACTIONS, Category.ORDERS -> IMPORTANT
            else -> QUIET
        }
        val text = when {
            a.otp != null -> "Code ${a.otp}  •  ${item.sms.body}"
            a.transaction != null -> "${Money.format(a.transaction!!.amount)} ${a.transaction!!.direction.name.lowercase()}ed  •  ${item.sms.body}"
            else -> item.sms.body
        }
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_bee)
            .setColor(0xFFF5A800.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(context, address, id))
            .setAutoCancel(true)

        fun action(name: String) = Intent(context, ActionReceiver::class.java).setAction(name)
            .setData(Uri.parse("msgbee://action/$id/$name")).putExtra("address", address).putExtra("notification", id)
        fun broadcast(intent: Intent, mutable: Boolean = false) = PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
        )

        if (a.otp != null) {
            builder.addAction(0, "Copy ${a.otp}", broadcast(action(ActionReceiver.COPY).putExtra("otp", a.otp)))
            if (hideOtp) {
                builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(
                    NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_stat_bee)
                        .setContentTitle(title).setContentText("Verification code").build(),
                )
            }
        } else if (a.category == Category.PERSONAL) {
            val input = RemoteInput.Builder(ActionReceiver.REPLY_TEXT).setLabel("Reply").build()
            builder.addAction(
                NotificationCompat.Action.Builder(0, "Reply", broadcast(action(ActionReceiver.REPLY), mutable = true))
                    .addRemoteInput(input).build(),
            )
        }
        builder.addAction(0, "Mark read", broadcast(action(ActionReceiver.READ)))
        manager.notify(id, builder.build())
    }

    @SuppressLint("MissingPermission")
    fun mmsFailed(context: Context, location: String) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        manager.notify(
            7,
            NotificationCompat.Builder(context, IMPORTANT).setSmallIcon(R.drawable.ic_stat_bee)
                .setContentTitle("Picture message could not be downloaded")
                .setContentText(if (location.isBlank()) "Try again in a bit." else "The sender's carrier did not answer. Try again in a bit.")
                .setContentIntent(open(context, null, 7)).setAutoCancel(true).build(),
        )
    }
}
