package com.msgbee.app.rcs

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * What the Android platform exposes about RCS to a third-party SMS app, which is very little.
 * Google Messages owns the RCS/Jibe stack: msgBee can see that another app is installed and route
 * the user to it, but it cannot itself send or receive RCS messages. See
 * https://support.google.com/messages/answer/9078850 for the official explanation that RCS runs
 * inside Google Messages only.
 *
 * This object is deliberately minimal: a detector and a one-tap "open there" intent. Any richer
 * promise would be dishonest — the Jibe APIs are not public and IMS reflection breaks between
 * Android versions.
 */
object Rcs {
    private const val GOOGLE_MESSAGES = "com.google.android.apps.messaging"
    // Common carrier RCS clients ship pre-installed on some phones: Jio Message, Samsung Messages,
    // Verizon Message+. If any of these is the device's SMS handler, the user has an RCS route.
    private val KNOWN_RCS_APPS = setOf(
        GOOGLE_MESSAGES,
        "com.samsung.android.messaging",
        "com.jio.join",                       // Jio
        "com.verizon.messaging.vzmsgs",
    )

    data class Status(
        /** Whether an RCS-capable app is installed on the device. */
        val available: Boolean,
        /** The package name of the first RCS app found, if any. */
        val app: String?,
        /** Short human-readable label the Settings card shows. */
        val label: String,
    )

    fun check(context: Context): Status {
        val pm = context.packageManager
        val app = KNOWN_RCS_APPS.firstOrNull { isInstalled(pm, it) }
        return when (app) {
            null -> Status(false, null, "No RCS app is installed. Picture and group messages still work over MMS.")
            GOOGLE_MESSAGES -> Status(true, app, "Google Messages is installed. Open a conversation there to use RCS.")
            else -> Status(true, app, "An RCS-capable app is installed (${app}). Open the conversation there to use RCS.")
        }
    }

    /** Builds an intent that opens the right app on the given address, if available. */
    fun openIntent(context: Context, address: String): Intent? {
        val status = check(context)
        val app = status.app ?: return null
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:$address")
            `package` = app
        }
        return if (intent.resolveActivity(context.packageManager) != null) intent else null
    }

    private fun isInstalled(pm: PackageManager, pkg: String): Boolean =
        runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
}
