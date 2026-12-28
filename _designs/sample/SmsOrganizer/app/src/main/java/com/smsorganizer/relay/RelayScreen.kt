@file:OptIn(ExperimentalMaterial3Api::class)

package com.smsorganizer.relay

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController

@Composable
fun RelayScreen(nav: NavController) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf(RelaySettings.serverUrl(ctx)) }
    var token by remember { mutableStateOf(RelaySettings.token(ctx)) }
    var enabled by remember { mutableStateOf(RelaySettings.enabled(ctx)) }
    var forward by remember { mutableIntStateOf(RelaySettings.forwardMode(ctx)) }
    val status by RelaySettings.status.collectAsStateWithLifecycle()
    val urlValid = RelaySettings.toSocketUrl(url) != null

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Web sending") },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                }
            )
        }
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Connect this phone to your own server so you can send SMS from its website from anywhere. " +
                        "Messages go out on this phone's SIM and normal SMS charges apply.",
                style = MaterialTheme.typography.bodyMedium
            )

            OutlinedTextField(
                value = url, onValueChange = { url = it }, singleLine = true,
                label = { Text("Server address") }, placeholder = { Text("https://sms.yourdomain.com") },
                isError = url.isNotBlank() && !urlValid,
                supportingText = { if (url.isNotBlank() && !urlValid) Text("Must start with https://") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it }, singleLine = true,
                label = { Text("Device token") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Allow sending from the web", style = MaterialTheme.typography.titleSmall)
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                }
                Switch(
                    checked = enabled,
                    enabled = urlValid && token.isNotBlank(),
                    onCheckedChange = { on ->
                        RelaySettings.save(ctx, url, token)
                        enabled = on
                        RelaySettings.setEnabled(ctx, on)
                    }
                )
            }

            Text("Show received messages on the website", style = MaterialTheme.typography.titleSmall)
            Text(
                "Forwarded messages are stored on your server. OTPs and bank messages are sensitive, so " +
                        "\"Personal only\" is the safer choice. Spam and blocked messages are never sent.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
            )
            listOf(
                RelaySettings.FORWARD_OFF to "Don't forward",
                RelaySettings.FORWARD_PERSONAL to "Personal messages only",
                RelaySettings.FORWARD_ALL to "Everything (including OTPs and bank SMS)"
            ).forEach { (mode, label) ->
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = forward == mode,
                        role = Role.RadioButton,
                        onClick = { forward = mode; RelaySettings.setForwardMode(ctx, mode) }
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = forward == mode, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }

            OutlinedButton(
                onClick = { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Allow background use (battery settings)") }

            Text(
                "Tip: in the battery settings, set this app to \"Unrestricted\" so Android doesn't close the connection. " +
                        "The phone must stay online (Wi-Fi or mobile data) and must be your default SMS app to save sent messages in its history.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
            )
        }
    }
}
