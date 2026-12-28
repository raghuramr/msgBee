package com.smsorganizer.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(m: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(list: List<MessageEntity>)

    @Update
    suspend fun update(m: MessageEntity)

    /** One row per sender: the latest message of that sender within the category. */
    @Query(
        """SELECT m.* FROM messages m
           JOIN (SELECT address, MAX(date) AS d FROM messages
                 WHERE category = :category AND blocked = 0 GROUP BY address) x
             ON m.address = x.address AND m.date = x.d
           WHERE m.category = :category AND m.blocked = 0
           GROUP BY m.address
           ORDER BY m.date DESC"""
    )
    fun threads(category: String): Flow<List<MessageEntity>>

    /** Blocked senders' latest messages (the "Blocked" folder). */
    @Query(
        """SELECT m.* FROM messages m
           JOIN (SELECT address, MAX(date) AS d FROM messages WHERE blocked = 1 GROUP BY address) x
             ON m.address = x.address AND m.date = x.d
           WHERE m.blocked = 1 GROUP BY m.address ORDER BY m.date DESC"""
    )
    fun blockedThreads(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE address = :address ORDER BY date ASC")
    fun conversation(address: String): Flow<List<MessageEntity>>

    @Query(
        """SELECT * FROM messages WHERE blocked = 0 AND
           (body LIKE '%' || :q || '%' OR address LIKE '%' || :q || '%')
           ORDER BY date DESC LIMIT 200"""
    )
    fun search(q: String): Flow<List<MessageEntity>>

    /** Bill and travel cards that are still relevant (due today or later, or without a date). */
    @Query(
        """SELECT * FROM messages WHERE cardType != 'NONE' AND blocked = 0
           AND (dueAt IS NULL OR dueAt >= :todayStart)
           ORDER BY CASE WHEN dueAt IS NULL THEN 1 ELSE 0 END, dueAt ASC"""
    )
    fun cards(todayStart: Long): Flow<List<MessageEntity>>

    @Query("SELECT COUNT(*) FROM messages WHERE category = :category AND blocked = 0 AND read = 0 AND outgoing = 0")
    fun unreadCount(category: String): Flow<Int>

    @Query("SELECT COALESCE(MAX(date), 0) FROM messages")
    suspend fun latestDate(): Long

    @Query("SELECT category FROM messages WHERE address = :address AND outgoing = 0 ORDER BY date DESC LIMIT 1")
    suspend fun lastIncomingCategory(address: String): String?

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun byId(id: Long): MessageEntity?

    @Query("SELECT * FROM messages")
    suspend fun all(): List<MessageEntity>

    @Query("UPDATE messages SET read = 1 WHERE address = :address")
    suspend fun markThreadRead(address: String)

    @Query("UPDATE messages SET blocked = :blocked WHERE id = :id")
    suspend fun setBlocked(id: Long, blocked: Boolean)

    @Query("UPDATE messages SET category = :category WHERE address = :address")
    suspend fun recategorizeSender(address: String, category: String)

    @Query("DELETE FROM messages WHERE address = :address")
    suspend fun deleteThread(address: String)
}

@Dao
interface BlockRuleDao {
    @Query("SELECT * FROM block_rules ORDER BY id DESC")
    fun observe(): Flow<List<BlockRuleEntity>>

    @Query("SELECT * FROM block_rules")
    suspend fun all(): List<BlockRuleEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(r: BlockRuleEntity)

    @Delete
    suspend fun delete(r: BlockRuleEntity)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY done ASC, triggerAt ASC")
    fun observe(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders")
    suspend fun all(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE done = 0 AND triggerAt > :now")
    suspend fun upcoming(now: Long): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun byId(id: Long): ReminderEntity?

    @Insert
    suspend fun insert(r: ReminderEntity): Long

    @Update
    suspend fun update(r: ReminderEntity)

    @Delete
    suspend fun delete(r: ReminderEntity)
}
