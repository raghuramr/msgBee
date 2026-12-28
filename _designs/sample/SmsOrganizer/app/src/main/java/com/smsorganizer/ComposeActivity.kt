package com.smsorganizer

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

/** Handles sms:/smsto: links and the share sheet, then hands over to MainActivity's conversation screen. */
class ComposeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        val address = uri?.schemeSpecificPart?.substringBefore('?')?.trim()
        val body = intent?.getStringExtra("sms_body")
            ?: intent?.getStringExtra(Intent.EXTRA_TEXT)
            ?: uri?.getQueryParameter("body")
            ?: ""

        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!address.isNullOrBlank()) putExtra(MainActivity.EXTRA_ADDRESS, address)
                putExtra(MainActivity.EXTRA_DRAFT, body)
            }
        )
        finish()
    }
}
