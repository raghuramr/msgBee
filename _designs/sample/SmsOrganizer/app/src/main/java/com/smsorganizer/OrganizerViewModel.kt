package com.smsorganizer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smsorganizer.data.BlockRuleEntity
import com.smsorganizer.data.MessageEntity
import com.smsorganizer.data.ReminderEntity
import com.smsorganizer.data.SmsRepository
import com.smsorganizer.logic.Category
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class OrganizerViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = SmsRepository(app)

    fun threads(c: Category): Flow<List<MessageEntity>> = repo.messages.threads(c.name)
    fun blockedThreads() = repo.messages.blockedThreads()
    fun conversation(address: String) = repo.messages.conversation(address)
    fun search(q: String): Flow<List<MessageEntity>> =
        if (q.isBlank()) flowOf(emptyList()) else repo.messages.search(q.trim())

    fun cards(): Flow<List<MessageEntity>> {
        val today = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return repo.messages.cards(today)
    }

    val blockRules: Flow<List<BlockRuleEntity>> = repo.rules.observe()
    val reminders: Flow<List<ReminderEntity>> = repo.reminders.observe()

    fun sync() = viewModelScope.launch { runCatching { repo.sync() } }
    fun send(address: String, text: String) = viewModelScope.launch { runCatching { repo.send(address, text) } }
    fun markRead(address: String) = viewModelScope.launch { repo.messages.markThreadRead(address) }
    fun deleteThread(address: String) = viewModelScope.launch { repo.messages.deleteThread(address) }

    fun blockSender(address: String) = viewModelScope.launch { repo.blockSender(address) }
    fun addRule(isKeyword: Boolean, value: String) = viewModelScope.launch { repo.addBlockRule(isKeyword, value) }
    fun removeRule(r: BlockRuleEntity) = viewModelScope.launch { repo.removeBlockRule(r) }
    fun notSpam(m: MessageEntity) = viewModelScope.launch { repo.markNotSpam(m) }

    fun addReminder(title: String, at: Long, messageId: Long? = null) =
        viewModelScope.launch { repo.addReminder(title, at, messageId) }
    fun completeReminder(r: ReminderEntity) = viewModelScope.launch { repo.completeReminder(r) }
    fun deleteReminder(r: ReminderEntity) = viewModelScope.launch { repo.deleteReminder(r) }
}
