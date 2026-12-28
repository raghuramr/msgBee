package com.msgbee.app.backup

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.msgbee.app.ui.BeeTheme

/**
 * A single screen that saves or restores an encrypted backup. Save uses
 * [Intent.ACTION_CREATE_DOCUMENT] so the user picks any provider their phone has (local Files,
 * Google Drive, OneDrive, Dropbox, SD card). Restore uses [Intent.ACTION_OPEN_DOCUMENT] the same
 * way. The password is kept in memory only until the operation finishes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
class BackupActivity : ComponentActivity() {
    private var mode by mutableStateOf<Mode>(Mode.Choose)
    private var pending by mutableStateOf<Uri?>(null)
    private var error by mutableStateOf<String?>(null)
    private var savedTo by mutableStateOf<String?>(null)
    private var restoredSummary by mutableStateOf<List<String>?>(null)

    private val createDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let { pending = it; mode = Mode.EnterPasswordForSave }
    }
    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { pending = it; mode = Mode.EnterPasswordForRestore }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            BeeTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(16.dp).statusBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        TopAppBar(title = { Text("Backup & restore") }, navigationIcon = { TextButton(onClick = { finish() }) { Text("←") } })
                        when (val m = mode) {
                            Mode.Choose -> ChoosePane()
                            Mode.EnterPasswordForSave -> PasswordPane(save = true)
                            Mode.EnterPasswordForRestore -> PasswordPane(save = false)
                            Mode.ConfirmRestore -> ConfirmPane()
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        savedTo?.let { Text("Saved to $it", color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
        }
    }

    @Composable private fun ChoosePane() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Save every msgBee setting — sender categories, blocked numbers, web-link policy, scheduled messages —" +
                    " into one file protected by a password you pick. The file holds no messages: those stay on the phone.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = { error = null; savedTo = null; createDoc.launch(BackupRepo.suggestedFileName()) }) { Text("Save a backup") }
            OutlinedButton(onClick = { error = null; savedTo = null; openDoc.launch(arrayOf("*/*")) }) { Text("Restore from a file") }
        }
    }

    @Composable private fun PasswordPane(save: Boolean) {
        var pw by remember { mutableStateOf("") }
        var pw2 by remember { mutableStateOf("") }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (save) "Choose a password. Without it, nobody can read this backup — not even you. Write it down somewhere safe."
                else "Enter the password this backup was saved with.",
            )
            OutlinedTextField(pw, { pw = it }, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            if (save) OutlinedTextField(pw2, { pw2 = it }, label = { Text("Password again") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { mode = Mode.Choose; pending = null }) { Text("Cancel") }
                Button(
                    enabled = pw.length >= 8 && (!save || pw == pw2),
                    onClick = {
                        if (save) performSave(pw.toCharArray()) else loadForRestore(pw.toCharArray())
                    },
                ) { Text(if (save) "Save" else "Open") }
            }
            if (save && pw.isNotEmpty() && pw.length < 8) Text("At least 8 characters.", style = MaterialTheme.typography.bodySmall)
            if (save && pw2.isNotEmpty() && pw != pw2) Text("The two passwords don't match.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }

    @Composable private fun ConfirmPane() {
        val summary = restoredSummary.orEmpty()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("This backup will replace your current settings with:")
            summary.forEach { Text("• $it") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { mode = Mode.Choose; pending = null; restoredSummary = null }) { Text("Cancel") }
                Button(onClick = { finishRestore() }) { Text("Restore") }
            }
        }
    }

    private var pendingPayload: String? = null

    private fun performSave(pw: CharArray) {
        val uri = pending ?: return
        try {
            val bytes = BackupRepo.pack(this, pw)
            BackupRepo.writeAll(this, uri, bytes)
            savedTo = contentResolver.getType(uri)?.let { uri.lastPathSegment } ?: uri.toString()
            Toast.makeText(this, "Backup saved", Toast.LENGTH_SHORT).show()
            mode = Mode.Choose
        } catch (e: Exception) {
            error = e.message ?: "Could not save backup."
        } finally { pw.fill(0.toChar()) }
    }

    private fun loadForRestore(pw: CharArray) {
        val uri = pending ?: return
        try {
            val bytes = BackupRepo.readAll(this, uri)
            pendingPayload = BackupRepo.unpack(bytes, pw)
            restoredSummary = BackupRepo.applySummary(pendingPayload!!)
            mode = Mode.ConfirmRestore
        } catch (e: Exception) {
            error = e.message ?: "Could not read backup."
        } finally { pw.fill(0.toChar()) }
    }

    private fun finishRestore() {
        val payload = pendingPayload ?: return
        try {
            BackupRepo.apply(this, payload)
            Toast.makeText(this, "Settings restored", Toast.LENGTH_SHORT).show()
            finish()
        } catch (e: Exception) {
            error = e.message ?: "Could not apply backup."
        } finally { pendingPayload = null; restoredSummary = null }
    }

    enum class Mode { Choose, EnterPasswordForSave, EnterPasswordForRestore, ConfirmRestore }
}
