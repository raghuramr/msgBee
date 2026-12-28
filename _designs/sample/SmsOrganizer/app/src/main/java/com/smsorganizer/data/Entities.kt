package com.smsorganizer.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "messages",
    indices = [Index(value = ["providerId"], unique = true), Index("address"), Index("category"), Index("date")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val providerId: Long,
    val address: String,
    val body: String,
    val date: Long,
    val outgoing: Boolean,
    val read: Boolean,
    val category: String,
    val blocked: Boolean = false,
    val cardType: String = "NONE",
    val cardTitle: String? = null,
    val amount: Double? = null,
    val dueAt: Long? = null,
    val ref: String? = null,
    val otp: String? = null
)

@Entity(tableName = "block_rules", indices = [Index(value = ["isKeyword", "value"], unique = true)])
data class BlockRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val isKeyword: Boolean,
    val value: String
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val triggerAt: Long,
    val messageId: Long? = null,
    val done: Boolean = false
)
