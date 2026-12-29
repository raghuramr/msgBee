package com.msgbee.app.sms

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import com.msgbee.app.MsgBeeApp
import com.msgbee.app.bee
import com.msgbee.core.Sender
import com.msgbee.core.Sms
import com.msgbee.core.mms.MmsPduParser
import java.io.File

/**
 * The WAP push for an inbound MMS carries only a short notification; the picture itself lives on
 * the operator's MMSC. This downloader asks Android to fetch it, writes what comes back into
 * msgBee's inbox and (best-effort) the system MMS tables so other apps can see it too. A download
 * that fails is left for the user to retry — Android normally shows a built-in notification for
 * that.
 */
object MmsDownloader {
    const val ACTION_DOWNLOADED = "com.msgbee.app.MMS_DOWNLOADED"
    private const val EXTRA_FILE = "file"
    private const val EXTRA_LOCATION = "location"
    private const val AUTHORITY = "com.msgbee.app.mms"

    /** Start the download for the WAP push [notificationPdu]. */
    fun download(context: Context, notificationPdu: ByteArray) {
        val location = contentLocation(notificationPdu) ?: return
        val file = File(context.cacheDir, "mms-${System.currentTimeMillis()}-${location.hashCode()}.pdu")
        val contentUri = FileProvider.getUriForFile(context, AUTHORITY, file).also {
            context.grantUriPermission("com.android.phone", it, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val intent = Intent(ACTION_DOWNLOADED).setPackage(context.packageName)
            .putExtra(EXTRA_FILE, file.absolutePath)
            .putExtra(EXTRA_LOCATION, location)
        val pending = PendingIntent.getBroadcast(
            context, file.name.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
        )
        val manager = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        runCatching { manager.downloadMultimediaMessage(context, location, contentUri, null, pending) }
    }

    /** Parse the WAP push to extract the X-Mms-Content-Location URL. */
    private fun contentLocation(pdu: ByteArray): String? {
        // The notification is a short PDU with header 0x83 (X-Mms-Content-Location) somewhere.
        // Walk the bytes and read a NUL-terminated string right after it.
        for (i in pdu.indices) {
            if ((pdu[i].toInt() and 0xff) == 0x83) {
                var end = i + 1
                while (end < pdu.size && pdu[end] != 0.toByte()) end++
                return String(pdu, i + 1, end - i - 1, Charsets.UTF_8).takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_DOWNLOADED) return
            val path = intent.getStringExtra(EXTRA_FILE) ?: return
            val file = File(path)
            if (!file.exists() || file.length() == 0L) return
            val bytes = file.readBytes()
            val parsed = MmsPduParser.parse(bytes) ?: run {
                saveFailed(context, intent.getStringExtra(EXTRA_LOCATION))
                file.delete(); return
            }
            val image = parsed.firstImage
            val attachmentFile = image?.let {
                val suffix = it.contentType.substringAfter('/', "bin").let { ext -> if (ext.length in 3..5) ext else "bin" }
                File(context.filesDir, "mms").apply { mkdirs() }.resolve("img-${System.currentTimeMillis()}.$suffix")
                    .also { f -> f.writeBytes(it.bytes) }
            }
            val from = parsed.from.ifEmpty { "Unknown" }
            // For group MMS the thread key is every participant (sender + all To + Cc), sorted.
            val threadKey = if (parsed.to.isNotEmpty()) parsed.groupKey() else from
            val body = buildString {
                if (parsed.subject.isNotBlank()) appendLine(parsed.subject)
                if (parsed.text.isNotBlank()) append(parsed.text) else if (image != null) append("📷 Picture")
            }
            val date = if (parsed.date > 0) parsed.date else System.currentTimeMillis()
            val id = context.bee.repository.sms.insertMms(
                address = threadKey, body = body, timestamp = date, incoming = true, attachmentPath = attachmentFile?.absolutePath,
            )
            val name = context.bee.repository.sms.contactName(from)
            val sms = Sms(id, threadKey, body, date, read = false, knownContact = name != null, attachmentPath = attachmentFile?.absolutePath)
            val item = context.bee.repository.analyze(sms)
            if (Sender.parse(from).key !in context.bee.prefs.blocked) {
                Notifications.message(context, item, name, context.bee.prefs.hideOtpOnLockScreen)
                com.msgbee.app.link.LinkService.publish(item)
            }
            file.delete()
        }

        private fun saveFailed(context: Context, location: String?) {
            // Nothing we can do beyond telling the user. Android shows its own download-failed UI.
            Notifications.mmsFailed(context, location.orEmpty())
        }
    }
}
