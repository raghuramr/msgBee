package com.msgbee.app.sms

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import com.msgbee.app.bee
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Builds an outbound MMS (text + one image) as an m-send-req PDU and hands it to the carrier
 * through [SmsManager.sendMultimediaMessage]. The image is read as bytes, so any file the user
 * picks through SAF works, whatever storage provider served it. Keeps no credentials of its own.
 */
object MmsSender {
    const val ACTION_SENT = "com.msgbee.app.MMS_SENT"

    fun send(context: Context, to: String, body: String, imageUri: Uri?, subscriptionId: Int = -1) {
        send(context, to.split(',').map { it.trim() }.filter { it.isNotEmpty() }, body, imageUri, subscriptionId)
    }

    fun send(context: Context, toList: List<String>, body: String, imageUri: Uri?, subscriptionId: Int = -1) {
        val image = imageUri?.let { readImage(context, it) }
        val pdu = buildSendReq(toList, body, image)
        val file = File(context.cacheDir, "mms-out-${System.currentTimeMillis()}.pdu").apply { writeBytes(pdu) }
        val contentUri = FileProvider.getUriForFile(context, "com.msgbee.app.mms", file).also {
            context.grantUriPermission("com.android.phone", it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val intent = Intent(ACTION_SENT).setPackage(context.packageName).putExtra("file", file.absolutePath)
        val pending = PendingIntent.getBroadcast(
            context, file.name.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
        )
        val base = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        val manager = if (subscriptionId >= 0 && Build.VERSION.SDK_INT >= 31) base.createForSubscriptionId(subscriptionId) else base
        runCatching { manager.sendMultimediaMessage(context, contentUri, null, null, pending) }
        // Mirror into the system SMS table so the chat shows an outgoing bubble right away.
        val threadKey = toList.toSortedSet().joinToString(",")
        context.bee.repository.sms.insertMms(threadKey, if (body.isNotBlank()) body else "📷 Picture",
            System.currentTimeMillis(), incoming = false, attachmentPath = image?.let { saveLocal(context, it, imageUri) })
    }

    private fun readImage(context: Context, uri: Uri): Image? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val type = context.contentResolver.getType(uri) ?: "image/jpeg"
        return Image(bytes, type)
    }

    private fun saveLocal(context: Context, image: Image, uri: Uri?): String {
        val suffix = image.contentType.substringAfter('/', "jpg")
        val file = File(context.filesDir, "mms").apply { mkdirs() }.resolve("sent-${System.currentTimeMillis()}.$suffix")
        file.writeBytes(image.bytes)
        return file.absolutePath
    }

    private fun buildSendReq(toList: List<String>, body: String, image: Image?): ByteArray {
        val out = ByteArrayOutputStream()
        // X-Mms-Message-Type = m-send-req (0x80)
        out.write(0x8C); out.write(0x80)
        // Transaction-Id (0x98) + text + NUL
        val tx = "T${UUID.randomUUID().toString().take(8)}".toByteArray()
        out.write(0x98); out.write(tx); out.write(0)
        // MMS-Version 1.2 (0x8D, short-integer 0x92)
        out.write(0x8D); out.write(0x92)
        // From (0x89): insert-address-token
        out.write(0x89); out.write(0x01); out.write(0x81)
        // To (0x97): one entry per recipient — this is how MMS does group messaging
        toList.forEach { recipient ->
            val toBytes = (recipient + "/TYPE=PLMN").toByteArray()
            out.write(0x97); out.write(toBytes); out.write(0)
        }
        // Content-Type (0x84) application/vnd.wap.multipart.mixed (short-integer 0xA3)
        out.write(0x84); out.write(0xA3)
        // Body: uintvar count, then each part
        val parts = buildList {
            if (body.isNotBlank()) add(bodyPart(body))
            image?.let { add(imagePart(it)) }
        }
        out.write(uintvar(parts.size))
        parts.forEach { (hdr, data) ->
            out.write(uintvar(hdr.size))
            out.write(uintvar(data.size))
            out.write(hdr)
            out.write(data)
        }
        return out.toByteArray()
    }

    private fun bodyPart(body: String): Pair<ByteArray, ByteArray> {
        val ct = "text/plain\u0000".toByteArray()
        val hdr = ByteArrayOutputStream().apply { write(ct.size); write(ct) }.toByteArray()
        return hdr to body.toByteArray(Charsets.UTF_8)
    }

    private fun imagePart(image: Image): Pair<ByteArray, ByteArray> {
        val ct = (image.contentType + "\u0000").toByteArray()
        val hdr = ByteArrayOutputStream().apply { write(ct.size); write(ct) }.toByteArray()
        return hdr to image.bytes
    }

    private fun uintvar(v: Int): ByteArray {
        if (v == 0) return byteArrayOf(0)
        val bytes = mutableListOf<Int>()
        var n = v
        while (n > 0) { bytes.add(0, n and 0x7f); n = n ushr 7 }
        for (i in 0 until bytes.size - 1) bytes[i] = bytes[i] or 0x80
        return bytes.map { it.toByte() }.toByteArray()
    }

    data class Image(val bytes: ByteArray, val contentType: String)
}
