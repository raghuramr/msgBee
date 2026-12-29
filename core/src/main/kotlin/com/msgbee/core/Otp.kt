package com.msgbee.core

object Otp {
    private val keyword = Regex(
        "\\b(?:otp|one[- ]?time(?:\\s+(?:password|passcode|pin|code))?|verification\\s+code|security\\s+code|" +
            "login\\s+code|auth(?:entication|orisation|orization)?\\s+code|passcode|secret\\s+code|" +
            "(?:your|the)\\s+(?:[\\w.]+\\s+){0,2}code\\s+is)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val candidate = Regex("(?<![\\w.,/@-])(?:G-)?(\\d{4,8}|\\d{3}[- ]\\d{3})(?![\\w/@-]|[.,]\\d)")
    private val notACode = Regex(
        "(?:rs\\.?|inr|₹|a/c|acct|account|card|ending|ref(?:\\s*no)?\\.?|txn|xx+|\\*+|order|call|helpline|pnr)\\s*[:#.]?\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val completed = Regex("\\b(?:debited|credited|withdrawn|spent)\\b", RegexOption.IGNORE_CASE)
    private val explicit = Regex(
        "(?:otp|code|passcode)\\s*(?:is|:)\\s*\\d{4,8}|\\b\\d{4,8}\\s+is\\s+(?:your|the)\\b", RegexOption.IGNORE_CASE,
    )

    fun extract(body: String): String? {
        val keywords = keyword.findAll(body).map { it.range }.toList()
        if (keywords.isEmpty()) return null
        // Bank alerts often end "never share your OTP"; only trust those if a code is plainly stated.
        if (completed.containsMatchIn(body) && !explicit.containsMatchIn(body)) return null
        return candidate.findAll(body)
            .filterNot { notACode.containsMatchIn(body.substring(maxOf(0, it.range.first - 14), it.range.first)) }
            .filterNot { it.groupValues[1].length == 4 && it.groupValues[1].startsWith("20") && precededByDateWord(body, it.range.first) }
            .minByOrNull { hit -> keywords.minOf { distance(it, hit.range) } }
            ?.takeIf { hit -> keywords.minOf { distance(it, hit.range) } <= 80 }
            ?.groupValues?.get(1)?.filter { it.isDigit() }
    }

    private fun precededByDateWord(body: String, at: Int) =
        Regex("(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[- ,]*$", RegexOption.IGNORE_CASE)
            .containsMatchIn(body.substring(maxOf(0, at - 12), at))

    private fun distance(a: IntRange, b: IntRange) =
        if (b.first > a.last) b.first - a.last else maxOf(0, a.first - b.last)
}
