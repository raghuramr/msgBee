package com.msgbee.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.msgbee.core.Category
import com.msgbee.core.link.LinkSession
import com.msgbee.core.link.Outbox
import com.msgbee.core.link.OutboxItem
import com.msgbee.core.link.SendStatus
import com.msgbee.core.link.SharePolicy
import com.msgbee.core.link.ShareScope
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

class Prefs(context: Context) {
    private val store = context.getSharedPreferences("msgbee", Context.MODE_PRIVATE)

    /** "Always put this sender in X", keyed by Sender.key. */
    var rules: Map<String, Category>
        get() = store.getStringSet("rules", emptySet())!!.mapNotNull { entry ->
            val (key, name) = entry.split('\u0001').takeIf { it.size == 2 } ?: return@mapNotNull null
            Category.entries.firstOrNull { it.name == name }?.let { key to it }
        }.toMap()
        set(value) = store.edit().putStringSet("rules", value.map { "${it.key}\u0001${it.value.name}" }.toSet()).apply()

    var blocked: Set<String>
        get() = store.getStringSet("blocked", emptySet())!!.toSet()
        set(value) = store.edit().putStringSet("blocked", value).apply()

    var policy: SharePolicy
        get() = SharePolicy(
            ShareScope.entries.firstOrNull { it.name == store.getString("scope", null) } ?: ShareScope.EVERYTHING,
            store.getBoolean("shareOtps", false),
        )
        set(value) = store.edit().putString("scope", value.scope.name).putBoolean("shareOtps", value.shareOtps).apply()

    /** Host of the user's own relay, for example "sms.example.com". Always reached over TLS. */
    var server: String
        get() = store.getString("server", "")!!
        set(value) = store.edit().putString("server", value).apply()

    /** -2 means "ask each time", -1 or a subscriptionId picks that SIM. */
    var defaultSim: Int
        get() = store.getInt("defaultSim", -2)
        set(value) = store.edit().putInt("defaultSim", value).apply()

    var hideOtpOnLockScreen: Boolean
        get() = store.getBoolean("hideOtp", true)
        set(value) = store.edit().putBoolean("hideOtp", value).apply()

    /** Link keys are encrypted with a key that cannot leave the phone's secure hardware. */
    var linkSession: LinkSession?
        get() = runCatching {
            val (iv, box) = store.getString("link", null)!!.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, iv))
            LinkSession.fromJson(cipher.doFinal(box).decodeToString())
        }.getOrNull()
        set(value) {
            if (value == null) {
                store.edit().remove("link").commit()
                return
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keystoreKey()) }
            val box = cipher.doFinal(value.toJson().toByteArray())
            val text = listOf(cipher.iv, box).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
            // commit, not apply: the send counter must be on disk before a frame uses it.
            store.edit().putString("link", text).commit()
        }

    private fun keystoreKey(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey("msgbee-link", null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder("msgbee-link", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    val outbox: Outbox by lazy {
        val saved = runCatching {
            Json.parseToJsonElement(store.getString("outbox", "[]")!!).jsonArray.map { element ->
                val o = element.jsonObject
                fun text(name: String) = o.getValue(name).jsonPrimitive.content
                OutboxItem(
                    text("id"), text("to"), text("body"), o.getValue("sendAt").jsonPrimitive.long,
                    SendStatus.valueOf(text("status")), o["error"]?.jsonPrimitive?.content,
                    o.getValue("web").jsonPrimitive.boolean,
                    subscriptionId = o["sub"]?.jsonPrimitive?.content?.toIntOrNull() ?: -1,
                )
            }
        }.getOrDefault(emptyList())
        Outbox(saved) { items ->
            val json = buildJsonArray {
                items.takeLast(300).forEach { item ->
                    addJsonObject {
                        put("id", item.id); put("to", item.to); put("body", item.body); put("sendAt", item.sendAt)
                        put("status", item.status.name); item.error?.let { put("error", it) }; put("web", item.fromWeb)
                        if (item.subscriptionId >= 0) put("sub", item.subscriptionId.toString())
                    }
                }
            }
            store.edit().putString("outbox", json.toString()).commit()
        }
    }
}
