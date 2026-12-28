package com.smsorganizer.sms

import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.provider.Telephony
import android.widget.Toast
import com.smsorganizer.data.SmsRepository
import com.smsorganizer.relay.RelayBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * SMS_DELIVER: we are the default SMS app and must store the message ourselves.
 * SMS_RECEIVED: we are NOT the default app; the system app stores it, we just re-sync shortly after.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (msgs.isEmpty()) return
        val pending = goAsync()
        val repo = SmsRepository(context.applicationContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == Telephony.Sms.Intents.SMS_DELIVER_ACTION) {
                    // Multipart messages arrive as several PDUs; join per sender.
                    msgs.groupBy { it.displayOriginatingAddress ?: it.originatingAddress ?: "Unknown" }
                        .forEach { (address, parts) ->
                            val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
                            val date = parts.first().timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
                            val saved = repo.onIncoming(address, body, date)
                            Notifier.notifyMessage(context, saved)
                            RelayBus.forwardIncoming(context, saved)
                        }
                } else {
                    delay(1500) // let the default app write to the provider
                    repo.sync().forEach { RelayBus.forwardIncoming(context, it) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Required to qualify as default SMS app. MMS is not implemented in this version. */
class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { /* MMS not supported yet */ }
}

/** Required for the default SMS role: "reply with message" from the incoming-call screen. */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val number = intent?.data?.schemeSpecificPart?.substringBefore('?')
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (!number.isNullOrBlank() && !text.isNullOrBlank()) {
            val repo = SmsRepository(applicationContext)
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { repo.send(number, text) }
                stopSelf(startId)
            }
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}

class CopyOtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val otp = intent.getStringExtra(EXTRA_OTP) ?: return
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("OTP", otp))
        Toast.makeText(context, "OTP copied", Toast.LENGTH_SHORT).show()
    }

    companion object { const val EXTRA_OTP = "otp" }
}
