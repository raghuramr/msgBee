package com.msgbee.app.ui

import android.Manifest
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.msgbee.app.bee
import com.msgbee.app.link.LinkService

class MainActivity : ComponentActivity() {
    var isDefaultSmsApp by mutableStateOf(false)
        private set

    /** Set when another app or a notification asks for a particular conversation. */
    var openAddress by mutableStateOf<String?>(null)
    var draft by mutableStateOf("")

    private var onScanned: (String) -> Unit = {}
    private var onPicked: (android.net.Uri) -> Unit = {}
    private var onUnlocked: () -> Unit = {}

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { bee.repository.start() }
    private val role = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshRole(); askPermissions() }
    private val scanner = registerForActivityResult(ScanContract()) { result -> result.contents?.let { onScanned(it) } }
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { it?.let { onPicked(it) } }
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) onUnlocked()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readIntent(intent)
        refreshRole()
        setContent { BeeTheme { MsgBeeRoot(this) } }
        bee.messenger.dispatch()
        if (bee.prefs.linkSession != null) LinkService.start(this)
    }

    override fun onResume() {
        super.onResume()
        refreshRole()
        bee.repository.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent) {
        openAddress = intent.getStringExtra("address")
            ?: intent.data?.takeIf { it.scheme in listOf("sms", "smsto", "mms", "mmsto") }?.schemeSpecificPart?.substringBefore('?')
        draft = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
    }

    private fun refreshRole() {
        isDefaultSmsApp = Telephony.Sms.getDefaultSmsPackage(this) == packageName
    }

    /** The default-app role comes first; Google requires that before any SMS permission prompt. */
    fun becomeDefault() {
        if (Build.VERSION.SDK_INT >= 29) {
            val manager = getSystemService(RoleManager::class.java)
            if (manager.isRoleHeld(RoleManager.ROLE_SMS)) askPermissions()
            else role.launch(manager.createRequestRoleIntent(RoleManager.ROLE_SMS))
        } else {
            role.launch(Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName))
        }
    }

    private fun askPermissions() {
        val wanted = mutableListOf(
            Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS,
        )
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(wanted.toTypedArray())
    }

    fun pickImage(result: (android.net.Uri) -> Unit) { onPicked = result; picker.launch("image/*") }

    fun scanQr(result: (String) -> Unit) {
        onScanned = result
        scanner.launch(
            ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false)
                .setOrientationLocked(false).setPrompt("Scan the code on the msgBee web page"),
        )
    }

    /** Asks for the one-off Phone permission needed to read SIM slot info. */
    fun requestPhoneState() {
        permissions.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
    }

    /** Runs [action] only after the phone's PIN, pattern or fingerprint, if one is set. */
    fun whenUnlocked(reason: String, action: () -> Unit) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        @Suppress("DEPRECATION")
        val intent = if (keyguard.isDeviceSecure) keyguard.createConfirmDeviceCredentialIntent("msgBee", reason) else null
        if (intent == null) action() else {
            onUnlocked = action
            unlock.launch(intent)
        }
    }
}
