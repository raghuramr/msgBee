package com.msgbee.app.backup

import android.content.Context
import android.net.Uri
import com.msgbee.app.MsgBeeApp
import com.msgbee.app.bee
import com.msgbee.core.backup.Backup
import com.msgbee.core.link.OutboxItem
import com.msgbee.core.link.SendStatus
import com.msgbee.core.link.ShareScope
import com.msgbee.core.link.SharePolicy
import kotlinx.serialization.json.*

/**
 * Collects all msgBee-specific settings into one JSON document that encrypted backups wrap, and
 * applies a decoded document back onto preferences. Does NOT include the SMS messages themselves —
 * those stay in Android's built-in SMS database, where Android's own cloud backup covers them if
 * the user wants it.
 */
object BackupRepo {
    private const val SCHEMA = 1
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true }

    fun snapshot(context: Context): String {
        val prefs = context.bee.prefs
        val root = buildJsonObject {
            put("schema", SCHEMA)
            put("savedAt", System.currentTimeMillis())
            put("hideOtpOnLockScreen", prefs.hideOtpOnLockScreen)
            put("defaultSim", prefs.defaultSim)
            put("blocked", JsonArray(prefs.blocked.sorted().map(::JsonPrimitive)))
            put("rules", JsonObject(prefs.rules.mapValues { JsonPrimitive(it.value.name) }))
            put("policy", JsonObject(mapOf(
                "scope" to JsonPrimitive(prefs.policy.scope.name),
                "shareOtps" to JsonPrimitive(prefs.policy.shareOtps),
            )))
            put("outbox", JsonArray(prefs.outbox.all().map { item ->
                buildJsonObject {
                    put("id", item.id); put("to", item.to); put("body", item.body)
                    put("sendAt", item.sendAt); put("status", item.status.name)
                    item.error?.let { put("error", it) }
                    if (item.subscriptionId >= 0) put("sub", item.subscriptionId)
                }
            }))
        }
        return json.encodeToString(JsonElement.serializer(), root)
    }

    /** Returns a short list of what the restore will change, so the user can confirm. */
    fun applySummary(payload: String): List<String> {
        val obj = json.parseToJsonElement(payload).jsonObject
        val lines = mutableListOf<String>()
        obj["blocked"]?.jsonArray?.size?.let { if (it > 0) lines += "$it blocked senders" }
                obj["rules"]?.jsonObject?.size?.let { if (it > 0) lines += "$it sender categories" }
        obj["outbox"]?.jsonArray?.size?.let { if (it > 0) lines += "$it scheduled or failed messages" }
        obj["policy"]?.let { lines += "web-link sharing settings" }
        if (lines.isEmpty()) lines += "no stored settings (the backup is empty)"
        return lines
    }

    fun apply(context: Context, payload: String) {
        val prefs = context.bee.prefs
        val obj = json.parseToJsonElement(payload).jsonObject
        obj["hideOtpOnLockScreen"]?.jsonPrimitive?.booleanOrNull?.let { prefs.hideOtpOnLockScreen = it }
        obj["defaultSim"]?.jsonPrimitive?.intOrNull?.let { prefs.defaultSim = it }
        obj["blocked"]?.jsonArray?.map { it.jsonPrimitive.content }?.let { prefs.blocked = it.toSet() }
        obj["rules"]?.jsonObject?.let { m ->
            prefs.rules = m.mapValues { com.msgbee.core.Category.valueOf(it.value.jsonPrimitive.content) }
        }
        obj["policy"]?.jsonObject?.let { p ->
            prefs.policy = SharePolicy(
                scope = ShareScope.valueOf(p.getValue("scope").jsonPrimitive.content),
                shareOtps = p["shareOtps"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }
        obj["outbox"]?.jsonArray?.let { arr ->
            val restored = arr.map { el ->
                val o = el.jsonObject
                OutboxItem(
                    id = o.getValue("id").jsonPrimitive.content,
                    to = o.getValue("to").jsonPrimitive.content,
                    body = o.getValue("body").jsonPrimitive.content,
                    sendAt = o.getValue("sendAt").jsonPrimitive.long,
                    status = SendStatus.valueOf(o.getValue("status").jsonPrimitive.content),
                    error = o["error"]?.jsonPrimitive?.content,
                    fromWeb = false,
                    subscriptionId = o["sub"]?.jsonPrimitive?.intOrNull ?: -1,
                )
            }
            // Preserve items whose id isn't in the restore, so a partial backup doesn't drop live work.
            val existing = prefs.outbox.all().associateBy { it.id }
            val merged = (restored.associateBy { it.id } + existing.filterKeys { k -> restored.none { it.id == k } }).values.toList()
            prefs.outbox.replace(merged)
        }
    }

    fun readAll(context: Context, uri: Uri): ByteArray =
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Could not open the file.")

    fun writeAll(context: Context, uri: Uri, bytes: ByteArray) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
            ?: throw IllegalStateException("Could not write to the file.")
    }

    fun suggestedFileName(): String {
        val now = java.time.LocalDate.now().toString()
        return "msgBee-backup-$now.bee"
    }

    @JvmStatic fun pack(context: Context, password: CharArray): ByteArray =
        Backup.pack(snapshot(context), password)

    @JvmStatic fun unpack(bytes: ByteArray, password: CharArray): String = Backup.unpack(bytes, password)
}
