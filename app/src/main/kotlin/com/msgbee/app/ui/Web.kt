package com.msgbee.app.ui

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.msgbee.app.bee
import com.msgbee.app.link.LinkService
import com.msgbee.app.link.LinkState
import com.msgbee.core.link.Crypto
import com.msgbee.core.link.ShareScope
import kotlinx.coroutines.delay

/** Accepts "https://sms.example.com/" or "sms.example.com" and keeps only the host and port. */
private fun hostOf(input: String): String? {
    val text = input.trim().removePrefix("https://").substringBefore('/').lowercase()
    return text.takeIf { it.matches(Regex("[a-z0-9.-]+(:\\d{1,5})?")) && '.' in it }
}

@Composable
fun WebScreen(activity: MainActivity, link: LinkState, modifier: Modifier) {
    val sims = remember { com.msgbee.app.sim.Sims.active(activity) }
    val prefs = activity.bee.prefs
    var server by remember { mutableStateOf(prefs.server) }
    var policy by remember { mutableStateOf(prefs.policy) }
    var hideOtp by remember { mutableStateOf(prefs.hideOtpOnLockScreen) }
    var key by remember { mutableStateOf<String?>(null) }
    var secondsLeft by remember { mutableIntStateOf(0) }
    var newServer by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    // The dynamic key is replaced every two minutes and stops working once used.
    LaunchedEffect(key != null) {
        while (key != null && link.linkedTo == null) {
            val code = Crypto.newLinkCode()
            key = code
            LinkService.pair(activity, code)
            secondsLeft = 120
            while (secondsLeft > 0 && key != null) { delay(1000); secondsLeft-- }
        }
    }
    LaunchedEffect(link.confirm, link.linkedTo) { if (link.confirm != null || link.linkedTo != null) key = null }

    fun scanned(content: String) {
        val uri = Uri.parse(content)
        val code = uri.getQueryParameter("k")?.let(Crypto::normalizeCode)
        val host = uri.getQueryParameter("h")?.let(::hostOf)
        when {
            uri.scheme != "msgbee" || code == null || host == null -> toast("That is not a msgBee link code.")
            prefs.server.isEmpty() -> newServer = host to code
            host != prefs.server -> toast("That code is for $host, not your server ${prefs.server}. Not linked.")
            else -> LinkService.pair(activity, code)
        }
    }

    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Linked browser", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (link.linkedTo != null) {
                        Text("Linked to ${link.linkedTo}", fontWeight = FontWeight.Bold)
                        Text(if (link.connected) "Connected to ${prefs.server}" else "Reconnecting…")
                        OutlinedButton(onClick = { LinkService.unlink(activity) }) { Text("Unlink") }
                    } else {
                        OutlinedTextField(
                            server, { server = it; prefs.server = hostOf(it).orEmpty() },
                            label = { Text("Your msgBee server") }, placeholder = { Text("sms.yourdomain.com") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        Text("Only link a computer you own. Never scan a code someone sends you: it gives them your messages.", style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { activity.scanQr(::scanned) }) { Text("Scan QR on the web page") }
                        OutlinedButton(enabled = prefs.server.isNotEmpty(), onClick = { key = if (key == null) Crypto.newLinkCode() else null }) {
                            Text(if (key == null) "Show a key to type instead" else "Hide key")
                        }
                        key?.let {
                            Text(Crypto.formatCode(it), fontSize = 24.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                            Text("Type this at https://${prefs.server} · new key in ${secondsLeft}s")
                        }
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("What the browser can read", fontWeight = FontWeight.Bold)
                    listOf(
                        ShareScope.EVERYTHING to "All messages except spam",
                        ShareScope.PERSONAL_ONLY to "Personal messages only",
                        ShareScope.SEND_ONLY to "Nothing, only send",
                    ).forEach { (scope, label) ->
                        val choose = { policy = policy.copy(scope = scope); prefs.policy = policy }
                        Row(Modifier.fillMaxWidth().clickable(onClick = choose), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(policy.scope == scope, choose); Text(label)
                        }
                    }
                    Toggle("Share verification codes (OTPs)", policy.shareOtps) { on ->
                        val apply = { policy = policy.copy(shareOtps = on); prefs.policy = policy }
                        if (on) activity.whenUnlocked("Share OTPs with the browser") { apply() } else apply()
                    }
                    Toggle("Hide codes on the lock screen", hideOtp) { hideOtp = it; prefs.hideOtpOnLockScreen = it }
                }
            }
        }
        if (sims.size >= 2) item {
                Card(Modifier.padding(vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("SIM for new messages", style = MaterialTheme.typography.titleMedium)
                        var defaultSim by remember { mutableIntStateOf(prefs.defaultSim) }
                        var picking by remember { mutableStateOf(false) }
                        val summary = when (defaultSim) {
                            com.msgbee.app.sim.Sims.ASK -> "Ask each time"
                            -1 -> "Phone's default SIM"
                            else -> sims.firstOrNull { it.subscriptionId == defaultSim }?.label ?: "Phone's default SIM"
                        }
                        Row(Modifier.fillMaxWidth().clickable { picking = true }.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(summary, Modifier.weight(1f)); Text("Change")
                        }
                        if (picking) SimPickerDialog(
                            sims = sims, selected = defaultSim, onDismiss = { picking = false },
                            onPick = { defaultSim = it; prefs.defaultSim = it },
                            includeAsk = true, includeDefault = true,
                        )
                    }
                }
            }
        item {
                Card(Modifier.padding(vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Backup & restore", style = MaterialTheme.typography.titleMedium)
                        Text("Save your sender categories, blocked numbers, web-link policy and scheduled messages into one password-protected file. Pick any place: your phone's Files app, Google Drive, OneDrive or anywhere else.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = { activity.startActivity(android.content.Intent(activity, com.msgbee.app.backup.BackupActivity::class.java)) },
                            modifier = Modifier.padding(top = 8.dp),
                        ) { Text("Open backup & restore") }
                    }
                }
            }
        item {
            val status = remember { com.msgbee.app.rcs.Rcs.check(activity) }
            Card(Modifier.padding(vertical = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("RCS (rich messaging)", style = MaterialTheme.typography.titleMedium)
                    Text(status.label, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "msgBee does not send or receive RCS itself — Android only lets Google Messages and carrier apps do that. For reactions, typing indicators and high-quality media, open that conversation in your RCS app.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        if (sims.isEmpty()) item {
            Card(Modifier.padding(vertical = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Dual-SIM picker", style = MaterialTheme.typography.titleMedium)
                    Text("Grant Phone permission to let msgBee read the names of your SIMs for the picker.", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { activity.requestPhoneState() }, modifier = Modifier.padding(top = 8.dp)) { Text("Grant") }
                }
            }
        }
    }

    link.confirm?.let { confirm ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Link ${confirm.browser}?") },
            text = {
                Column {
                    Text("Allow only if the browser shows this same number, and you are the one looking at it.")
                    Text(confirm.safetyNumber.chunked(3).joinToString(" "), fontSize = 36.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = { TextButton(onClick = { activity.whenUnlocked("Link this browser") { LinkService.approve(activity) } }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { LinkService.reject(activity) }) { Text("Don't allow") } },
        )
    }

    newServer?.let { (host, code) ->
        AlertDialog(
            onDismissRequest = { newServer = null },
            title = { Text("Use this server?") },
            text = { Text("$host\n\nYour messages will be sent through it, encrypted. Continue only if this is your own domain.") },
            confirmButton = { TextButton(onClick = { prefs.server = host; server = host; newServer = null; LinkService.pair(activity, code) }) { Text("It is mine") } },
            dismissButton = { TextButton(onClick = { newServer = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Switch(checked, onChange)
    }
