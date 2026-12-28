package com.msgbee.app.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import com.msgbee.app.data.Prefs
import com.msgbee.app.data.SmsStore
import com.msgbee.app.link.LinkService
import com.msgbee.core.link.OutboxItem
import com.msgbee.core.link.SendStatus
import java.util.UUID

/** Everything that leaves the phone goes through the outbox, immediate or scheduled. */
class Messenger(private val context: Context, private val prefs: Prefs) {
    private val store = SmsStore(context)

    fun send(to: String, body: String, sendAt: Long = 0, subscriptionId: Int = -1): OutboxItem {
        val now = System.currentTimeMillis()
        val item = prefs.outbox.submit(UUID.randomUUID().toString(), to, body, sendAt, now, fromWeb = false, subscriptionId = subscriptionId)
        dispatch()
        return item
    }

    /** Sends whatever is due and sets the alarm for the next scheduled item. */
    fun dispatch() {
        for (item in prefs.outbox.takeDue(System.currentTimeMillis())) {
            LinkService.publish(item)
            runCatching { transmit(item) }.onFailure { report(item.id, SendStatus.FAILED, it.message ?: "Could not send") }
        }
        arm()
    }

    fun cancel(id: String) {
        prefs.outbox.cancel(id)?.let(LinkService::publish)
        arm()
    }

    fun report(id: String, status: SendStatus, error: String? = null) {
        prefs.outbox.update(id, status, error)?.let(LinkService::publish)
    }

    @Suppress("DEPRECATION")
    private fun transmit(item: OutboxItem) {
        val base = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        val manager = if (item.subscriptionId >= 0 && Build.VERSION.SDK_INT >= 31) base.createForSubscriptionId(item.subscriptionId) else base
        val parts = manager.divideMessage(item.body)
        val sent = ArrayList<PendingIntent>()
        val delivered = ArrayList<PendingIntent>()
        parts.indices.forEach { part ->
            sent += status(SendStatusReceiver.SENT, item.id, part, parts.size)
            delivered += status(SendStatusReceiver.DELIVERED, item.id, part, parts.size)
        }
        manager.sendMultipartTextMessage(item.to, null, parts, sent, delivered)
        store.insert(item.to, item.body, System.currentTimeMillis(), incoming = false, subscriptionId = item.subscriptionId)
    }

    private fun status(action: String, id: String, part: Int, parts: Int): PendingIntent {
        val intent = Intent(context, SendStatusReceiver::class.java).setAction(action)
            .setData(Uri.parse("msgbee://status/$id/$part/$action"))
            .putExtra("id", id).putExtra("part", part).putExtra("parts", parts)
        // Mutable so the telephony stack can attach delivery details; the target is explicit.
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, intent, mutable or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun arm() {
        val next = prefs.outbox.nextDueAt() ?: return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 1, Intent(context, ScheduleReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
        }
    }
}
