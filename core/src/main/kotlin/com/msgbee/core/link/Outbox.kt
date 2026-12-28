package com.msgbee.core.link

enum class SendStatus { SCHEDULED, SENDING, SENT, DELIVERED, FAILED, CANCELLED }

data class OutboxItem(
    val id: String,
    val to: String,
    val body: String,
    val sendAt: Long,
    val status: SendStatus = SendStatus.SCHEDULED,
    val error: String? = null,
    val fromWeb: Boolean = false,
    /** -1 for the phone's default SIM, else a SubscriptionManager id. */
    val subscriptionId: Int = -1,
)

/**
 * Scheduled and remotely requested messages. The phone enforces these limits itself, so a stolen
 * web session still cannot blast messages or dial premium short codes.
 */
class Outbox(
    initial: List<OutboxItem> = emptyList(),
    private val perHour: Int = 30,
    private val perDay: Int = 200,
    private val onChange: (List<OutboxItem>) -> Unit = {},
) {
    private val items = LinkedHashMap<String, OutboxItem>().apply { initial.forEach { put(it.id, it) } }

    @Synchronized fun all(): List<OutboxItem> = items.values.toList()

    /** Replace every item with [list]. Used by backup restore. */
    @Synchronized fun replace(list: List<OutboxItem>) {
        items.clear()
        list.forEach { items[it.id] = it }
        changed()
    }
    @Synchronized fun get(id: String) = items[id]

    /** Repeating an id returns the existing item, so a retried request never sends twice. */
    @Synchronized
    fun submit(id: String, to: String, body: String, sendAt: Long, now: Long, fromWeb: Boolean, subscriptionId: Int = -1): OutboxItem {
        items[id]?.let { return it }
        require(id.length in 8..64) { "bad id" }
        val number = to.replace(Regex("[\\s()-]"), "")
        val at = maxOf(sendAt, now)
        val problem = when {
            !number.matches(Regex("\\+?\\d{3,15}")) -> "Not a phone number."
            fromWeb && number.removePrefix("+").length < 10 -> "Short codes can only be messaged from the phone."
            body.isBlank() -> "Message is empty."
            body.length > 1600 -> "Message is too long."
            at > now + YEAR_MS -> "Cannot schedule more than a year ahead."
            fromWeb && webNear(at, HOUR_MS) >= perHour -> "Hourly web sending limit reached."
            fromWeb && webNear(at, DAY_MS) >= perDay -> "Daily web sending limit reached."
            else -> null
        }
        val item = OutboxItem(
            id, number, body, at,
            if (problem == null) SendStatus.SCHEDULED else SendStatus.FAILED, problem, fromWeb,
            subscriptionId = subscriptionId,
        )
        // Rejected requests are reported back but not kept.
        if (problem == null) { items[id] = item; changed() }
        return item
    }

    private fun webNear(at: Long, window: Long) = items.values.count {
        it.fromWeb && it.status != SendStatus.CANCELLED && kotlin.math.abs(it.sendAt - at) < window
    }

    /** Claims everything due now; each item is handed out once. */
    @Synchronized
    fun takeDue(now: Long): List<OutboxItem> {
        val due = items.values.filter { it.status == SendStatus.SCHEDULED && it.sendAt <= now }
            .map { it.copy(status = SendStatus.SENDING) }
        due.forEach { items[it.id] = it }
        if (due.isNotEmpty()) changed()
        return due
    }

    @Synchronized fun nextDueAt(): Long? =
        items.values.filter { it.status == SendStatus.SCHEDULED }.minOfOrNull { it.sendAt }

    @Synchronized
    fun update(id: String, status: SendStatus, error: String? = null): OutboxItem? {
        val old = items[id] ?: return null
        // A failure is final, and a late "sent" must not undo "delivered".
        if (old.status == SendStatus.FAILED || old.status == SendStatus.CANCELLED) return old
        if (old.status == SendStatus.DELIVERED && status == SendStatus.SENT) return old
        val next = old.copy(status = status, error = error)
        items[id] = next
        changed()
        return next
    }

    @Synchronized
    fun cancel(id: String): OutboxItem? {
        val old = items[id] ?: return null
        if (old.status != SendStatus.SCHEDULED) return old
        return update(id, SendStatus.CANCELLED)
    }

    private fun changed() = onChange(items.values.toList())

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 86_400_000L
        const val YEAR_MS = 366 * DAY_MS
    }
}
