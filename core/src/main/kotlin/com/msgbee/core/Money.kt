package com.msgbee.core

/** Amounts are kept in paise (or cents) so totals never pick up floating point error. */
object Money {
    private const val NUMBER = "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"
    val withCurrency = Regex("(?:\\brs\\b\\.?|\\binr\\b\\.?|₹|\\brs(?=\\d))\\s*:?\\s*$NUMBER", RegexOption.IGNORE_CASE)
    val afterVerb = Regex("\\b(?:debited|credited)\\s+(?:by|for|with)\\s+$NUMBER", RegexOption.IGNORE_CASE)

    fun parse(number: String): Long? {
        val clean = number.replace(",", "").trimEnd('.')
        val parts = clean.split('.')
        val whole = parts[0].toLongOrNull() ?: return null
        if (parts[0].length > 12) return null
        val fraction = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0
        return whole * 100 + fraction
    }

    /** Indian digit grouping: ₹1,23,456.50 */
    fun format(paise: Long): String {
        val sign = if (paise < 0) "-" else ""
        val abs = if (paise < 0) -paise else paise
        val whole = (abs / 100).toString()
        val head = whole.dropLast(3)
        val grouped = if (head.isEmpty()) whole else
            head.reversed().chunked(2).joinToString(",").reversed() + "," + whole.takeLast(3)
        val cents = abs % 100
        return if (cents == 0L) "$sign₹$grouped" else "$sign₹$grouped.${cents.toString().padStart(2, '0')}"
    }
}
