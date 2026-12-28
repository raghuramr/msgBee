package com.msgbee.core.mms

import java.nio.charset.StandardCharsets
import kotlin.text.Charsets

/**
 * Minimal reader for the WSP binary encoding that MMS PDUs use. Just enough of OMA-WSP and OMA-MMS
 * to extract the "from" address, any text parts and the first picture part from a downloaded
 * `m-retrieve-conf` PDU. Values it doesn't recognise are skipped, not crashed on.
 */
class PduReader(private val data: ByteArray) {
    var pos: Int = 0

    fun remaining() = data.size - pos
    fun hasMore() = pos < data.size
    fun peek(): Int = data[pos].toInt() and 0xff
    fun readByte(): Int { val b = data[pos].toInt() and 0xff; pos++; return b }
    fun readBytes(n: Int): ByteArray { val out = data.copyOfRange(pos, pos + n); pos += n; return out }
    fun skip(n: Int) { pos = (pos + n).coerceAtMost(data.size) }

    /** Uintvar: 7 data bits per byte, high bit set means another byte follows. Up to 5 bytes. */
    fun readUintvar(): Int {
        var v = 0; var steps = 0
        while (steps < 5) {
            val b = readByte(); v = (v shl 7) or (b and 0x7f); steps++
            if (b and 0x80 == 0) return v
        }
        return v
    }

    /** Long-integer: 1-byte length (1..30), then that many bytes big-endian. */
    fun readLongInteger(): Long {
        val len = readByte().coerceIn(0, 8)
        var v = 0L
        repeat(len) { v = (v shl 8) or (readByte().toLong() and 0xff) }
        return v
    }

    /** Null-terminated text, possibly prefixed by 0x7f to escape a value that begins with 0x80+. */
    fun readTextString(): String {
        if (hasMore() && peek() == 0x7f) readByte()
        val start = pos
        while (hasMore() && data[pos] != 0.toByte()) pos++
        val s = String(data, start, pos - start, StandardCharsets.UTF_8)
        if (hasMore()) readByte() // consume the NUL
        return s
    }

    /** value-length used by WSP: short-length (0..30), or 0x1F then uintvar. */
    fun readValueLength(): Int {
        val first = peek()
        if (first <= 30) { readByte(); return first }
        if (first == 0x1f) { readByte(); return readUintvar() }
        return 0 // the field is a single value byte; caller must handle
    }

    /** Address like "+15551212/TYPE=PLMN". Returns the dialable part. */
    fun readAddress(): String {
        // Encoded-string-value: either text-string, or value-length (charset) text-string
        val first = peek()
        val raw = if (first in 0..30 || first == 0x1f) {
            val len = readValueLength()
            val end = pos + len
            if (hasMore() && peek() >= 0x80) readByte() // charset short-integer
            val s = readTextString()
            if (pos < end) pos = end
            s
        } else readTextString()
        return raw.substringBefore('/')
    }

    /** Reads a Content-Type: either a well-known short-integer, or a length-prefixed value. */
    fun readContentType(): ContentType {
        val first = peek()
        if (first >= 0x80) {
            readByte(); return ContentType(WELL_KNOWN_MIME[first and 0x7f] ?: "application/octet-stream", emptyMap())
        }
        val len = readValueLength()
        val end = pos + len
        val type = if (peek() >= 0x80) WELL_KNOWN_MIME[readByte() and 0x7f] ?: "application/octet-stream" else readTextString()
        val params = mutableMapOf<String, String>()
        while (pos < end) {
            val p = peek()
            when {
                p == 0x85 -> { readByte(); params["charset"] = "utf-8"; }
                p == 0x89 -> { readByte(); params["type"] = readTextString() }
                p == 0x8a -> { readByte(); params["start"] = readTextString() }
                p >= 0x80 -> readByte() // unknown well-known parameter — skip
                else -> { val name = readTextString(); params[name.lowercase()] = readTextString() }
            }
        }
        if (pos < end) pos = end
        return ContentType(type, params)
    }

    data class ContentType(val type: String, val params: Map<String, String>)

    companion object {
        /** Subset of the WSP well-known Content-Type codes msgBee cares about. */
        val WELL_KNOWN_MIME = mapOf(
            0x03 to "text/plain", 0x06 to "text/x-vCalendar", 0x07 to "text/x-vCard",
            0x1d to "image/gif", 0x1e to "image/jpeg", 0x1f to "image/tiff",
            0x20 to "image/png", 0x21 to "image/vnd.wap.wbmp",
            0x23 to "application/vnd.wap.multipart.mixed",
            0x24 to "application/vnd.wap.multipart.related",
            0x33 to "application/smil", 0x3e to "application/vnd.oma.drm.content",
        )
    }
}
