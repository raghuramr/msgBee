package com.msgbee.core

enum class SenderKind { PHONE, SHORTCODE, HEADER, OTHER }

/**
 * A parsed sender address. Indian business SMS arrive from DLT headers such as `VM-HDFCBK-T`,
 * where the suffix says what kind of traffic it is: P promotional, S service,
 * T transactional, G government.
 */
data class Sender(
    val raw: String,
    val kind: SenderKind,
    /** Stable identity used to group threads and to remember user rules. */
    val key: String,
    val trafficType: Char? = null,
) {
    val isBusiness get() = kind == SenderKind.HEADER || kind == SenderKind.SHORTCODE

    companion object {
        private val header = Regex("^(?:[A-Z]{2}-)?([A-Z0-9]{3,9}?)(?:-([PSTG]))?$")
        private val prefixed = Regex("^[A-Z]{2}-[A-Z0-9]{3,9}(?:-[PSTG])?$")

        fun parse(address: String): Sender {
            val trimmed = address.trim()
            val compact = trimmed.replace(Regex("[\\s()-]"), "")
            if (compact.matches(Regex("\\+?\\d+"))) {
                val digits = compact.removePrefix("+")
                return if (digits.length >= 10) {
                    // Last ten digits, so +91 98... and 098... are the same person.
                    Sender(trimmed, SenderKind.PHONE, digits.takeLast(10))
                } else {
                    Sender(trimmed, SenderKind.SHORTCODE, digits)
                }
            }
            val upper = trimmed.uppercase()
            val looksLikeHeader = upper.any { it.isLetter() } &&
                (prefixed.matches(upper) || upper.matches(Regex("[A-Z0-9]{5,9}(-[PSTG])?")))
            val match = if (looksLikeHeader) header.matchEntire(upper) else null
            return if (match != null) {
                Sender(trimmed, SenderKind.HEADER, match.groupValues[1], match.groupValues[2].firstOrNull())
            } else {
                Sender(trimmed, SenderKind.OTHER, upper)
            }
        }
    }
}

object Banks {
    private val names = listOf(
        "HDFC" to "HDFC Bank", "ICICI" to "ICICI Bank", "SBI" to "SBI", "AXIS" to "Axis Bank",
        "KOTAK" to "Kotak", "PNB" to "PNB", "BOB" to "Bank of Baroda", "CANBNK" to "Canara Bank",
        "UNION" to "Union Bank", "IDFC" to "IDFC First", "YESB" to "Yes Bank", "INDUS" to "IndusInd",
        "FEDBNK" to "Federal Bank", "IOB" to "IOB", "IDBI" to "IDBI", "RBL" to "RBL Bank",
        "AUBANK" to "AU Bank", "CITI" to "Citi", "AMEX" to "American Express", "HSBC" to "HSBC",
        "PAYTM" to "Paytm", "SCBANK" to "Standard Chartered",
    )

    fun nameFor(sender: Sender, body: String): String? {
        if (sender.kind == SenderKind.HEADER) {
            names.firstOrNull { sender.key.contains(it.first) }?.let { return it.second }
        }
        val upper = body.uppercase()
        return names.firstOrNull { Regex("\\b${it.first}(?: BANK)?\\b").containsMatchIn(upper) }?.second
    }
}
