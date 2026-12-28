package com.smsorganizer.logic

enum class Category(val label: String) {
    PERSONAL("Personal"),
    TRANSACTIONS("Transactions"),
    OTP("OTP"),
    PROMOTIONS("Promotions"),
    UPDATES("Updates"),
    SPAM("Spam")
}

/**
 * Pure-Kotlin, on-device message classifier (no Android dependencies, so it is unit-testable).
 * Rules are ordered; the first match wins. Everything runs offline.
 */
object Classifier {
    private val I = RegexOption.IGNORE_CASE

    private val otpWord = Regex(
        """\b(otp|one[\s-]?time (password|pin)|verification code|security code|passcode|login code|auth(entication)? code)\b""", I
    )
    private val strongTxn = Regex(
        """\b(debited|credited|withdrawn|spent|received (rs|inr)|sent (rs|inr)|paid (rs|inr)|purchase of)\b""", I
    )
    private val weakTxn = Regex(
        """\b(txn|transaction|a/c|acct|account|upi|neft|imps|rtgs|balance|avl bal|available bal)\b""", I
    )
    private val promo = Regex(
        """(\boffers?\b|\bsale\b|\bdiscounts?\b|\bcashback\b|\bcoupons?\b|% ?off\b|\bflat \d+|\bdeals?\b|\blimited time\b|\bhurry\b|\bshop now\b|\bbuy now\b|\bunsubscribe\b|\bt&c\b|\btnc\b|\bexclusive\b|\bvouchers?\b|\bup ?to \d+ ?%|\bfree\b|\bwin\b|\bgrab\b|\bsave \d+)""", I
    )
    private val update = Regex(
        """\b(bill|due (on|date|by)|order|shipped|dispatched|delivered|out for delivery|pnr|flight|booking|booked|ticket|train|recharge|appointment|statement|policy|premium|emi|tracking|your package|parcel)\b""", I
    )
    private val spamStrong = Regex(
        """(lottery|you have won|you('ve| have)? won|claim your (prize|reward|gift)|winner|congratulations.{0,40}(won|selected)|kyc.{0,30}(expire|update|suspend|block).{0,40}(link|click|http)|account.{0,20}(blocked|suspended|will be closed).{0,40}(link|click|http)|click here to (claim|verify|update))""", I
    )
    private val shortener = Regex("""\b(bit\.ly|tinyurl\.com|cutt\.ly|rb\.gy|t\.co|is\.gd|shorturl\.at)/""", I)
    private val urgent = Regex("""\b(urgent|immediately|within 24 ?hours|act now|last chance|final notice)\b""", I)

    // Indian-style header, e.g. "AX-HDFCBK-S": operator-brand-suffix (P promo, S service, T txn, G govt)
    private val header = Regex("""^[A-Z]{2}-([A-Z0-9]+?)(?:-([PSTG]))?$""", I)

    /** True when the sender is an alphanumeric name or a short code rather than a person's phone number. */
    fun isBusinessSender(address: String): Boolean {
        val a = address.trim()
        if (a.any { it.isLetter() }) return true
        val digits = a.filter { it.isDigit() }
        return digits.length in 1..8   // short codes
    }

    /** Pretty name for a sender, e.g. "AX-HDFCBK-S" -> "HDFCBK". Numbers are returned unchanged. */
    fun senderName(address: String): String {
        val m = header.matchEntire(address.trim().uppercase()) ?: return address
        return m.groupValues[1]
    }

    fun spamScore(body: String): Int {
        var s = 0
        if (spamStrong.containsMatchIn(body)) s += 2
        if (shortener.containsMatchIn(body)) s += 1
        if (urgent.containsMatchIn(body)) s += 1
        return s
    }

    fun classify(address: String, body: String): Category {
        val business = isBusinessSender(address)
        val suffix = header.matchEntire(address.trim().uppercase())?.groupValues?.get(2).orEmpty()

        if (spamScore(body) >= 2) return Category.SPAM

        // OTPs first: they often also mention amounts or "transaction".
        if (otpWord.containsMatchIn(body) && Extractor.otp(body) != null) return Category.OTP

        val hasAmount = Extractor.amount(body) != null
        val isPromo = promo.containsMatchIn(body)

        if (hasAmount && strongTxn.containsMatchIn(body) && !isPromo) return Category.TRANSACTIONS
        if (hasAmount && weakTxn.containsMatchIn(body) && !isPromo && suffix != "P") return Category.TRANSACTIONS

        if (suffix == "P") return Category.PROMOTIONS
        if (business && isPromo) return Category.PROMOTIONS

        if (update.containsMatchIn(body)) return if (business) Category.UPDATES else Category.PERSONAL
        if (suffix == "T" || suffix == "S" || suffix == "G") return Category.UPDATES

        return if (business) Category.UPDATES else Category.PERSONAL
    }
}
