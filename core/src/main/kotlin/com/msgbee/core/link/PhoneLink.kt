package com.msgbee.core.link

import com.msgbee.core.Analyzed
import com.msgbee.core.Category
import java.security.KeyPair
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What a linked browser may see. Spam is never shared, whatever the scope. */
enum class ShareScope { EVERYTHING, PERSONAL_ONLY, SEND_ONLY }

data class SharePolicy(val scope: ShareScope = ShareScope.EVERYTHING, val shareOtps: Boolean = false)

/** The long-lived state of one linked browser. Store it somewhere private; it holds keys. */
data class LinkSession(
    val phoneToWeb: ByteArray,
    val webToPhone: ByteArray,
    val room: String,
    val peerName: String,
    var lastIn: Long = 0,
    var nextOut: Long = 1,
) {
    fun toJson(): String = buildJsonObject {
        put("p2w", Crypto.b64(phoneToWeb)); put("w2p", Crypto.b64(webToPhone)); put("room", room)
        put("peer", peerName); put("lastIn", lastIn); put("nextOut", nextOut)
    }.toString()

    companion object {
        fun fromJson(text: String): LinkSession {
            val o = Json.parseToJsonElement(text).jsonObject
            return LinkSession(
                Crypto.unb64(o.str("p2w")!!), Crypto.unb64(o.str("w2p")!!), o.str("room")!!, o.str("peer")!!,
                o.long("lastIn")!!, o.long("nextOut")!!,
            )
        }
    }
}

private fun JsonObject.str(name: String) = this[name]?.jsonPrimitive?.contentOrNull
private fun JsonObject.long(name: String) = this[name]?.jsonPrimitive?.longOrNull

/** What the link needs from the phone. */
interface PhoneHost {
    val deviceName: String
    val outbox: Outbox
    val policy: SharePolicy
    fun recentMessages(): List<Analyzed>
    /** Called after the outbox gains or loses work, so the alarm can be re-armed. */
    fun outboxChanged()
    fun markRead(address: String) {}
    /** Ask the user; answer with [PhoneLink.approve] or [PhoneLink.reject]. */
    fun confirmLink(browserName: String, safetyNumber: String)
    fun sessionChanged(session: LinkSession?)
    fun now(): Long = System.currentTimeMillis()
}

/**
 * The phone's half of the link protocol, independent of any network library. The caller opens a
 * socket to the relay, calls [connected], feeds every text frame to [receive], and sends
 * whatever [emit] produces. Frames from the relay are treated as hostile.
 */
class PhoneLink(private val host: PhoneHost, private val emit: (String) -> Unit) {
    private var session: LinkSession? = null
    private var pairing: Pairing? = null

    private class Pairing(val authKey: ByteArray, val room: String, val keys: KeyPair) {
        var pending: LinkSession? = null
    }

    val isLinked @Synchronized get() = session != null

    @Synchronized fun restore(saved: LinkSession) { session = saved; pairing = null }

    /** Start linking with a code scanned from the browser, or one the phone generated. */
    @Synchronized
    fun pair(code: String) {
        val secret = requireNotNull(Crypto.normalizeCode(code)) { "That is not a msgBee link key." }.toByteArray()
        session = null
        host.sessionChanged(null)
        pairing = Pairing(
            Crypto.hkdf(secret, SALT, "auth"), Crypto.hex(Crypto.hkdf(secret, SALT, "room")), Crypto.newKeyPair(),
        )
    }

    @Synchronized
    fun connected() {
        val room = session?.room ?: pairing?.room ?: return
        emit(buildJsonObject { put("t", "join"); put("room", room); put("role", "phone") }.toString())
    }

    @Synchronized
    fun receive(text: String) {
        if (text.length > MAX_FRAME) return
        // Anything malformed or forged is dropped; GCM authentication rejects tampering.
        runCatching {
            val frame = Json.parseToJsonElement(text).jsonObject
            when (frame.str("t")) {
                "peer" -> if (frame["present"]?.jsonPrimitive?.contentOrNull == "true") sendHello()
                "hello" -> onHello(frame)
                "msg" -> onMessage(frame)
            }
        }
    }

    private fun sendHello() {
        val p = pairing ?: return
        val iv = Crypto.bytes(12)
        val plain = buildJsonObject {
            put("pub", Crypto.b64(Crypto.rawPublic(p.keys))); put("name", host.deviceName)
        }.toString()
        emit(buildJsonObject {
            put("t", "hello"); put("iv", Crypto.b64(iv))
            put("box", Crypto.b64(Crypto.seal(p.authKey, iv, plain.toByteArray(), "hello|phone")))
        }.toString())
    }

    private fun onHello(frame: JsonObject) {
        val p = pairing ?: return
        if (p.pending != null) return
        val plain = Crypto.open(p.authKey, Crypto.unb64(frame.str("iv")!!), Crypto.unb64(frame.str("box")!!), "hello|web")
        val hello = Json.parseToJsonElement(plain.decodeToString()).jsonObject
        val webPub = Crypto.unb64(hello.str("pub")!!)
        val name = hello.str("name").orEmpty().filter { !it.isISOControl() }.take(60).ifBlank { "Web browser" }
        val salt = Crypto.sha256(Crypto.rawPublic(p.keys) + webPub)
        val master = Crypto.hkdf(Crypto.sharedSecret(p.keys, webPub) + p.authKey, salt, "session")
        p.pending = LinkSession(
            Crypto.hkdf(master, salt, "phone-to-web"), Crypto.hkdf(master, salt, "web-to-phone"),
            Crypto.hex(Crypto.hkdf(master, salt, "room")), name,
        )
        val number = Crypto.hkdf(master, salt, "sas", 4).fold(0L) { acc, b -> acc * 256 + (b.toInt() and 255) } % 1_000_000
        host.confirmLink(name, number.toString().padStart(6, '0'))
    }

