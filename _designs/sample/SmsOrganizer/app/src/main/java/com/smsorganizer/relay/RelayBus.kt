package com.smsorganizer.relay

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.smsorganizer.data.MessageEntity
import com.smsorganizer.logic.Category
import okhttp3.WebSocket
import org.json.JSONObject

/** Lets the rest of the app talk to the live server connection (if there is one). */
object RelayBus {
    @Volatile var socket: WebSocket? = null

    private fun send(json: JSONObject): Boolean = socket?.send(json.toString()) ?: false

    fun reportDelivery(id: String, state: String, error: String? = null) {
        send(JSONObject().apply {
            put("type", "delivery"); put("id", id); put("state", state)
            if (error != null) put("error", error)
        })
    }

    /**
     * Pushes a received message to the web inbox. Opt-in: the user picks "off", "personal only" or "everything".
     * Spam and blocked messages are never forwarded. If the phone is offline from the server, the message is
     * simply not forwarded (it stays on the phone).
     */
    fun forwardIncoming(ctx: Context, m: MessageEntity) {
        if (m.outgoing || m.blocked || m.category == Category.SPAM.name) return
        when (RelaySettings.forwardMode(ctx)) {
            RelaySettings.FORWARD_OFF -> return
            RelaySettings.FORWARD_PERSONAL -> if (m.category != Category.PERSONAL.name) return
        }
        send(JSONObject().apply {
            put("type", "incoming")
            put("key", "${m.providerId}:${m.date}")
            put("from", m.address)
            put("body", m.body)
            put("ts", m.date)
        })
    }
}

/**
 * Receives the system's "sent" and "delivered" callbacks for messages that were sent from the web,
 * and reports them to the server. Multi-part messages report once every part has reached that stage.
 */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val ok = resultCode == Activity.RESULT_OK
        when (intent.action) {
            ACTION_SENT -> {
                if (!ok) {
                    forget(id)
                    RelayBus.reportDelivery(id, "failed", errorText(resultCode))
                } else if (partDone(id, SENT)) {
                    RelayBus.reportDelivery(id, "sent")
                }
            }
            ACTION_DELIVERED -> if (ok && partDone(id, DELIVERED)) {
                RelayBus.reportDelivery(id, "delivered")
                forget(id)
            }
        }
    }

    companion object {
        const val ACTION_SENT = "com.smsorganizer.SMS_SENT"
        const val ACTION_DELIVERED = "com.smsorganizer.SMS_DELIVERED"
        const val EXTRA_ID = "relayId"
        private const val SENT = 0
        private const val DELIVERED = 1

        // id -> [partsLeftToSend, partsLeftToDeliver]; bounded so an undelivered message can't leak memory.
        private val remaining: MutableMap<String, IntArray> =
            java.util.Collections.synchronizedMap(object : LinkedHashMap<String, IntArray>() {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, IntArray>?) = size > 100
            })

        fun track(id: String, parts: Int) { remaining[id] = intArrayOf(parts, parts) }
        private fun forget(id: String) { remaining.remove(id) }

        /** Marks one part done for [stage]; true when that was the last part. */
        private fun partDone(id: String, stage: Int): Boolean {
            val r = remaining[id] ?: return stage == SENT   // unknown id (app restarted): still report single sends
            synchronized(r) { r[stage] = r[stage] - 1; return r[stage] <= 0 }
        }

        private fun errorText(code: Int) = when (code) {
            SmsManager.RESULT_ERROR_RADIO_OFF -> "Radio off (airplane mode?)"
            SmsManager.RESULT_ERROR_NO_SERVICE -> "No mobile service"
            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "Carrier sending limit reached"
            SmsManager.RESULT_ERROR_NULL_PDU -> "Invalid message"
            SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED,
            SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED -> "Short codes are blocked"
            else -> "Send failed (code $code)"
        }
    }
}
