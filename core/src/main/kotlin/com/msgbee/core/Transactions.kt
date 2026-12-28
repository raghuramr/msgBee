package com.msgbee.core

enum class Direction { DEBIT, CREDIT }

enum class Channel(val label: String) { UPI("UPI"), CARD("Card"), ATM("ATM"), BANK_TRANSFER("Bank transfer"), OTHER("Other") }

enum class SpendCategory(val label: String) {
    FOOD("Food & dining"), GROCERIES("Groceries"), SHOPPING("Shopping"), TRAVEL("Travel & cabs"), FUEL("Fuel"),
    BILLS("Bills & recharges"), HEALTH("Health"), ENTERTAINMENT("Entertainment"), CASH("Cash"),
    TRANSFER("Transfers"), OTHER("Other"),
}

data class Transaction(
    val amount: Long,
    val direction: Direction,
    val bank: String?,
    /** Last digits of the account or card. */
    val account: String?,
    val creditCard: Boolean,
    val merchant: String?,
    val channel: Channel,
    val balance: Long?,
    val spendCategory: SpendCategory,
    /** Money moving to the user's own card dues: left out of spend and income totals. */
    val cardPayment: Boolean,
)

object Transactions {
    private val notCompleted = Regex(
        "\\b(?:failed|declined|unsuccessful|not\\s+(?:be\\s+)?(?:processed|successful|completed)|could\\s+not|" +
            "will\\s+be\\s+(?:auto[- ]?)?(?:debited|deducted|credited)|has\\s+requested|requested\\s+money|" +
            "request\\s+(?:for|of)\\s+(?:rs|inr|₹)|is\\s+due|will\\s+expire|pre-?approved|eligible\\s+for)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val debitVerb = Regex("\\b(?:debited|spent|withdrawn|paid|sent|deducted|purchase[d]?|txn of)\\b", RegexOption.IGNORE_CASE)
    private val creditVerb = Regex("\\b(?:credited|received|deposited|refund(?:ed)?|reversed)\\b", RegexOption.IGNORE_CASE)
    private val accountRef = Regex(
        "\\b(?:a/c|a\\\\c|ac|acct|account)\\b\\.?\\s*(?:no\\.?\\s*)?(?:ending\\s*(?:with|in)?\\s*)?[x*.]*\\s*(\\d{3,6})\\b",
        RegexOption.IGNORE_CASE,
    )
    private val cardRef = Regex(
        "\\bcard\\b\\s*(?:no\\.?\\s*)?(?:ending\\s*(?:with|in)?\\s*)?[x*.]*\\s*(\\d{4})\\b", RegexOption.IGNORE_CASE,
    )
    private val balanceRef = Regex(
        "\\b(?:avl|avail(?:able)?|clear|closing|a/c)?\\.?\\s*bal(?:ance)?\\b\\.?\\s*(?:is|:|-)?\\s*(?:rs\\.?|inr|₹)?\\s*:?\\s*([0-9][0-9,]*(?:\\.\\d{1,2})?)",
        RegexOption.IGNORE_CASE,
    )
    private val notTheAmount = Regex("(?:bal(?:ance)?|limit|lmt|due|cashback|upto|up to)\\s*(?:is|of|:|-)?\\s*$", RegexOption.IGNORE_CASE)
    private val vpa = Regex("\\b([a-z0-9][a-z0-9._-]{1,}@[a-z]{2,})\\b", RegexOption.IGNORE_CASE)
    private const val NAME = "([A-Za-z0-9][A-Za-z0-9 &'._*-]{1,38}?)"
    private const val NAME_END = "(?=\\s+(?:on|via|ref|refno|upi|for|using|avl|credited|bal)\\b|\\s*[.,;(]|\\s+-|$)"
    private val debitMerchant = listOf(
        Regex("\\b(?:trf to|transfer(?:red)? to|paid to|sent to)\\s+$NAME$NAME_END", RegexOption.IGNORE_CASE),
        Regex("\\bat\\s+$NAME$NAME_END", RegexOption.IGNORE_CASE),
        Regex(";\\s*$NAME\\s+credited\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:to|towards)\\s+(?!your\\b|a/c|acct|account)$NAME$NAME_END", RegexOption.IGNORE_CASE),
    )
    private val creditMerchant = Regex("\\b(?:from|by)\\s+(?!your\\b|a/c|acct|account|rs|inr)$NAME$NAME_END", RegexOption.IGNORE_CASE)

    private val categories: List<Pair<SpendCategory, Regex>> = listOf(
        SpendCategory.FOOD to "swiggy|zomato|restaurant|cafe|hotel|dominos|pizza|mcdonald|kfc|starbucks|eatclub",
        SpendCategory.GROCERIES to "bigbasket|blinkit|zepto|instamart|dmart|jiomart|grofers|supermarket|kirana|ratnadeep",
        SpendCategory.SHOPPING to "amazon|flipkart|myntra|ajio|meesho|nykaa|croma|reliance ?digital|lifestyle|westside|decathlon",
        SpendCategory.FUEL to "petrol|fuel|hpcl|iocl|bpcl|indian ?oil|hp pay|shell",
        SpendCategory.TRAVEL to "irctc|uber|\\bola\\b|rapido|indigo|air ?india|spicejet|redbus|makemytrip|goibibo|metro|fastag|apsrtc|tsrtc",
        SpendCategory.BILLS to "electricity|bescom|tspdcl|apspdcl|airtel|\\bjio\\b|bsnl|\\bvi\\b|recharge|broadband|insurance|\\blic\\b|\\bemi\\b|gas",
        SpendCategory.HEALTH to "apollo|pharm|medplus|hospital|clinic|diagnostic|1mg|netmeds",
        SpendCategory.ENTERTAINMENT to "netflix|hotstar|spotify|bookmyshow|prime video|\\bpvr\\b|inox|youtube",
    ).map { it.first to Regex(it.second, RegexOption.IGNORE_CASE) }

    fun parse(sender: Sender, body: String): Transaction? {
        // A header marked promotional can never report real money movement.
        if (sender.trafficType == 'P' || notCompleted.containsMatchIn(body)) return null
        val debit = debitVerb.find(body)
        val credit = creditVerb.find(body)
        val verb = listOfNotNull(debit, credit).minByOrNull { it.range.first } ?: return null

        val account = accountRef.find(body)?.groupValues?.get(1)?.takeLast(4)
        val card = cardRef.find(body)?.groupValues?.get(1)
        val upi = vpa.find(body)?.groupValues?.get(1)
        val mentionsUpi = body.contains("upi", ignoreCase = true) || upi != null
        // Without an account, card or UPI trail a person texting "I paid Rs 500" is not a bank alert.
        if (account == null && card == null && !mentionsUpi && !sender.isBusiness) return null
        if (sender.kind == SenderKind.PHONE) return null

        val amounts = (Money.withCurrency.findAll(body) + Money.afterVerb.findAll(body))
            .filterNot { notTheAmount.containsMatchIn(body.substring(0, it.range.first).takeLast(16)) }
            .toList()
        val amountHit = amounts.minByOrNull { kotlin.math.abs(it.range.first - verb.range.first) } ?: return null
        val amount = Money.parse(amountHit.groupValues[1])?.takeIf { it > 0 } ?: return null

        val direction = if (verb === debit) Direction.DEBIT else Direction.CREDIT
        val creditCard = card != null && body.contains("credit card", ignoreCase = true)
        val cardPayment = direction == Direction.CREDIT && body.contains("credit card", ignoreCase = true) &&
            Regex("\\b(?:payment|received)\\b", RegexOption.IGNORE_CASE).containsMatchIn(body)
        val channel = when {
            Regex("\\batm\\b|withdrawn", RegexOption.IGNORE_CASE).containsMatchIn(body) -> Channel.ATM
            mentionsUpi -> Channel.UPI
            card != null -> Channel.CARD
            Regex("\\b(?:neft|imps|rtgs)\\b", RegexOption.IGNORE_CASE).containsMatchIn(body) -> Channel.BANK_TRANSFER
            else -> Channel.OTHER
        }
        val merchant = if (channel == Channel.ATM) null else {
            val named = if (direction == Direction.DEBIT) {
                debitMerchant.firstNotNullOfOrNull { it.find(body)?.groupValues?.get(1) }
            } else {
                creditMerchant.find(body)?.groupValues?.get(1)
            }
            tidy(named) ?: upi
        }
        val spendCategory = when {
            channel == Channel.ATM -> SpendCategory.CASH
            else -> categories.firstOrNull { it.second.containsMatchIn(merchant ?: body) }?.first
                ?: if (channel == Channel.UPI || channel == Channel.BANK_TRANSFER) SpendCategory.TRANSFER else SpendCategory.OTHER
        }
        return Transaction(
            amount = amount, direction = direction, bank = Banks.nameFor(sender, body),
            account = card ?: account, creditCard = creditCard, merchant = merchant, channel = channel,
            balance = balanceRef.find(body)?.groupValues?.get(1)?.let(Money::parse),
            spendCategory = spendCategory, cardPayment = cardPayment,
        )
    }

    private fun tidy(name: String?): String? = name?.trim(' ', '.', '-', '_', '*')
        ?.takeIf { it.length >= 2 && !it.matches(Regex("(?i)\\d+|your.*|the .*")) }
}
