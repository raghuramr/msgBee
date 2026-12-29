package com.msgbee.core.mms

/** What msgBee pulls out of an inbound MMS. Fields it couldn't read stay empty. */
data class MmsMessage(
    val messageType: Int,
    val from: String,
    /** Every To/Cc address the sender listed. Empty for a 1:1 message where only "From" is set. */
    val to: List<String>,
    val date: Long,
    val subject: String,
    val parts: List<Part>,
) {
    /** All participants, used to key group threads: sorted, comma-joined, duplicates removed. */
    fun groupKey(): String = (listOfNotNull(from.takeIf { it.isNotBlank() }) + to)
        .map { it.trim() }.filter { it.isNotBlank() }.toSortedSet().joinToString(",")

    val text: String by lazy { parts.filter { it.contentType.startsWith("text/") }.joinToString("\n") { it.textBody().trim() }.trim() }
    val firstImage: Part? by lazy { parts.firstOrNull { it.contentType.startsWith("image/") } }

    data class Part(val contentType: String, val contentId: String?, val contentLocation: String?, val bytes: ByteArray) {
        fun textBody(): String = String(bytes, Charsets.UTF_8)
    }
}

/** Reads an m-retrieve-conf PDU. Returns null on anything unexpected rather than throwing. */
object MmsPduParser {
    fun parse(pdu: ByteArray): MmsMessage? = runCatching {
        val r = PduReader(pdu)
        var type = 0; var from = ""; var date = 0L; var subject = ""
        val to = mutableListOf<String>()
        var contentType: PduReader.ContentType? = null
        while (r.hasMore()) {
            val fieldByte = r.peek()
            if (fieldByte < 0x80) break // start of body
            r.readByte()
            when (fieldByte and 0x7f) {
                0x0c -> type = r.readByte()                         // X-Mms-Message-Type
                0x05 -> date = r.readLongInteger()                  // Date
                0x09 -> {                                            // From
                    val len = r.readValueLength()
                    val end = r.pos + len
                    r.readByte()                                     // address-present-token (0x80) or insert-address-token (0x81)
                    from = r.readAddress()
                    if (r.pos < end) r.skip(end - r.pos)
                }
                0x16 -> subject = r.readAddress()                   // Subject (0x96 → 0x16)
                0x17 -> to += r.readAddress()                       // To (0x97 → 0x17)
                0x02 -> to += r.readAddress()                       // Cc (0x82 → 0x02)
                0x04 -> contentType = r.readContentType()           // Content-Type (body follows after all headers)
                else -> skipValue(r, fieldByte and 0x7f)
            }
            if (contentType != null) break                           // Content-Type is the last header before the body
        }
        val parts = contentType?.let { ct ->
            if ("multipart" in ct.type) readMultipart(r) else listOf(readSinglePart(r, ct))
        } ?: emptyList()
        MmsMessage(type, from, to.toList(), date * 1000L, subject, parts)
    }.getOrNull()

    private fun readMultipart(r: PduReader): List<MmsMessage.Part> {
        val count = r.readUintvar()
        val parts = ArrayList<MmsMessage.Part>(count)
        repeat(count) {
            val headersLen = r.readUintvar()
            val dataLen = r.readUintvar()
            val afterHeaders = r.pos + headersLen
            val ct = r.readContentType()
            var contentId: String? = null; var contentLocation: String? = null
            while (r.pos < afterHeaders) {
                val b = r.peek()
                if (b < 0x80) {
                    r.readTextString(); r.readTextString() // unknown header
                } else {
                    r.readByte()
                    when (b and 0x7f) {
                        0x0e -> contentLocation = r.readTextString()
                        0x40 -> contentId = r.readAddress()
                        else -> { skipValue(r, b and 0x7f) }
                    }
                }
            }
            if (r.pos < afterHeaders) r.pos = afterHeaders
            parts += MmsMessage.Part(ct.type, contentId, contentLocation, r.readBytes(dataLen))
        }
        return parts
    }

    private fun readSinglePart(r: PduReader, ct: PduReader.ContentType): MmsMessage.Part =
        MmsMessage.Part(ct.type, null, null, r.readBytes(r.remaining()))

    /**
     * Skips over the value of a header we don't interpret, without crashing on unexpected bytes.
     * Many MMS headers are a single short-integer or short text; a few carry a value-length block.
     */
    private fun skipValue(r: PduReader, @Suppress("UNUSED_PARAMETER") code: Int) {
        val first = r.peek()
        when {
            first < 0x20 -> { r.readByte(); r.skip(first) }
            first == 0x1f -> { r.readByte(); r.skip(r.readUintvar()) }
            first >= 0x80 -> { r.readByte() }
            else -> { r.readTextString() }
        }
    }

}
