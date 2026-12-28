package com.smsorganizer.logic

import java.time.LocalDate
import java.time.ZoneId

enum class CardType { NONE, BILL, TRAVEL }

data class Card(
    val type: CardType,
    val title: String,
    val amount: Double?,
    val dueAt: Long?,      // epoch millis at start of the due / journey day
    val ref: String?       // PNR / flight number / bill reference
)

/** Pulls structured data (OTP, amounts, bill and travel cards) out of message text. */
object Extractor {
    private val I = RegexOption.IGNORE_CASE

    private val amountRe = Regex("""(?:\b(?:rs\.?|inr)|₹)\s*([\d,]+(?:\.\d{1,2})?)""", I)
    private val codeRe = Regex("""(?<![\d.])\d{4,8}(?!\d)""")
    private val otpWordRe = Regex(
        """\b(otp|one[\s-]?time (password|pin)|verification code|security code|passcode|login code|auth(entication)? code)\b""", I
    )

    private val billWord = Regex(
        """\b(bill|emi|premium|statement|outstanding|minimum amount due|credit card|recharge)\b""", I
    )
    private val dueWord = Regex("""\b(due|pay(ment)? (by|before)|last date|expires?|before)\b""", I)

    private val pnr = Regex("""\bPNR\s*(?:No\.?|number|#)?\s*[:\-]?\s*(\d{10})\b""", I)
    private val flight = Regex("""\b(?:flight|flt)\s*(?:no\.?|number)?\s*[:\-]?\s*([A-Z0-9]{2}\s?\d{3,4})\b""", I)
    private val travelWord = Regex("""\b(flight|boarding|departure|departs|journey|doj|travel date|train|pnr)\b""", I)

    private val numericDate = Regex("""\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{2,4})\b""")
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val namedDate = Regex(
        """\b(\d{1,2})(?:st|nd|rd|th)?[\s-]+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?(?:[\s,-]+(\d{2,4}))?\b""", I
    )

    fun amount(body: String): Double? =
        amountRe.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()

    /** OTP digits, preferring the number closest after the "OTP" keyword; currency amounts are ignored. */
    fun otp(body: String): String? {
        if (!otpWordRe.containsMatchIn(body)) return null
        val cleaned = amountRe.replace(body, " ")
        val w = otpWordRe.find(cleaned)!!
        return codeRe.find(cleaned, w.range.last + 1)?.value ?: codeRe.find(cleaned)?.value
    }

    /** Resolve dates written as 12-03-2026, 12/03/26, 12 Mar 2026, 12th Mar. Year-less dates roll to the next occurrence. */
    fun findDate(text: String, startIndex: Int = 0, today: LocalDate = LocalDate.now()): LocalDate? {
        val candidates = mutableListOf<Pair<Int, LocalDate>>()

        numericDate.findAll(text, startIndex).forEach { m ->
            val d = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            val y = fixYear(m.groupValues[3].toInt())
            runCatching { LocalDate.of(y, mo, d) }.getOrNull()?.let { candidates += m.range.first to it }
        }
        namedDate.findAll(text, startIndex).forEach { m ->
            val d = m.groupValues[1].toInt()
            val mo = months.indexOf(m.groupValues[2].lowercase()) + 1
            val yStr = m.groupValues[3]
            val date = if (yStr.isNotEmpty()) {
                runCatching { LocalDate.of(fixYear(yStr.toInt()), mo, d) }.getOrNull()
            } else {
                runCatching { LocalDate.of(today.year, mo, d) }.getOrNull()?.let {
                    if (it.isBefore(today.minusDays(30))) it.plusYears(1) else it
                }
            }
            date?.let { candidates += m.range.first to it }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    private fun fixYear(y: Int) = if (y < 100) 2000 + y else y

    private fun dayStart(d: LocalDate, zone: ZoneId) = d.atStartOfDay(zone).toInstant().toEpochMilli()

    fun card(
        address: String,
        body: String,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Card? {
        // Travel
        val pnrMatch = pnr.find(body)
        if (pnrMatch != null || (travelWord.containsMatchIn(body) && flight.containsMatchIn(body))) {
            val ref = pnrMatch?.groupValues?.get(1) ?: flight.find(body)?.groupValues?.get(1)?.replace(" ", "")
            val date = findDate(body, 0, today)
            val title = when {
                pnrMatch != null -> "Trip • PNR $ref"
                else -> "Flight $ref"
            }
            return Card(CardType.TRAVEL, title, null, date?.let { dayStart(it, zone) }, ref)
        }

        // Bills / EMIs
        if (billWord.containsMatchIn(body) && dueWord.containsMatchIn(body)) {
            val amt = amount(body)
            if (amt != null) {
                val dueIdx = dueWord.find(body)!!.range.first
                val date = findDate(body, dueIdx, today) ?: findDate(body, 0, today)
                val biller = Classifier.senderName(address)
                return Card(CardType.BILL, "$biller bill", amt, date?.let { dayStart(it, zone) }, null)
            }
        }
        return null
    }
}
