package com.smsorganizer.data

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import com.smsorganizer.logic.Category
import com.smsorganizer.logic.Classifier
import com.smsorganizer.logic.Extractor
import com.smsorganizer.logic.SpamFilter
import com.smsorganizer.relay.SmsStatusReceiver
import com.smsorganizer.reminders.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SmsRepository(private val context: Context) {
    private val db = AppDatabase.get(context)
    val messages = db.messages()
    val rules = db.blockRules()
    val reminders = db.reminders()

    // ---------- Building rows ----------

    private suspend fun build(
        providerId: Long, address: String, body: String, date: Long, outgoing: Boolean, read: Boolean,
        senders: List<String>, keywords: List<String>
    ): MessageEntity {
        val category = if (outgoing) {
            messages.lastIncomingCategory(address) ?: Category.PERSONAL.name
        } else {
            Classifier.classify(address, body).name
        }
        val card = if (outgoing) null else Extractor.card(address, body)
        val blocked = !outgoing && (category == Category.SPAM.name ||
                SpamFilter.isBlocked(address, body, senders, keywords))
        return MessageEntity(
            providerId = providerId, address = address, body = body, date = date,
            outgoing = outgoing, read = read, category = category, blocked = blocked,
            cardType = card?.type?.name ?: "NONE", cardTitle = card?.title, amount = card?.amount,
            dueAt = card?.dueAt, ref = card?.ref,
            otp = if (outgoing) null else Extractor.otp(body)
        )
    }

    private suspend fun ruleLists(): Pair<List<String>, List<String>> {
        val r = rules.all()
        return r.filter { !it.isKeyword }.map { it.value } to r.filter { it.isKeyword }.map { it.value }
    }

    // ---------- Reading the system SMS database ----------

    /** Imports messages newer than what we already have and returns the new incoming ones. Call after READ_SMS is granted. */
    suspend fun sync(): List<MessageEntity> = withContext(Dispatchers.IO) {
        val since = messages.latestDate()
        val (senders, keywords) = ruleLists()
        val cursor = context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE,
                Telephony.Sms.TYPE, Telephony.Sms.READ),
            if (since > 0) "${Telephony.Sms.DATE} > ?" else null,
            if (since > 0) arrayOf(since.toString()) else null,
            "${Telephony.Sms.DATE} ASC"
        ) ?: return@withContext emptyList<MessageEntity>()

        val batch = ArrayList<MessageEntity>(500)
        val fresh = ArrayList<MessageEntity>()   // newly arrived incoming messages (not the first full import)
        cursor.use { c ->
            while (c.moveToNext()) {
                val type = c.getInt(4)
                // Only inbox (1) and sent (2); skip drafts/outbox/failed.
                if (type != Telephony.Sms.MESSAGE_TYPE_INBOX && type != Telephony.Sms.MESSAGE_TYPE_SENT) continue
                val address = c.getString(1) ?: continue
                val e = build(
                    c.getLong(0), address, c.getString(2).orEmpty(), c.getLong(3),
                    type == Telephony.Sms.MESSAGE_TYPE_SENT, c.getInt(5) == 1, senders, keywords
                )
                batch += e
                if (since > 0 && !e.outgoing) fresh += e
                if (batch.size >= 500) { messages.insertAll(batch); batch.clear() }
            }
        }
        if (batch.isNotEmpty()) messages.insertAll(batch)
        scheduleBillReminders()
        fresh
    }

    // ---------- Receiving (when we are the default SMS app) ----------

    suspend fun onIncoming(address: String, body: String, date: Long): MessageEntity = withContext(Dispatchers.IO) {
        val providerId = runCatching {
            val v = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, date)
                put(Telephony.Sms.READ, 0)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            }
            context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, v)?.lastPathSegment?.toLong()
        }.getOrNull() ?: -date

        val (senders, keywords) = ruleLists()
        val entity = build(providerId, address, body, date, false, false, senders, keywords)
        val id = messages.insert(entity)
        scheduleBillReminders()
        entity.copy(id = id)
    }

    // ---------- Sending ----------

    /** [relayId] is set for messages sent from the web: the system's sent/delivered callbacks are then reported back. */
    suspend fun send(address: String, text: String, relayId: String? = null) = withContext(Dispatchers.IO) {
        val sms = context.getSystemService(SmsManager::class.java)
        val parts = sms.divideMessage(text)
        if (relayId == null) {
            sms.sendMultipartTextMessage(address, null, parts, null, null)
        } else {
            SmsStatusReceiver.track(relayId, parts.size)
            val sent = ArrayList<PendingIntent>()
            val delivered = ArrayList<PendingIntent>()
            for (i in parts.indices) {
                sent += statusIntent(SmsStatusReceiver.ACTION_SENT, relayId, i)
                delivered += statusIntent(SmsStatusReceiver.ACTION_DELIVERED, relayId, i)
            }
            sms.sendMultipartTextMessage(address, null, parts, sent, delivered)
        }

        val now = System.currentTimeMillis()
        val providerId = runCatching {
            val v = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, text)
                put(Telephony.Sms.DATE, now)
                put(Telephony.Sms.READ, 1)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
            }
            context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, v)?.lastPathSegment?.toLong()
        }.getOrNull() ?: -now
        messages.insert(build(providerId, address, text, now, true, true, emptyList(), emptyList()))
    }

    private fun statusIntent(action: String, relayId: String, part: Int): PendingIntent {
        val i = Intent(context, SmsStatusReceiver::class.java).setAction(action).putExtra(SmsStatusReceiver.EXTRA_ID, relayId)
        val requestCode = (relayId.hashCode() * 31 + part) * 2 + if (action == SmsStatusReceiver.ACTION_SENT) 0 else 1
        return PendingIntent.getBroadcast(context, requestCode, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    // ---------- Block rules ----------

    suspend fun addBlockRule(isKeyword: Boolean, value: String) {
        if (value.isBlank()) return
        rules.insert(BlockRuleEntity(isKeyword = isKeyword, value = value.trim()))
        reapplyBlocks()
    }

    suspend fun removeBlockRule(r: BlockRuleEntity) {
        rules.delete(r)
        reapplyBlocks()
    }

    /** Re-evaluate every incoming message against current rules (cheap enough for personal-scale inboxes). */
    suspend fun reapplyBlocks() = withContext(Dispatchers.IO) {
        val (senders, keywords) = ruleLists()
        messages.all().filter { !it.outgoing }.forEach { m ->
            val shouldBlock = m.category == Category.SPAM.name ||
                    SpamFilter.isBlocked(m.address, m.body, senders, keywords)
            if (shouldBlock != m.blocked) messages.setBlocked(m.id, shouldBlock)
        }
    }

    suspend fun blockSender(address: String) = addBlockRule(false, address)

    suspend fun markNotSpam(m: MessageEntity) = withContext(Dispatchers.IO) {
        // Remove sender rule(s) that match, and move the sender back out of Spam.
        rules.all().filter { !it.isKeyword && SpamFilter.senderMatches(m.address, it.value) }
            .forEach { rules.delete(it) }
        messages.recategorizeSender(m.address, Classifier.classify(m.address, "").let {
            if (it == Category.SPAM) Category.UPDATES else it
        }.name)
        reapplyBlocks()
        messages.setBlocked(m.id, false)
    }

    // ---------- Reminders ----------

    /** Auto-create a "pay bill" reminder (9:00 the day before) for each bill card that doesn't have one. */
    suspend fun scheduleBillReminders() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existing = reminders.all() // includes done ones, so we never re-create a reminder
        messages.all().filter { it.cardType == "BILL" && it.dueAt != null && !it.blocked }.forEach { m ->
            val trigger = m.dueAt!! - 15L * 60 * 60 * 1000 // due-day 00:00 minus 15h = 09:00 previous day
            if (trigger > now && existing.none { it.messageId == m.id }) {
                val id = reminders.insert(
                    ReminderEntity(title = "${m.cardTitle}: ₹${"%,.0f".format(m.amount ?: 0.0)} due soon",
                        triggerAt = trigger, messageId = m.id)
                )
                ReminderScheduler.schedule(context, id, trigger)
            }
        }
    }

    suspend fun addReminder(title: String, triggerAt: Long, messageId: Long? = null) {
        val id = reminders.insert(ReminderEntity(title = title, triggerAt = triggerAt, messageId = messageId))
        ReminderScheduler.schedule(context, id, triggerAt)
    }

    suspend fun completeReminder(r: ReminderEntity) {
        reminders.update(r.copy(done = true))
        ReminderScheduler.cancel(context, r.id)
    }

    suspend fun deleteReminder(r: ReminderEntity) {
        reminders.delete(r)
        ReminderScheduler.cancel(context, r.id)
    }
}
