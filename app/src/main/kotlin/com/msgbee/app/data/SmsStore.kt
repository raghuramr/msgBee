package com.msgbee.app.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony
import com.msgbee.core.Sms
import java.util.concurrent.ConcurrentHashMap

/** Messages stay in Android's own SMS database, so switching apps never loses anything. */
class SmsStore(private val context: Context) {
    private val names = ConcurrentHashMap<String, String>()

    fun hasPermission(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun contactName(address: String): String? {
        if (address.isBlank() || !hasPermission(Manifest.permission.READ_CONTACTS)) return null
        names[address]?.let { return it.ifEmpty { null } }
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        names[address] = name.orEmpty()
        return name
    }

    fun recent(limit: Int): List<Sms> {
        if (!hasPermission(Manifest.permission.READ_SMS)) return emptyList()
        val columns = arrayOf("_id", "address", "body", "date", "type", "read", "sub_id")
        val result = ArrayList<Sms>()
        context.contentResolver.query(Telephony.Sms.CONTENT_URI, columns, null, null, "date DESC")?.use { c ->
            while (result.size < limit && c.moveToNext()) {
                val type = c.getInt(4)
                if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue
                val address = c.getString(1) ?: continue
                val id = c.getLong(0)
                result += Sms(
                    id, address, c.getString(2).orEmpty(), c.getLong(3),
                    incoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX, read = c.getInt(5) == 1,
                    knownContact = contactName(address) != null, subscriptionId = c.getInt(6),
                    attachmentPath = attachments[id],
                )
            }
        }
        return result
    }

    /** Inserts an MMS as a regular SMS row plus a sidecar entry for its attachment path. */
    fun insertMms(address: String, body: String, timestamp: Long, incoming: Boolean, attachmentPath: String?): Long {
        val id = insert(address, body, timestamp, incoming)
        if (id > 0 && attachmentPath != null) attachments[id] = attachmentPath
        return id
    }

    private val attachments = java.util.concurrent.ConcurrentHashMap<Long, String>()

    fun attachmentFor(id: Long): String? = attachments[id]

    fun insert(address: String, body: String, timestamp: Long, incoming: Boolean, subscriptionId: Int = -1): Long {
        val values = ContentValues().apply {
            put("address", address)
            put("body", body)
            put("date", timestamp)
            put("read", if (incoming) 0 else 1)
            put("seen", if (incoming) 0 else 1)
            if (subscriptionId >= 0) put("sub_id", subscriptionId)
        }
        val box = if (incoming) Telephony.Sms.Inbox.CONTENT_URI else Telephony.Sms.Sent.CONTENT_URI
        return context.contentResolver.insert(box, values)?.lastPathSegment?.toLongOrNull() ?: -1
    }

    fun markRead(address: String) {
        val values = ContentValues().apply { put("read", 1); put("seen", 1) }
        runCatching {
            context.contentResolver.update(Telephony.Sms.CONTENT_URI, values, "address = ? AND read = 0", arrayOf(address))
        }
    }

    fun delete(ids: List<Long>) {
        ids.forEach { context.contentResolver.delete(Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, "$it"), null, null) }
    }
}
