package com.msgbee.core

enum class BillKind(val label: String) {
    CREDIT_CARD("Credit card"), ELECTRICITY("Electricity"), MOBILE("Mobile & internet"),
    INSURANCE("Insurance"), LOAN("Loan / EMI"), UTILITY("Gas & water"), OTHER("Bill"),
}

data class Bill(val biller: String, val kind: BillKind, val amount: Long?, val dueDate: Day)

enum class TripKind { TRAIN, FLIGHT, BUS }

data class Trip(val kind: TripKind, val reference: String?, val number: String?, val date: Day?, val time: String?)

enum class OrderStatus(val label: String) {
    PLACED("Order placed"), SHIPPED("Shipped"), OUT_FOR_DELIVERY("Out for delivery"),
    DELIVERED("Delivered"), CANCELLED("Cancelled"),
}

data class Order(val merchant: String, val status: OrderStatus, val orderId: String?)

private fun i(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

object Bills {
    private val dueWords = i("\\b(?:due\\s*(?:date|on|by|:|-)|is\\s+due|due\\s+for|payment\\s+due|pay\\s+(?:by|before)|total\\s+(?:amt|amount)\\s+due|min(?:imum)?\\s+(?:amt|amount)\\s+due|will\\s+be\\s+(?:auto[- ]?)?(?:debited|deducted))")
    private val settled = i("\\b(?:received\\s+(?:your\\s+)?payment|payment\\s+(?:of\\s+.{0,20}?)?(?:received|successful)|thank\\s+you\\s+for\\s+(?:your\\s+)?payment|has\\s+been\\s+paid)\\b")
    private val totalDue = i("(?:total\\s+(?:amt\\.?|amount)\\s+due|total\\s+due|bill\\s+(?:amt|amount))\\D{0,12}?([0-9][0-9,]*(?:\\.\\d{1,2})?)")

    private val kinds = listOf(
        BillKind.CREDIT_CARD to i("credit\\s*card|card\\s+(?:ending|xx)|statement\\s+for.*card"),
        BillKind.ELECTRICITY to i("electricity|power\\s+bill|bescom|tspdcl|apspdcl|msedcl|discom|current\\s+bill"),
        BillKind.LOAN to i("\\bemi\\b|\\bloan\\b"),
        BillKind.INSURANCE to i("premium|policy|insurance|\\blic\\b"),
        BillKind.MOBILE to i("airtel|\\bjio\\b|bsnl|vodafone|broadband|fibre|fiber|postpaid|recharge|mobile\\s+bill"),
        BillKind.UTILITY to i("\\bgas\\b|water\\s+(?:bill|tax)|property\\s+tax"),
    )

    fun parse(sender: Sender, body: String, sentOn: Day): Bill? {
        if (sender.kind == SenderKind.PHONE || sender.trafficType == 'P') return null
        if (settled.containsMatchIn(body)) return null
        val due = dueWords.find(body) ?: return null
        // The date closest after the "due" wording wins; statements also carry a statement date.
        val date = Day.find(body.substring(due.range.first), sentOn) ?: Day.find(body, sentOn) ?: return null
        val amount = totalDue.find(body)?.groupValues?.get(1)?.let(Money::parse)
            ?: Money.withCurrency.find(body)?.groupValues?.get(1)?.let(Money::parse)
        val kind = kinds.firstOrNull { it.second.containsMatchIn(body) }?.first ?: BillKind.OTHER
        return Bill(Banks.nameFor(sender, body) ?: sender.key, kind, amount, date)
    }
}

object Trips {
    private val pnr = i("\\bPNR\\s*(?:no\\.?|number)?\\s*[:\\-]?\\s*([A-Z0-9]{6,10})\\b")
    private val train = i("\\b(?:trn|train)\\s*(?:no\\.?)?\\s*[:\\-]?\\s*(\\d{5})\\b")
    private val flight = i("\\b(?:flight|flt)\\s*(?:no\\.?)?\\s*[:\\-]?\\s*([A-Z0-9]{2}[- ]?\\d{3,4})\\b")
    private val departure = i("\\b(?:DOJ|dep(?:arture|arts)?|on)\\b")
    private val clock = i("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b")

    fun parse(body: String, sentOn: Day): Trip? {
        val ref = pnr.find(body)?.groupValues?.get(1)
        val trainNo = train.find(body)?.groupValues?.get(1)
        val flightNo = flight.find(body)?.groupValues?.get(1)
        val bus = Regex("\\bbus\\b", RegexOption.IGNORE_CASE).containsMatchIn(body) &&
            Regex("\\b(?:ticket|seat|boarding)\\b", RegexOption.IGNORE_CASE).containsMatchIn(body)
        val kind = when {
            flightNo != null -> TripKind.FLIGHT
            trainNo != null -> TripKind.TRAIN
            bus -> TripKind.BUS
            ref != null -> if (body.contains("flight", true)) TripKind.FLIGHT else TripKind.TRAIN
            else -> return null
        }
        val date = departure.findAll(body).firstNotNullOfOrNull { Day.find(body.substring(it.range.first).take(30), sentOn) }
            ?: Day.find(body, sentOn)
        val time = clock.find(body)?.value
        return Trip(kind, ref, flightNo ?: trainNo, date, time)
    }
}

object Orders {
    private val context = i("\\b(?:order|shipment|package|parcel|delivery|awb|consignment)\\b")
    private val statuses = listOf(
        OrderStatus.CANCELLED to i("\\bcancel(?:led|ed)\\b"),
        OrderStatus.OUT_FOR_DELIVERY to i("out\\s+for\\s+delivery|arriving\\s+today|will\\s+be\\s+delivered\\s+today"),
        OrderStatus.DELIVERED to i("\\b(?:was|has\\s+been|is)?\\s*delivered\\b(?!\\s+(?:today|by|on|tomorrow))"),
        OrderStatus.SHIPPED to i("\\b(?:shipped|dispatched|in\\s+transit|on\\s+(?:the|its)\\s+way)\\b"),
        OrderStatus.PLACED to i("\\border\\b.{0,60}\\b(?:placed|confirmed|received)\\b|\\bthank\\s+you\\s+for\\s+(?:your\\s+)?order"),
    )
    private val orderId = i("\\b(?:order|awb|shipment)\\s*(?:id|no\\.?|number|#)?\\s*[:#\\-]?\\s*([A-Z0-9-]*\\d[A-Z0-9-]{4,})")
    private val merchants = listOf("Amazon", "Flipkart", "Myntra", "Meesho", "Ajio", "Nykaa", "Swiggy", "Zomato", "Blinkit", "Zepto", "BigBasket", "Delhivery", "BlueDart", "Ekart", "DTDC", "Croma")

    fun parse(sender: Sender, body: String): Order? {
        if (sender.kind == SenderKind.PHONE || sender.trafficType == 'P' || !context.containsMatchIn(body)) return null
        val status = statuses.firstOrNull { it.second.containsMatchIn(body) }?.first ?: return null
        val merchant = merchants.firstOrNull { body.contains(it, true) || sender.key.contains(it.take(5).uppercase()) } ?: sender.key
        return Order(merchant, status, orderId.find(body)?.groupValues?.get(1))
    }
}
