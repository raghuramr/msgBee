package com.msgbee.core

import com.msgbee.core.mms.MmsPduParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Build a plausible m-retrieve-conf PDU with one text part and one PNG part, and parse it back. */
class MmsPduTest {
    @Test fun parsesHeadersAndTextAndImage() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47) // short stand-in for a PNG header
        val textPart = "Hi mom".toByteArray()
        val pdu = buildPdu(from = "+15551234567", date = 1_700_000_000L, parts = listOf(
            "text/plain" to textPart, "image/png" to png,
        ))
        val msg = assertNotNull(MmsPduParser.parse(pdu))
        assertEquals(0x84, msg.messageType)
        assertEquals("+15551234567", msg.from)
        assertEquals(1_700_000_000_000L, msg.date)
        assertEquals("Hi mom", msg.text)
        val image = assertNotNull(msg.firstImage)
        assertEquals("image/png", image.contentType)
        assertTrue(image.bytes.contentEquals(png))
    }

    private fun buildPdu(from: String, date: Long, parts: List<Pair<String, ByteArray>>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        // X-Mms-Message-Type = m-retrieve-conf (0x84)
        out.write(0x8C); out.write(0x84)
        // Date header
        out.write(0x85)
        val bytes = java.io.ByteArrayOutputStream().apply {
            var d = date
            val buf = mutableListOf<Int>()
            while (d > 0) { buf.add(0, (d and 0xff).toInt()); d = d ushr 8 }
            write(buf.size); buf.forEach { write(it) }
        }.toByteArray()
        out.write(bytes)
        // From: 1 + 1 + text + 1 NUL
        val addrBytes = from.toByteArray()
        val fromValue = java.io.ByteArrayOutputStream().apply {
            write(0x80) // address-present-token
            write(addrBytes); write(0)
        }.toByteArray()
        out.write(0x89); out.write(fromValue.size); out.write(fromValue)
        // Content-Type = multipart/mixed (short-integer 0xA3)
        out.write(0x84); out.write(0xA3)
        // Body: uintvar count + each part
        out.write(uintvar(parts.size))
        parts.forEach { (ct, data) ->
            val hdr = java.io.ByteArrayOutputStream().apply {
                // Content-Type as length-prefixed text (easiest: length, then type string with NUL)
                write(ct.length + 1); write(ct.toByteArray()); write(0)
            }.toByteArray()
            out.write(uintvar(hdr.size))
            out.write(uintvar(data.size))
            out.write(hdr)
            out.write(data)
        }
        return out.toByteArray()
    }

    private fun uintvar(v: Int): ByteArray {
        if (v == 0) return byteArrayOf(0)
        val bytes = mutableListOf<Int>()
        var n = v
        while (n > 0) { bytes.add(0, n and 0x7f); n = n ushr 7 }
        for (i in 0 until bytes.size - 1) bytes[i] = bytes[i] or 0x80
        return bytes.map { it.toByte() }.toByteArray()
    }
}

class MmsGroupPduTest {
    @Test fun parsesMultipleRecipients() {
        val pdu = makePdu("+15550000001", listOf("+15550000002", "+15550000003"), "hi all")
        val msg = assertNotNull(com.msgbee.core.mms.MmsPduParser.parse(pdu))
        assertEquals("+15550000001", msg.from)
        assertEquals(listOf("+15550000002", "+15550000003"), msg.to)
        assertEquals("hi all", msg.text)
        assertEquals("+15550000001,+15550000002,+15550000003", msg.groupKey())
    }

    private fun makePdu(from: String, to: List<String>, text: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(0x8C); out.write(0x84)                                // X-Mms-Message-Type = m-retrieve-conf
        out.write(0x85); out.write(1); out.write(0)                     // Date = 0
        val fromValue = java.io.ByteArrayOutputStream().apply {
            write(0x80); write(from.toByteArray()); write(0)
        }.toByteArray()
        out.write(0x89); out.write(fromValue.size); out.write(fromValue) // From
        to.forEach {
            val b = it.toByteArray()
            val value = java.io.ByteArrayOutputStream().apply { write(b); write(0) }.toByteArray()
            out.write(0x97); out.write(value.size); out.write(value)     // To
        }
        out.write(0x84); out.write(0xA3)                                // multipart/mixed
        // body: 1 part
        out.write(0x01)
        val ct = "text/plain\u0000".toByteArray()
        val hdr = java.io.ByteArrayOutputStream().apply { write(ct.size); write(ct) }.toByteArray()
        val data = text.toByteArray()
        out.write(hdr.size); out.write(data.size); out.write(hdr); out.write(data)
        return out.toByteArray()
    }
}
