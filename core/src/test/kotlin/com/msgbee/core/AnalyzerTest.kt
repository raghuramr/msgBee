package com.msgbee.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** All messages here are invented, modelled on the shapes Indian banks and services use. */
class AnalyzerTest {
    // 2026-12-20 12:00 IST
    private val now = 1_797_748_200_000L
    private fun sms(address: String, body: String, contact: Boolean = false, at: Long = now) =
        Sms(1, address, body, at, knownContact = contact)
    private fun analyze(address: String, body: String, contact: Boolean = false) =
        Analyzer().analyze(sms(address, body, contact))

    @Test fun parsesDltHeaders() {
        val s = Sender.parse("VM-HDFCBK-T")
        assertEquals(SenderKind.HEADER, s.kind)
        assertEquals("HDFCBK", s.key)
        assertEquals('T', s.trafficType)
        assertEquals("HDFCBK", Sender.parse("AD-HDFCBK").key)
        assertEquals("9876543210", Sender.parse("+91 98765 43210").key)
        assertEquals(SenderKind.SHORTCODE, Sender.parse("56161").kind)
        assertEquals(SenderKind.OTHER, Sender.parse("Amma").kind)
    }

    @Test fun findsOtpCodes() {
        assertEquals("482913", analyze("AX-AMAZON-T", "482913 is your Amazon OTP. Do not share it with anyone.").otp)
        assertEquals("5521", analyze("JD-SWIGGY-S", "Your verification code is 5521. Valid for 10 minutes.").otp)
        assertEquals("903114", analyze("VM-HDFCBK-T", "OTP for txn of Rs 4,999.00 on card ending 4321 is 903114. Never share your OTP.").otp)
        assertEquals("123456", analyze("GOOGLE", "G-123456 is your Google verification code.").otp)
    }

    @Test fun otpWarningsInBankAlertsAreNotCodes() {
        val a = analyze("VM-HDFCBK-T", "Rs.500.00 debited from a/c XX1234 on 20-12-26. Never share OTP. Call 18002586161 if not you.")
        assertNull(a.otp)
        assertEquals(Category.TRANSACTIONS, a.category)
    }

    @Test fun otpMessagesAreNotSpending() {
        val a = analyze("VM-HDFCBK-T", "OTP for txn of Rs 4,999.00 on card ending 4321 is 903114.")
        assertEquals(Category.OTP, a.category)
        assertNull(a.transaction)
    }

    @Test fun readsUpiDebitWithoutCurrencySymbol() {
        val t = assertNotNull(analyze("BZ-SBIUPI-S", "Dear UPI user A/C X8890 debited by 250.0 on date 20Dec26 trf to RAVI STORES Refno 634512345678. -SBI").transaction)
        assertEquals(25_000, t.amount)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("8890", t.account)
        assertEquals("SBI", t.bank)
        assertEquals("RAVI STORES", t.merchant)
        assertEquals(Channel.UPI, t.channel)
    }

    @Test fun readsCardSpendAndIgnoresLimit() {
        val t = assertNotNull(analyze("AD-ICICIB-S", "INR 1,249.00 spent on ICICI Bank Credit Card XX7003 on 19-Dec-26 at SWIGGY. Avl Lmt: INR 88,751.00").transaction)
        assertEquals(124_900, t.amount)
        assertTrue(t.creditCard)
        assertEquals("SWIGGY", t.merchant)
        assertEquals(SpendCategory.FOOD, t.spendCategory)
        assertNull(t.balance)
    }

    @Test fun readsSalaryCreditWithBalance() {
        val t = assertNotNull(analyze("VK-AXISBK-T", "INR 85,000.00 credited to A/c no. XX4410 on 01-12-26 by NEFT from ACME PVT LTD. Avl Bal INR 1,23,456.78").transaction)
        assertEquals(Direction.CREDIT, t.direction)
        assertEquals(8_500_000, t.amount)
        assertEquals(12_345_678, t.balance)
        assertEquals("₹1,23,456.78", Money.format(t.balance!!))
    }

    @Test fun iciciStyleDebitNamesThePayee() {
        val t = assertNotNull(analyze("AD-ICICIT-S", "ICICI Bank Acct XX321 debited for Rs 500.00 on 19-Dec-26; KIRAN credited. UPI:634599990000.").transaction)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("KIRAN", t.merchant)
    }

    @Test fun failedAndUpcomingPaymentsAreNotTransactions() {
        assertNull(analyze("VM-HDFCBK-T", "Txn of Rs 900 on card ending 4321 was declined.").transaction)
        assertNull(analyze("VM-HDFCBK-S", "Rs 1,499 will be debited from a/c XX1234 on 25-12-26 for NETFLIX.").transaction)
        assertNull(analyze("VM-HDFCBK-T", "Your transaction of Rs 75 from a/c XX1234 failed.").transaction)
    }

