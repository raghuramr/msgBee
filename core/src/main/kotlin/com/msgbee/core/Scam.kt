package com.msgbee.core

/** A scam score with plain-language reasons, so the user can judge instead of trusting a black box. */
data class ScamVerdict(val score: Int, val reasons: List<String>) {
    val isScam get() = score >= 60
    val isSuspicious get() = score in 35..59

    companion object { val SAFE = ScamVerdict(0, emptyList()) }
}

object Scam {
    private fun i(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val link = i("\\b(?:https?://|www\\.)\\S+|\\b[a-z0-9-]+\\.(?:ly|in|co|io|xyz|top|info|online|site|click|live|shop|vip|cc)/\\S+")
    private val shortener = i("\\b(?:bit\\.ly|tinyurl\\.com|cutt\\.ly|t\\.co|rb\\.gy|is\\.gd|goo\\.gl|shorturl\\.at|wa\\.me)/")
    private val rawIp = i("https?://\\d{1,3}(?:\\.\\d{1,3}){3}")
    private val apk = i("\\.apk\\b")
    private val urgency = i("\\b(?:immediately|urgent(?:ly)?|today|tonight|within\\s+\\d+\\s*(?:hours?|hrs?|mins?|minutes?)|blocked|suspended|deactivated|disconnected|expire[sd]?|last\\s+chance|final\\s+notice)\\b")
    private val identity = i("\\b(?:kyc|pan\\s*card|\\bpan\\b|aadhaar|aadhar|net\\s*banking|sim\\s+card|reward\\s+points)\\b")
    private val prize = i("\\b(?:you\\s+(?:have\\s+)?won|lottery|lucky\\s+(?:draw|winner)|claim\\s+(?:your\\s+)?(?:prize|reward|gift)|kbc)\\b")
    private val job = i("\\b(?:work\\s+from\\s+home|part[- ]time\\s+job|earn\\s+(?:rs\\.?|inr|₹)?\\s*[\\d,]+\\s*(?:per|a|/)\\s*day|daily\\s+income)\\b")
    private val power = i("\\b(?:electricity|power)\\b.{0,80}\\b(?:disconnect(?:ed)?|cut)\\b|\\bdisconnect(?:ed)?\\b.{0,60}\\b(?:electricity|power)\\b")
    private val callNumber = i("\\b(?:call|contact|whatsapp)\\b.{0,30}?(?:\\+91[- ]?)?[6-9]\\d{9}\\b")
    private val arrest = i("\\b(?:digital\\s+arrest|arrest\\s+warrant|money\\s+laundering|narcotics|cyber\\s+(?:crime|police)).{0,80}\\b(?:call|contact|case|parcel)\\b|\\b(?:parcel|courier)\\b.{0,80}\\b(?:drugs|seized|customs\\s+held)\\b")
    private val bankClaim = i("\\b(?:sbi|hdfc|icici|axis|kotak|pnb|bank)\\b")

    fun check(sender: Sender, body: String, knownContact: Boolean): ScamVerdict {
        var score = 0
        val reasons = mutableListOf<String>()
        fun flag(points: Int, reason: String) { score += points; reasons += reason }

        val hasLink = link.containsMatchIn(body)
        if (apk.containsMatchIn(body)) flag(70, "Asks you to install an app file (.apk). This can take over your phone.")
        if (rawIp.containsMatchIn(body)) flag(40, "Link points to a bare IP address instead of a website name.")
        if (shortener.containsMatchIn(body)) flag(20, "Uses a shortened link that hides where it goes.")
        if (hasLink && identity.containsMatchIn(body)) flag(25, "Asks about KYC, PAN, Aadhaar or banking through a link.")
        if (hasLink && urgency.containsMatchIn(body)) flag(20, "Pressures you to act fast on a link.")
        if (prize.containsMatchIn(body)) flag(45, "Promises a prize you did not enter for.")
        if (job.containsMatchIn(body)) flag(45, "Offers easy daily income, a common job scam.")
        if (power.containsMatchIn(body) && (callNumber.containsMatchIn(body) || hasLink)) flag(70, "Threatens to cut power unless you call or click. Electricity boards do not do this.")
        if (arrest.containsMatchIn(body)) flag(65, "Uses police or courier threats. There is no such thing as a digital arrest.")
        if (sender.kind == SenderKind.PHONE && bankClaim.containsMatchIn(body) && (hasLink || callNumber.containsMatchIn(body))) {
            flag(40, "Claims to be a bank but comes from a personal mobile number.")
        }
        // Registered headers that are not promotional have passed telecom template checks.
        if (sender.kind == SenderKind.HEADER && sender.trafficType != null && sender.trafficType != 'P') score -= 30
        if (knownContact) score -= 40
        return ScamVerdict(score.coerceIn(0, 100), if (score > 0) reasons else emptyList())
    }
}
