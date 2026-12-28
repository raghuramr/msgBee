package com.smsorganizer.relay

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Stored locally on the phone: which server to connect to and whether the relay is switched on. */
object RelaySettings {
    private const val PREFS = "relay"

    private val _status = MutableStateFlow("Off")
    /** Human-readable connection state shown on the settings screen. */
    val status: StateFlow<String> = _status
    fun setStatus(s: String) { _status.value = s }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun serverUrl(ctx: Context): String = prefs(ctx).getString("url", "") ?: ""
    fun token(ctx: Context): String = prefs(ctx).getString("token", "") ?: ""
    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean("enabled", false)

    const val FORWARD_OFF = 0
    const val FORWARD_PERSONAL = 1
    const val FORWARD_ALL = 2

    /** Which received messages are pushed to the web inbox. Defaults to off: nothing leaves the phone unless chosen. */
    fun forwardMode(ctx: Context): Int = prefs(ctx).getInt("forward", FORWARD_OFF)
    fun setForwardMode(ctx: Context, mode: Int) { prefs(ctx).edit().putInt("forward", mode).apply() }

    fun save(ctx: Context, url: String, token: String) {
        prefs(ctx).edit().putString("url", url.trim()).putString("token", token.trim()).apply()
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        if (on) start(ctx) else stop(ctx)
    }

    /** Turns "https://sms.example.com" into "wss://sms.example.com/device". Only secure URLs are accepted. */
    fun toSocketUrl(input: String): String? {
        val s = input.trim().trimEnd('/')
        val host = when {
            s.startsWith("https://") -> s.removePrefix("https://")
            s.startsWith("wss://") -> s.removePrefix("wss://")
            else -> return null
        }
        if (host.isBlank() || host.contains(' ')) return null
        return "wss://${host.removeSuffix("/device")}/device"
    }

    fun start(ctx: Context) {
        runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, RelayService::class.java))
        }.onFailure { _status.value = "Couldn't start (open the app and try again)" }
    }

    fun stop(ctx: Context) {
        ctx.stopService(Intent(ctx, RelayService::class.java))
        _status.value = "Off"
    }
}
