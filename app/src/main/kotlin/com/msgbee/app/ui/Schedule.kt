package com.msgbee.app.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.util.Calendar

@Composable
fun ScheduleDialog(onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val context = LocalContext.current
    fun at(days: Int, hour: Int) = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, days); set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
    }.timeInMillis
    val now = System.currentTimeMillis()
    val presets = listOf("In 1 hour" to now + 3_600_000, "Tonight 8 pm" to at(0, 20), "Tomorrow 9 am" to at(1, 9), "Next week" to at(7, 9))
        .filter { it.second > now }

    fun custom() {
        val day = Calendar.getInstance()
        DatePickerDialog(context, { _, y, m, d ->
            TimePickerDialog(context, { _, h, min ->
                val picked = Calendar.getInstance().apply { set(y, m, d, h, min, 0) }.timeInMillis
                if (picked > System.currentTimeMillis()) onPick(picked)
            }, day.get(Calendar.HOUR_OF_DAY), day.get(Calendar.MINUTE), DateFormat.is24HourFormat(context)).show()
        }, day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH))
            .apply { datePicker.minDate = now - 1000 }.show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Schedule message") },
        text = {
            Column {
                presets.forEach { (label, time) -> SuggestionChip(onClick = { onPick(time) }, label = { Text(label) }) }
                SuggestionChip(onClick = ::custom, label = { Text("Pick date and time…") })
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
