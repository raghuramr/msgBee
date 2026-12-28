package com.msgbee.core

/**
 * The single entry point for understanding a message. [rules] holds the user's own
 * "always put this sender in X" choices, keyed by [Sender.key], and they win over everything
 * except a strong scam signal from a sender moved nowhere by the user.
 */
class Analyzer(
    private val rules: Map<String, Category> = emptyMap(),
    private val zoneOffsetMillis: Long = Day.IST_OFFSET_MS,
) {
    private val promo = Regex(
        "\\b(?:offer|sale|discount|cashback|coupon|promo\\s*code|use\\s+code|flat\\s+\\d+|\\d+%\\s*off|shop\\s+now|buy\\s+now|hurry|limited\\s+period|deal|pre-?approved|apply\\s+now|T&C)\\b|%\\s*off\\b",
        RegexOption.IGNORE_CASE,
    )

    fun analyze(sms: Sms): Analysis {
        val sender = Sender.parse(sms.address)
        val sentOn = Day.of(sms.timestamp, zoneOffsetMillis)
        val otp = if (sms.incoming) Otp.extract(sms.body) else null
        val scam = if (sms.incoming) Scam.check(sender, sms.body, sms.knownContact) else ScamVerdict.SAFE

        val rule = rules[sender.key]
        val trustworthy = !scam.isScam
        val transaction = if (sms.incoming && otp == null && trustworthy && !sms.knownContact) Transactions.parse(sender, sms.body) else null
        val bill = if (sms.incoming && otp == null && trustworthy) Bills.parse(sender, sms.body, sentOn) else null
        val trip = if (sms.incoming && trustworthy) Trips.parse(sms.body, sentOn) else null
        val order = if (sms.incoming && trustworthy) Orders.parse(sender, sms.body) else null

        val category = rule ?: when {
            !sms.incoming -> Category.PERSONAL
            scam.isScam -> Category.SPAM
            otp != null -> Category.OTP
            sms.knownContact -> Category.PERSONAL
            sender.trafficType == 'P' -> Category.PROMOTIONS
            transaction != null || bill != null -> Category.TRANSACTIONS
            trip != null || order != null -> Category.ORDERS
            sender.kind == SenderKind.PHONE -> Category.PERSONAL
            promo.containsMatchIn(sms.body) -> Category.PROMOTIONS
            else -> Category.UPDATES
        }
        return Analysis(category, otp, transaction, bill, trip, order, scam)
    }
}
