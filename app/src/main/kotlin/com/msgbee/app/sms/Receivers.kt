package com.msgbee.app.sms

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import android.provider.Telephony
import android.telephony.SmsManager
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.msgbee.app.bee
import com.msgbee.app.link.LinkService
import com.msgbee.core.Sender
import com.msgbee.core.Sms
import com.msgbee.core.link.SendStatus

/** Only delivered to the default SMS app, which is then responsible for saving the message. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val address = parts.firstOrNull()?.originatingAddress ?: return
        val body = parts.joinToString("") { it.messageBody.orEmpty() }
        val time = System.currentTimeMillis()
        val subscription = intent.getIntExtra("subscription", -1)
        val app = context.bee
        val pending = goAsync()
        Thread {
            try {
                val id = app.repository.sms.insert(address, body, time, incoming = true, subscription)
                val name = app.repository.sms.contactName(address)
                val item = app.repository.analyze(
                    Sms(id, address, body, time, read = false, knownContact = name != null, subscriptionId = subscription),
                )
                if (Sender.parse(address).key !in app.prefs.blocked) {
                    Notifications.message(context, item, name, app.prefs.hideOtpOnLockScreen)
                    LinkService.publish(item)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/** The default SMS app receives the WAP push for every incoming picture message. */
class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val type = intent.type
        if (type != "application/vnd.wap.mms-message") return
        val pdu = intent.getByteArrayExtra("data") ?: return
        MmsDownloader.download(context, pdu)
    }
}

/** "Reply with message" from the incoming call screen. */
class RespondService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val to = intent?.data?.schemeSpecificPart
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (!to.isNullOrBlank() && !text.isNullOrBlank()) bee.messenger.send(to, text)
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

class SendStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val lastPart = intent.getIntExtra("part", 0) == intent.getIntExtra("parts", 1) - 1
        val messenger = context.bee.messenger
        when (intent.action) {
            SENT -> if (resultCode != Activity.RESULT_OK) {
                val reason = when (resultCode) {
                    SmsManager.RESULT_ERROR_NO_SERVICE -> "No mobile service"
                    SmsManager.RESULT_ERROR_RADIO_OFF -> "Aeroplane mode or radio off"
                    else -> "The network refused it"
                }
                messenger.report(id, SendStatus.FAILED, reason)
            } else if (lastPart) messenger.report(id, SendStatus.SENT)
            DELIVERED -> if (resultCode == Activity.RESULT_OK && lastPart) messenger.report(id, SendStatus.DELIVERED)
        }
    }

    companion object {
        const val SENT = "com.msgbee.app.SENT"
        const val DELIVERED = "com.msgbee.app.DELIVERED"
    }
}

/** The buttons on a message notification. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val address = intent.getStringExtra("address") ?: return
        val notification = intent.getIntExtra("notification", 0)
        when (intent.action) {
            COPY -> {
                val clip = ClipData.newPlainText("Verification code", intent.getStringExtra("otp"))
                // Keeps the code out of clipboard previews.
                if (Build.VERSION.SDK_INT >= 33) {
                    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                }
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
            }
            REPLY -> RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_TEXT)?.toString()
                ?.takeIf { it.isNotBlank() }?.let { context.bee.messenger.send(address, it) }
        }
        context.bee.repository.markRead(address)
        NotificationManagerCompat.from(context).cancel(notification)
    }

    companion object {
        const val COPY = "com.msgbee.app.COPY"
        const val REPLY = "com.msgbee.app.REPLY"
        const val READ = "com.msgbee.app.READ"
        const val REPLY_TEXT = "reply"
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = context.bee.messenger.dispatch()
}

/** Re-arms scheduled messages and the web link after a reboot or update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.bee.messenger.dispatch()
        if (context.bee.prefs.linkSession != null) LinkService.start(context)
    }
}
