package com.smsorganizer.ui

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.smsorganizer.logic.Classifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val zone get() = ZoneId.systemDefault()
private val timeFmt = DateTimeFormatter.ofPattern("h:mm a")
private val dayFmt = DateTimeFormatter.ofPattern("d MMM")
private val fullFmt = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")

fun formatListTime(millis: Long): String {
    val dt = Instant.ofEpochMilli(millis).atZone(zone)
    val today = LocalDate.now(zone)
    return when {
        dt.toLocalDate() == today -> dt.format(timeFmt)
        dt.toLocalDate() == today.minusDays(1) -> "Yesterday"
        dt.year == today.year -> dt.format(dayFmt)
        else -> dt.format(DateTimeFormatter.ofPattern("d MMM yy"))
    }
}

fun formatFull(millis: Long): String = Instant.ofEpochMilli(millis).atZone(zone).format(fullFmt)

fun dueLabel(dueAt: Long?): String {
    if (dueAt == null) return "No date found"
    val d = Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(LocalDate.now(zone), d)
    return when {
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        days in 2..14 -> "In $days days • ${d.format(dayFmt)}"
        else -> d.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    }
}

/** Quick reminder presets used by the "Add reminder" dialog. */
enum class ReminderPreset(val label: String) {
    IN_1_HOUR("In 1 hour"), TOMORROW_9("Tomorrow 9 AM"), IN_3_DAYS("In 3 days, 9 AM"), NEXT_WEEK("Next week, 9 AM");

    fun at(): Long {
        val now = System.currentTimeMillis()
        val nineAm = LocalTime.of(9, 0)
        return when (this) {
            IN_1_HOUR -> now + 3_600_000L
            TOMORROW_9 -> LocalDate.now(zone).plusDays(1).atTime(nineAm).atZone(zone).toInstant().toEpochMilli()
            IN_3_DAYS -> LocalDate.now(zone).plusDays(3).atTime(nineAm).atZone(zone).toInstant().toEpochMilli()
            NEXT_WEEK -> LocalDate.now(zone).plusDays(7).atTime(nineAm).atZone(zone).toInstant().toEpochMilli()
        }
    }
}

private fun lookupContact(ctx: Context, number: String): String? = runCatching {
    val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
    ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()   // SecurityException if READ_CONTACTS was denied -> just show the number

@Composable
fun rememberDisplayName(address: String): String {
    val ctx = LocalContext.current
    val name by produceState(initialValue = Classifier.senderName(address), address) {
        if (!Classifier.isBusinessSender(address)) {
            value = withContext(Dispatchers.IO) { lookupContact(ctx, address) } ?: address
        }
    }
    return name
}
