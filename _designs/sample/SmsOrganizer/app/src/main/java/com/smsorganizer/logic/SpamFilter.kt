package com.smsorganizer.logic

/** Decides whether a message should be hidden from the inbox, based on user rules plus the spam heuristic. */
object SpamFilter {
    private fun digits(s: String) = s.filter { it.isDigit() }

    fun senderMatches(address: String, rule: String): Boolean {
        val r = rule.trim()
        if (r.isEmpty()) return false
        return if (r.any { it.isLetter() }) {
            address.uppercase().contains(r.uppercase())
        } else {
            val a = digits(address)
            val b = digits(r)
            b.isNotEmpty() && a.takeLast(10) == b.takeLast(10)
        }
    }

    fun isBlocked(
        address: String,
        body: String,
        blockedSenders: Collection<String>,
        blockedKeywords: Collection<String>
    ): Boolean {
        if (blockedSenders.any { senderMatches(address, it) }) return true
        val lower = body.lowercase()
        return blockedKeywords.any { it.isNotBlank() && lower.contains(it.trim().lowercase()) }
    }
}
