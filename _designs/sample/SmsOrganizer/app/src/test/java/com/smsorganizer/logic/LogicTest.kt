package com.smsorganizer.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LogicTest {
    private val today = LocalDate.of(2026, 12, 7)
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test fun otpPlain() {
        val body = "123456 is your OTP for login. Do not share. -Amazon"
        assertEquals(Category.OTP, Classifier.classify("AX-AMAZON-S", body))
        assertEquals("123456", Extractor.otp(body))
    }

    @Test fun otpIgnoresAmounts() {
        val body = "Your OTP for txn of Rs 5000 at Flipkart is 482913"
        assertEquals(Category.OTP, Classifier.classify("VM-FLPKRT-T", body))
        assertEquals("482913", Extractor.otp(body))
    }

    @Test fun bankTransaction() {
        val body = "Rs.1,250.00 debited from A/c XX1234 on 05-12-26 UPI Ref 123456789012. Bal Rs 9,000"
        assertEquals(Category.TRANSACTIONS, Classifier.classify("AX-HDFCBK-S", body))
        assertEquals(1250.0, Extractor.amount(body)!!, 0.001)
    }

    @Test fun promotion() {
        assertEquals(Category.PROMOTIONS, Classifier.classify("VM-MYNTRA-P", "Flat 50% OFF on all items! Shop now. T&C apply"))
    }

    @Test fun cashbackOfferWithUpiIsPromo() {
        assertEquals(
            Category.PROMOTIONS,
            Classifier.classify("AX-PAYTMB", "Get cashback up to Rs 100 on your first UPI payment. Offer ends soon")
        )
    }

    @Test fun personal() {
        assertEquals(Category.PERSONAL, Classifier.classify("+919876543210", "Hey, dinner tonight?"))
    }

    @Test fun spam() {
        val body = "Congratulations! You have won a lottery of 10 lakh. Click here to claim: bit.ly/xyz"
        assertEquals(Category.SPAM, Classifier.classify("+911234567890", body))
    }

    @Test fun billCard() {
        val body = "Your Airtel postpaid bill of Rs 799.00 is due on 15-12-2026. Pay now."
        val card = Extractor.card("AX-AIRTEL-S", body, today, zone)
        assertNotNull(card)
        assertEquals(CardType.BILL, card!!.type)
        assertEquals(799.0, card.amount!!, 0.001)
        assertEquals(LocalDate.of(2026, 12, 15).atStartOfDay(zone).toInstant().toEpochMilli(), card.dueAt)
        assertEquals("AIRTEL bill", card.title)
    }

    @Test fun travelCard() {
        val body = "PNR: 1234567890. Train 12345 departs 20-12-2026 from NDLS"
        val card = Extractor.card("IRCTC", body, today, zone)
        assertNotNull(card)
        assertEquals(CardType.TRAVEL, card!!.type)
        assertEquals("1234567890", card.ref)
    }

    @Test fun plainChatHasNoCard() {
        assertNull(Extractor.card("+919876543210", "See you on 15-12-2026 at the cafe", today, zone))
    }

    @Test fun yearlessDateRollsForward() {
        assertEquals(LocalDate.of(2027, 1, 5), Extractor.findDate("pay by 5th Jan", 0, today))
        assertEquals(LocalDate.of(2026, 12, 20), Extractor.findDate("due 20 Dec", 0, today))
    }

    @Test fun senderRules() {
        assertTrue(SpamFilter.senderMatches("AX-HDFCBK-S", "hdfcbk"))
        assertTrue(SpamFilter.senderMatches("+919876543210", "98765 43210"))
        assertFalse(SpamFilter.senderMatches("+919876543210", "9999999999"))
        assertTrue(SpamFilter.isBlocked("X", "Big SALE today", emptyList(), listOf("sale")))
    }

    @Test fun senderName() {
        assertEquals("HDFCBK", Classifier.senderName("AX-HDFCBK-S"))
        assertEquals("AMAZON", Classifier.senderName("VM-AMAZON"))
        assertEquals("+919876543210", Classifier.senderName("+919876543210"))
    }
}