    @Synchronized
    fun approve() {
        val next = pairing?.pending ?: return
        session = next
        sendEncrypted(buildJsonObject { put("type", "approved") })
        pairing = null
        host.sessionChanged(next)
        connected()
    }

    @Synchronized
    fun reject() {
        val next = pairing?.pending ?: return
        session = next
        sendEncrypted(buildJsonObject { put("type", "rejected") })
        session = null
        pairing = null
    }

    @Synchronized
    fun unlink() {
        if (session != null) sendEncrypted(buildJsonObject { put("type", "unlinked") })
        session = null
        pairing = null
        host.sessionChanged(null)
    }

    private fun onMessage(frame: JsonObject) {
        val s = session ?: return
        val n = frame.long("n") ?: return
        if (n <= s.lastIn) return // replayed or reordered
        val plain = Crypto.open(s.webToPhone, Crypto.unb64(frame.str("iv")!!), Crypto.unb64(frame.str("box")!!), "msg|w2p|$n")
        s.lastIn = n
        host.sessionChanged(s)
        handle(Json.parseToJsonElement(plain.decodeToString()).jsonObject)
    }

    private fun handle(command: JsonObject) {
        val now = host.now()
        when (command.str("type")) {
            "sync" -> sendSnapshot()
            "send" -> {
                val item = host.outbox.submit(
                    command.str("id")!!, command.str("to")!!, command.str("body")!!,
                    command.long("sendAt") ?: now, now, fromWeb = true,
                )
                pushOutbox(item)
                host.outboxChanged()
            }
            "cancel" -> host.outbox.cancel(command.str("id")!!)?.let { pushOutbox(it); host.outboxChanged() }
            "markRead" -> host.markRead(command.str("address")!!)
            "unlink" -> { session = null; host.sessionChanged(null) }
        }
    }

    private fun visible(item: Analyzed) = item.analysis.category != Category.SPAM && when (host.policy.scope) {
        ShareScope.EVERYTHING -> true
        ShareScope.PERSONAL_ONLY -> item.analysis.category == Category.PERSONAL
        ShareScope.SEND_ONLY -> false
    }

    private fun json(item: Analyzed): JsonObject = buildJsonObject {
        val a = item.analysis
        val hidden = a.otp != null && !host.policy.shareOtps
        put("id", item.sms.id); put("address", item.sms.address); put("ts", item.sms.timestamp)
        put("incoming", item.sms.incoming); put("read", item.sms.read)
        put("category", a.category.name); put("hidden", hidden)
        put("body", if (hidden) HIDDEN_BODY else item.sms.body)
        if (a.otp != null && !hidden) put("otp", a.otp)
        if (a.scam.isSuspicious || a.scam.isScam) putJsonArray("warnings") { a.scam.reasons.forEach { add(it) } }
    }

    private fun json(item: OutboxItem): JsonObject = buildJsonObject {
        put("id", item.id); put("to", item.to); put("body", item.body); put("sendAt", item.sendAt)
        put("status", item.status.name); item.error?.let { put("error", it) }
    }

    private fun sendSnapshot() {
        val messages = host.recentMessages().filter(::visible).sortedBy { it.sms.timestamp }.takeLast(SNAPSHOT_LIMIT)
        // Chunked by size so no frame exceeds what the relay accepts.
        val chunks = mutableListOf(mutableListOf<JsonObject>())
        var size = 0
        messages.map(::json).forEach {
            val length = it.toString().toByteArray().size
            if (size + length > CHUNK_BYTES && chunks.last().isNotEmpty()) { chunks += mutableListOf<JsonObject>(); size = 0 }
            chunks.last() += it
            size += length
        }
        chunks.forEachIndexed { index, chunk ->
            sendEncrypted(buildJsonObject {
                put("type", "snapshot"); put("first", index == 0); put("device", host.deviceName)
                put("messages", buildJsonArray { chunk.forEach { add(it) } })
                putJsonArray("outbox") { if (index == 0) host.outbox.all().takeLast(100).forEach { addJsonObject { json(it).forEach { (k, v) -> put(k, v) } } } }
            })
        }
    }

    @Synchronized
    fun pushMessage(item: Analyzed) {
        if (session != null && visible(item)) sendEncrypted(buildJsonObject { put("type", "message"); put("message", json(item)) })
    }

    @Synchronized
    fun pushOutbox(item: OutboxItem) {
        if (session != null) sendEncrypted(buildJsonObject { put("type", "outbox"); put("item", json(item)) })
    }

    private fun sendEncrypted(payload: JsonObject) {
        val s = session ?: return
        val n = s.nextOut++
        // Persist before sending so a counter is never reused after a restart.
        if (pairing == null) host.sessionChanged(s)
        val iv = Crypto.bytes(12)
        emit(buildJsonObject {
            put("t", "msg"); put("n", n); put("iv", Crypto.b64(iv))
            put("box", Crypto.b64(Crypto.seal(s.phoneToWeb, iv, payload.toString().toByteArray(), "msg|p2w|$n")))
        }.toString())
    }

    companion object {
        private val SALT = "msgbee-link-v1".toByteArray()
        const val HIDDEN_BODY = "Verification code hidden. Read it on your phone."
        private const val MAX_FRAME = 256 * 1024
        private const val CHUNK_BYTES = 90 * 1024
        private const val SNAPSHOT_LIMIT = 500
    }
}
