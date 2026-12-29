package com.msgbee.core

import com.msgbee.core.link.Crypto
import com.msgbee.core.link.LinkSession
import com.msgbee.core.link.Outbox
import com.msgbee.core.link.PhoneHost
import com.msgbee.core.link.PhoneLink
import com.msgbee.core.link.SendStatus
import com.msgbee.core.link.SharePolicy
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A stand-in phone with an invented inbox, for trying the web app without a device.
 * Usage: PhoneSimulator ws://localhost:8787/link [KEY]   (or type "pair KEY" on stdin)
 */
fun main(args: Array<String>) {
    val timer = Executors.newSingleThreadScheduledExecutor()
    val analyzer = Analyzer()
    val now = System.currentTimeMillis()
    var id = 0L
    fun sms(address: String, body: String, minutesAgo: Long, incoming: Boolean = true, read: Boolean = true, contact: Boolean = false) =
        Sms(++id, address, body, now - minutesAgo * 60_000, incoming, read, contact)
            .let { Analyzed(it, analyzer.analyze(it)) }
    val inbox = mutableListOf(
        sms("+919876543210", "Are we still on for lunch on Sunday?", 190, contact = true),
        sms("+919876543210", "Yes! 1 pm at Paradise.", 185, incoming = false),
        sms("+919876543210", "Perfect, I'll book a table 🍛", 12, read = false, contact = true),
        sms("VM-HDFCBK-T", "Rs.2,450.00 debited from a/c XX1234 on today to VPA ravistores@okaxis. Avl Bal Rs 48,210.35", 45, read = false),
        sms("AX-AMAZON-S", "Your package with order 405-1122334-5566778 is out for delivery.", 70),
        sms("AD-ICICIB-T", "482913 is your OTP for txn of INR 1,299.00 on card ending 7003. Do not share it.", 3, read = false),
        sms("JX-TSPDCL-G", "Your electricity bill of Rs 1,870 is due on 5 Jan. Pay on the official app.", 600),
        sms("VM-MYNTRA-P", "Flat 60% off this weekend only. Shop now!", 900),
        sms("+919012345678", "Dear customer your SBI account will be blocked today. Update KYC http://sbi-kyc.xyz/login", 30),
    )

    lateinit var link: PhoneLink
    lateinit var socket: WebSocket
    var sending: CompletableFuture<*> = CompletableFuture.completedFuture(null)
    val outbox = Outbox()

    fun deliverDue() {
        for (item in outbox.takeDue(System.currentTimeMillis())) {
            link.pushOutbox(item)
            println("SEND ${item.to}: ${item.body}")
            timer.schedule({ outbox.update(item.id, SendStatus.SENT)?.let(link::pushOutbox) }, 300, TimeUnit.MILLISECONDS)
            timer.schedule({ outbox.update(item.id, SendStatus.DELIVERED)?.let(link::pushOutbox) }, 900, TimeUnit.MILLISECONDS)
        }
    }

    val host = object : PhoneHost {
        override val deviceName = "Demo phone"
        override val outbox = outbox
        override val policy = SharePolicy()
        override fun recentMessages() = inbox.toList()
        override fun outboxChanged() { timer.execute(::deliverDue) }
        override fun markRead(address: String) = println("READ $address")
        override fun confirmLink(browserName: String, safetyNumber: String) {
            println("SAS $safetyNumber $browserName")
            timer.schedule({ link.approve(); println("APPROVED") }, 1500, TimeUnit.MILLISECONDS)
        }
        override fun sessionChanged(session: LinkSession?) {}
    }
    link = PhoneLink(host) { frame ->
        synchronized(timer) { sending = sending.thenCompose { socket.sendText(frame, true) } }
    }

    val listener = object : WebSocket.Listener {
        val buffer = StringBuilder()
        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                val frame = buffer.toString()
                buffer.clear()
                timer.execute { link.receive(frame) }
            }
            webSocket.request(1)
            return null
        }
    }
    socket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI(args[0]), listener).join()
    timer.scheduleAtFixedRate(::deliverDue, 1, 1, TimeUnit.SECONDS)

    fun pair(code: String) {
        link.pair(code)
        link.connected()
        println("PAIRING ${Crypto.formatCode(Crypto.normalizeCode(code)!!)}")
    }
    args.getOrNull(1)?.let(::pair)
    println("READY")
    generateSequence(::readLine).forEach { line ->
        when {
            line.startsWith("pair ") -> pair(line.removePrefix("pair ").trim())
            line == "newkey" -> pair(Crypto.newLinkCode())
            line == "incoming" -> {
                val item = sms("+919876543210", "On my way!", 0, read = false, contact = true)
                inbox += item
                link.pushMessage(item)
            }
            line == "quit" -> return
        }
    }
    Thread.currentThread().join()
}
