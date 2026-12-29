package com.msgbee.core

data class Analyzed(val sms: Sms, val analysis: Analysis)

data class AccountSummary(val bank: String, val last4: String, val creditCard: Boolean, val balance: Long?, val balanceAt: Long?)

data class MonthSummary(
    val year: Int,
    val month: Int,
    val spent: Long,
    val received: Long,
    val byCategory: List<Pair<SpendCategory, Long>>,
    val topMerchants: List<Pair<String, Long>>,
)

object Insights {
    fun month(items: List<Analyzed>, year: Int, month: Int, zoneOffsetMillis: Long = Day.IST_OFFSET_MS): MonthSummary {
        val txns = items.filter {
            val day = Day.of(it.sms.timestamp, zoneOffsetMillis)
            day.year == year && day.month == month
        }.mapNotNull { it.analysis.transaction }.filterNot { it.cardPayment }
        val debits = txns.filter { it.direction == Direction.DEBIT }
        return MonthSummary(
            year, month,
            spent = debits.sumOf { it.amount },
            received = txns.filter { it.direction == Direction.CREDIT }.sumOf { it.amount },
            byCategory = debits.groupBy { it.spendCategory }.map { e -> e.key to e.value.sumOf { it.amount } }
                .sortedByDescending { it.second },
            topMerchants = debits.filter { it.merchant != null }.groupBy { it.merchant!! }
                .map { e -> e.key to e.value.sumOf { it.amount } }.sortedByDescending { it.second }.take(5),
        )
    }

    fun accounts(items: List<Analyzed>): List<AccountSummary> = items
        .filter { it.analysis.transaction?.account != null && it.analysis.transaction.bank != null }
        .groupBy { it.analysis.transaction!!.bank!! to it.analysis.transaction.account!! }
        .map { (key, list) ->
            val latest = list.filter { it.analysis.transaction!!.balance != null }.maxByOrNull { it.sms.timestamp }
            AccountSummary(
                key.first, key.second, list.any { it.analysis.transaction!!.creditCard },
                latest?.analysis?.transaction?.balance, latest?.sms?.timestamp,
            )
        }.sortedBy { it.bank }

    /** Bills not yet past their date (with a few days' grace), one per biller and date, soonest first. */
    fun upcomingBills(items: List<Analyzed>, today: Day, graceDays: Int = 3): List<Bill> = items
        .sortedByDescending { it.sms.timestamp }
        .mapNotNull { it.analysis.bill }
        .distinctBy { it.biller to it.dueDate }
        .filter { it.dueDate.epochDay() >= today.epochDay() - graceDays }
        .sortedBy { it.dueDate }
}