    @Test fun promotionalHeaderIsNeverMoney() {
        val a = analyze("VM-PAYTMB-P", "Rs 500 credited as cashback to your wallet! Shop now.")
        assertNull(a.transaction)
        assertEquals(Category.PROMOTIONS, a.category)
    }

    @Test fun findsBillsAndDueDates() {
        val bill = assertNotNull(analyze("AD-HDFCBK-S", "HDFC Bank Credit Card XX4321 statement: Total amount due Rs.12,340.00, Min amt due Rs.620.00, due date 05-01-27.").bill)
        assertEquals(1_234_000, bill.amount)
        assertEquals(Day(2027, 1, 5), bill.dueDate)
        assertEquals(BillKind.CREDIT_CARD, bill.kind)
        val power = assertNotNull(analyze("JX-TSPDCL-G", "Your electricity bill of Rs 1,870 is due on 2 Jan. Pay on the official app.").bill)
        assertEquals(Day(2027, 1, 2), power.dueDate)
        assertNull(analyze("AD-HDFCBK-S", "We have received your payment of Rs 12,340 towards your credit card. Next due date 05-02-27.").bill)
    }

    @Test fun readsTrainAndFlightTickets() {
        val train = assertNotNull(analyze("VK-IRCTCi-S", "PNR:4521889900,TRN:12713,DOJ:28-12-26,SL,SC-BZA,DP:06:10, B2 41").trip)
        assertEquals(TripKind.TRAIN, train.kind)
        assertEquals("4521889900", train.reference)
        assertEquals(Day(2026, 12, 28), train.date)
        val flight = assertNotNull(analyze("VM-INDIGO-S", "IndiGo PNR ABC12D: Flight 6E 2134 HYD-DEL on 03 Jan 2027 departs 18:40.").trip)
        assertEquals(TripKind.FLIGHT, flight.kind)
        assertEquals("18:40", flight.time)
    }

    @Test fun tracksDeliveries() {
        val a = analyze("AX-AMAZON-S", "Your package with order 405-1122334-5566778 is out for delivery.")
        assertEquals(OrderStatus.OUT_FOR_DELIVERY, a.order?.status)
        assertEquals("Amazon", a.order?.merchant)
        assertEquals(Category.ORDERS, a.category)
    }

    @Test fun flagsCommonIndianScams() {
        val kyc = analyze("+919012345678", "Dear customer your SBI account will be blocked today. Update KYC http://sbi-kyc.xyz/login")
        assertTrue(kyc.scam.isScam, kyc.scam.toString())
        assertEquals(Category.SPAM, kyc.category)
        val power = analyze("9012345678", "Your electricity will be disconnected tonight 9.30pm. Call officer 9876501234 immediately.")
        assertTrue(power.scam.isScam, power.scam.toString())
        val apk = analyze("+919012345678", "Your challan is pending. Download http://x.in/challan.apk")
        assertTrue(apk.scam.isScam)
        assertTrue(analyze("9012345678", "Congratulations! You have won KBC lottery. Claim your prize bit.ly/abc").scam.isScam)
    }

    @Test fun ordinaryMessagesStayOutOfSpam() {
        assertEquals(Category.PERSONAL, analyze("+919876543210", "I paid Rs 500 for the tickets, call me today").category)
        assertNull(analyze("+919876543210", "I paid Rs 500 for the tickets").transaction)
        assertEquals(0, analyze("Amma", "Come home today", contact = true).scam.score)
        assertEquals(Category.PERSONAL, analyze("+919876543210", "Big sale at the shop", contact = true).category)
    }

    @Test fun userRulesWin() {
        val analyzer = Analyzer(rules = mapOf("HDFCBK" to Category.PROMOTIONS))
        assertEquals(Category.PROMOTIONS, analyzer.analyze(sms("VM-HDFCBK-T", "Rs 5 debited from a/c XX1111")).category)
    }

    @Test fun monthlyInsightsSkipCardBillPayments() {
        val analyzer = Analyzer()
        val items = listOf(
            sms("AD-ICICIB-S", "INR 1,000 spent on ICICI Bank Credit Card XX7003 at SWIGGY."),
            sms("VM-HDFCBK-T", "Rs.2,000 debited from a/c XX1234 at ATM. Avl Bal Rs 8,000"),
            sms("AD-ICICIB-S", "Payment of Rs 1,000 has been received on your ICICI Bank Credit Card XX7003."),
        ).map { Analyzed(it, analyzer.analyze(it)) }
        val summary = Insights.month(items, 2026, 12)
        assertEquals(300_000, summary.spent)
        assertEquals(0, summary.received)
        assertEquals(SpendCategory.CASH, summary.byCategory.first().first)
        assertEquals(800_000, Insights.accounts(items).first { it.last4 == "1234" }.balance)
    }

    @Test fun civilDatesRoundTrip() {
        for (n in -1000L..30_000L step 37) {
            val day = Day.of(n * 86_400_000L, 0)
            assertEquals(n, day.epochDay())
        }
    }
}
