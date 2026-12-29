package com.msgbee.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.msgbee.app.sim.Sim
import com.msgbee.app.sim.Sims

/**
 * Lets the user pick a SIM to send on. [includeAsk] adds an "Ask each time" option, for the Settings
 * default picker. [includeDefault] adds "Phone's default", for the composer.
 */
@Composable
fun SimPickerDialog(
    sims: List<Sim>, selected: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit,
    includeAsk: Boolean = false, includeDefault: Boolean = false,
) {
    val options = buildList {
        if (includeAsk) add(Sims.ASK to "Ask each time")
        if (includeDefault) add(-1 to "Use phone's default SIM")
        sims.forEach { add(it.subscriptionId to it.label) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose SIM") },
        text = {
            Column {
                options.forEach { (id, label) ->
                    val choose = { onPick(id); onDismiss() }
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = choose).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { RadioButton(id == selected, choose); Text(label) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
