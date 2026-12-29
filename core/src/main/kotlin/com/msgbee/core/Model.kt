package com.msgbee.core

enum class Category(val label: String) {
    PERSONAL("Personal"),
    TRANSACTIONS("Transactions"),
    OTP("OTPs"),
    ORDERS("Orders & Travel"),
    UPDATES("Updates"),
    PROMOTIONS("Promotions"),
    SPAM("Spam"),
}

/** One SMS as it sits in the phone's message store. */
data class Sms(
    val id: Long,
    val address: String,
    val body: String,
    val timestamp: Long,
    val incoming: Boolean = true,
    val read: Boolean = true,
    val knownContact: Boolean = false,
    val subscriptionId: Int = -1,
    /** Absolute path to an image attachment, if this was an MMS. */
    val attachmentPath: String? = null,
)

/** Everything msgBee understood about a message. Computed on the device, never sent anywhere to be computed. */
data class Analysis(
    val category: Category,
    val otp: String? = null,
    val transaction: Transaction? = null,
    val bill: Bill? = null,
    val trip: Trip? = null,
    val order: Order? = null,
    val scam: ScamVerdict = ScamVerdict.SAFE,
)
