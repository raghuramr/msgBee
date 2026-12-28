package com.smsorganizer.relay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.smsorganizer.data.SmsRepository
import com.smsorganizer.sms.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Keeps an outgoing secure WebSocket to your server and sends an SMS whenever the server asks.
 * Runs as a foreground service so Android doesn't put it to sleep.
 */
class RelayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)   // keeps NAT/mobile connections alive and detects drops
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private lateinit var repo: SmsRepository
    private var socket: WebSocket? = null
    private var reconnect: Job? = null
    private var attempt = 0
    private var stopped = false
    private val recentSends = ArrayDeque<Long>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repo = SmsRepository(applicationContext)
        Notifier.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NotificationCompat.Builder(this, Notifier.CH_RELAY)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Web sending is on")
            .setContentText("Connected to your SMS gateway")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            ServiceCompat.startForeground(this, 4242, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(4242, n)
        }
        stopped = false
        connect()
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        reconnect?.cancel()
        socket?.close(1000, "stopped")
        RelayBus.socket = null
        scope.cancel()
        client.dispatcher.executorService.shutdown()
        RelaySettings.setStatus("Off")
        super.onDestroy()
    }

    // ---------------------------------------------------------------- connection

    private fun connect() {
        reconnect?.cancel()
        socket?.cancel()
        val url = RelaySettings.toSocketUrl(RelaySettings.serverUrl(this))
        val token = RelaySettings.token(this)
        if (url == null || token.isBlank()) {
            RelaySettings.setStatus("Enter an https:// address and token")
            return
        }
        RelaySettings.setStatus("Connecting…")
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        socket = client.newWebSocket(req, listener)
    }

    private fun scheduleReconnect() {
        if (stopped) return
        attempt++
        val waitMs = minOf(60_000L, 2_000L * (1L shl minOf(attempt, 5)))   // 4s, 8s, ... capped at 60s
        RelaySettings.setStatus("Disconnected, retrying in ${waitMs / 1000}s")
        reconnect = scope.launch {
            delay(waitMs)
            if (!stopped) connect()
        }
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            attempt = 0
            RelayBus.socket = webSocket
            RelaySettings.setStatus("Connected")
            webSocket.send(JSONObject().apply {
                put("type", "hello")
                put("name", Build.MODEL ?: "Phone")
                put("battery", batteryPercent())
            }.toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val m = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (m.optString("type") == "send") handleSend(webSocket, m)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket === socket) { RelayBus.socket = null; scheduleReconnect() }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (webSocket !== socket) return
            RelayBus.socket = null
            if (response?.code == 401) {
                RelaySettings.setStatus("Server rejected the token")
                return   // wrong token: retrying won't help
            }
            scheduleReconnect()
        }
    }

    // ---------------------------------------------------------------- sending

    private fun handleSend(ws: WebSocket, m: JSONObject) {
        val id = m.optString("id")
        val to = m.optString("to").replace(Regex("[\\s\\-()]"), "")
        val body = m.optString("text")

        fun reply(ok: Boolean, error: String? = null) {
            ws.send(JSONObject().apply {
                put("type", "result"); put("id", id); put("ok", ok)
                if (error != null) put("error", error)
            }.toString())
        }

        // The phone re-checks everything: a compromised server shouldn't be able to flood your SIM.
        if (!Regex("^\\+?[0-9]{6,15}$").matches(to)) return reply(false, "Invalid number")
        if (body.isBlank() || body.length > 1000) return reply(false, "Invalid message length")
        val now = System.currentTimeMillis()
        while (recentSends.isNotEmpty() && now - recentSends.first() > 3_600_000L) recentSends.removeFirst()
        if (recentSends.size >= 60) return reply(false, "Phone hourly limit reached")
        recentSends.addLast(now)

        scope.launch {
            runCatching { repo.send(to, body, relayId = id) }
                .onSuccess { reply(true) }
                .onFailure { reply(false, it.message ?: "Send failed") }
        }
    }

    private fun batteryPercent(): Int {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }
}
