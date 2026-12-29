package com.msgbee.core

import com.msgbee.core.link.Crypto
import com.msgbee.core.link.Outbox
import com.msgbee.core.link.SendStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class LinkTest {
    private val now = 1_797_748_200_000L
    private fun Outbox.web(id: String, to: String = "+91 98765 43210", at: Long = now) =
        submit("request-$id", to, "hello", at, now, fromWeb = true)

    @Test fun linkKeysAreForgivingToTypeButStrictlySized() {
        val code = Crypto.newLinkCode()
        assertEquals(code, Crypto.normalizeCode(Crypto.formatCode(code).lowercase()))
        assertEquals("0011000000000000", Crypto.normalizeCode("oOiL-0000-0000-0000"))
        assertNull(Crypto.normalizeCode("ABCD"))
        assertNotEquals(code, Crypto.newLinkCode())
    }

    @Test fun tamperedFramesAreRejected() {
        val key = Crypto.bytes(32)
        val iv = Crypto.bytes(12)
        val box = Crypto.seal(key, iv, "send".toByteArray(), "msg|w2p|1")
        assertFailsWith<Exception> { Crypto.open(key, iv, box, "msg|w2p|2") }
        box[0] = (box[0] + 1).toByte()
        assertFailsWith<Exception> { Crypto.open(key, iv, box, "msg|w2p|1") }
    }

    @Test fun rejectsPointsOffTheCurve() {
        val bad = ByteArray(65).also { it[0] = 4; it[32] = 1; it[64] = 1 }
        assertFailsWith<IllegalArgumentException> { Crypto.sharedSecret(Crypto.newKeyPair(), bad) }
    }

    @Test fun repeatedRequestsSendOnce() {
        val box = Outbox()
        box.web("0001"); box.web("0001")
        assertEquals(1, box.takeDue(now).size)
        assertEquals(0, box.takeDue(now).size)
    }

    @Test fun webCannotReachShortCodesOrFlood() {
        val box = Outbox(perHour = 2)
        assertEquals(SendStatus.FAILED, box.web("short", "56161").status)
        assertEquals(SendStatus.FAILED, box.web("ussd", "*123#").status)
        box.web("0001"); box.web("0002")
        assertEquals("Hourly web sending limit reached.", box.web("0003").error)
        // A different hour is still open for scheduling.
        assertEquals(SendStatus.SCHEDULED, box.web("0004", at = now + 7_200_000).status)
    }

    @Test fun scheduledItemsWaitAndCanBeCancelled() {
        val box = Outbox()
        box.web("later", at = now + 60_000)
        assertEquals(0, box.takeDue(now).size)
        assertEquals(now + 60_000, box.nextDueAt())
        assertEquals(SendStatus.CANCELLED, box.cancel("request-later")?.status)
        assertEquals(0, box.takeDue(now + 120_000).size)
    }

    @Test fun lateReportsDoNotMoveStatusBackwards() {
        val box = Outbox()
        box.web("0001"); box.takeDue(now)
        box.update("request-0001", SendStatus.DELIVERED)
        assertEquals(SendStatus.DELIVERED, box.update("request-0001", SendStatus.SENT)?.status)
    }
}
