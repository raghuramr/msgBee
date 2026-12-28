package com.msgbee.app.data

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import com.msgbee.core.Analyzed
import com.msgbee.core.Analyzer
import com.msgbee.core.Category
import com.msgbee.core.Sender
import com.msgbee.core.Sms
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class Repository(context: Context, private val prefs: Prefs) {
    val sms = SmsStore(context)
    private val worker = Executors.newSingleThreadExecutor()
    private val messagesState = MutableStateFlow<List<Analyzed>>(emptyList())
    val messages: StateFlow<List<Analyzed>> = messagesState
    private var observing = false
    private val resolver = context.contentResolver
    private val cache = HashMap<Sms, Analyzed>()

    private fun analyzer() = Analyzer(prefs.rules, TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong())

    fun analyze(message: Sms) = Analyzed(message, analyzer().analyze(message))

    /** Newest first. Blocked senders are treated as spam and stay recoverable. */
    fun load(limit: Int = LIMIT): List<Analyzed> {
        val analyzer = analyzer()
        val blocked = prefs.blocked
        return sms.recent(limit).map { message ->
            val item = synchronized(cache) { cache.getOrPut(message) { Analyzed(message, analyzer.analyze(message)) } }
            if (Sender.parse(message.address).key in blocked) item.copy(analysis = item.analysis.copy(category = Category.SPAM))
            else item
        }
    }

    fun refresh() = worker.execute { messagesState.value = load() }

    fun start() {
        if (!observing && sms.hasPermission(android.Manifest.permission.READ_SMS)) {
            observing = true
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) { refresh() }
            }
            resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, observer)
        }
        refresh()
    }

    fun move(address: String, category: Category) {
        prefs.rules = prefs.rules + (Sender.parse(address).key to category)
        rulesChanged()
    }

    fun setBlocked(address: String, blocked: Boolean) {
        val key = Sender.parse(address).key
        prefs.blocked = if (blocked) prefs.blocked + key else prefs.blocked - key
        rulesChanged()
    }

    private fun rulesChanged() {
        synchronized(cache) { cache.clear() }
        refresh()
    }

    fun markRead(address: String) = worker.execute { sms.markRead(address) }
    fun delete(ids: List<Long>) = worker.execute { sms.delete(ids) }

    private companion object { const val LIMIT = 3000 }
}
