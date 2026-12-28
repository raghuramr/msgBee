package com.msgbee.core

import com.msgbee.core.backup.Backup
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BackupTest {
    private val fixed = object : SecureRandom() { override fun nextBytes(b: ByteArray) { for (i in b.indices) b[i] = (i * 31 + 7).toByte() } }

    @Test fun roundTripsPayload() {
        val pw = "correct horse battery staple".toCharArray()
        val packed = Backup.pack("""{"hello":"world"}""", pw.copyOf(), fixed)
        assertEquals("""{"hello":"world"}""", Backup.unpack(packed, pw.copyOf()))
    }

    @Test fun wrongPasswordFails() {
        val packed = Backup.pack("""{"x":1}""", "right".toCharArray(), fixed)
        val e = assertFailsWith<IllegalArgumentException> { Backup.unpack(packed, "wrong".toCharArray()) }
        assertTrue("password" in e.message!!.lowercase(), "message was: ${e.message}")
    }

    @Test fun tampersAreDetected() {
        val packed = Backup.pack("""{"ok":true}""", "pw".toCharArray(), fixed)
        packed[packed.size - 1] = (packed[packed.size - 1].toInt() xor 1).toByte()
        assertFailsWith<IllegalArgumentException> { Backup.unpack(packed, "pw".toCharArray()) }
    }

    @Test fun rejectsForeignFiles() {
        val e = assertFailsWith<IllegalArgumentException> { Backup.unpack(ByteArray(64), "pw".toCharArray()) }
        assertTrue("msgBee backup" in e.message!!, e.message)
    }
}
