package com.smsorganizer

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.smsorganizer.ui.OrganizerApp

class MainActivity : ComponentActivity() {
    private val vm: OrganizerViewModel by viewModels()

    private var address by mutableStateOf<String?>(null)
    private var draft by mutableStateOf("")
    private var isDefault by mutableStateOf(false)

    private val roleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = checkDefault()
        if (isDefault) vm.sync()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readIntent(intent)
        isDefault = checkDefault()

        setContent {
            val scheme = if (Build.VERSION.SDK_INT >= 31) dynamicLightColorScheme(LocalContext.current)
            else lightColorScheme()
            MaterialTheme(colorScheme = scheme) {
                Surface {
                    val permLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestMultiplePermissions()
                    ) { vm.sync() }

                    LaunchedEffect(Unit) {
                        val perms = mutableListOf(
                            Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
                            Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_CONTACTS
                        )
                        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
                        permLauncher.launch(perms.toTypedArray())
                    }

                    OrganizerApp(
                        vm = vm,
                        startAddress = address,
                        startDraft = draft,
                        isDefault = isDefault,
                        onMakeDefault = ::requestDefault
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        isDefault = checkDefault()
        vm.sync()
    }

    private fun readIntent(i: Intent?) {
        address = i?.getStringExtra(EXTRA_ADDRESS)
        draft = i?.getStringExtra(EXTRA_DRAFT).orEmpty()
    }

    private fun checkDefault(): Boolean = Telephony.Sms.getDefaultSmsPackage(this) == packageName

    private fun requestDefault() {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm.isRoleAvailable(RoleManager.ROLE_SMS)) {
                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_SMS))
            }
        } else {
            roleLauncher.launch(
                Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                    .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
            )
        }
    }

    companion object {
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_DRAFT = "draft"
    }
}
