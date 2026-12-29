package com.msgbee.app.link

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.msgbee.app.R
import com.msgbee.app.bee
import com.msgbee.app.sms.Notifications
import com.msgbee.core.Analyzed
import com.msgbee.core.link.LinkSession
import com.msgbee.core.link.Outbox
import com.msgbee.core.link.OutboxItem
import com.msgbee.core.link.PhoneHost
import com.msgbee.core.link.PhoneLink
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

data class Confirm(val browser: String, val safetyNumber: String)
data class LinkState(val connected: Boolean = false, val linkedTo: String? = null, val confirm: Confirm? = null)

/**
 * Holds the connection to the user's relay while a browser is linked. It shows a permanent
 * notification, so nobody can be linked to this phone without seeing it.
 */
class LinkService : Service() {
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val client = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).build()
    private var socket: WebSocket? = null
    private var retrySeconds = 2L
    private var closed = false

    private val host = object : PhoneHost {
        override val deviceName = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ")
        override val outbox: Outbox get() = bee.prefs.outbox
        override val policy get() = bee.prefs.policy
        override fun recentMessages(): List<Analyzed> = bee.repository.load(500)
        override fun outboxChanged() = bee.messenger.dispatch()
        override fun markRead(address: String) { bee.repository.markRead(address) }
        override fun confirmLink(browserName: String, safetyNumber: String) {
            state.value = state.value.copy(confirm = Confirm(browserName, safetyNumber))
        }
        override fun sessionChanged(session: LinkSession?) {
            bee.prefs.linkSession = session
            state.value = state.value.copy(linkedTo = session?.peerName)
            if (session != null) notify("Linked to ${session.peerName}")
        }
    }
    private val link: PhoneLink = PhoneLink(host) { frame -> socket?.send(frame) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        bee.prefs.linkSession?.let {
            link.restore(it)
            state.value = state.value.copy(linkedTo = it.peerName)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        notify(state.value.linkedTo?.let { "Linked to $it" } ?: "Waiting for a browser")
        when (intent?.action) {
            PAIR -> {
                val code = intent.getStringExtra("code")!!
                worker.execute {
                    link.pair(code)
                    state.value = LinkState(state.value.connected)
                    if (socket == null) connect() else link.connected()
                }
            }
            APPROVE -> worker.execute { link.approve(); state.value = state.value.copy(confirm = null) }
            REJECT -> worker.execute { link.reject(); state.value = state.value.copy(confirm = null); stopSelf() }
            UNLINK -> worker.execute { link.unlink(); state.value = LinkState(); stopSelf() }
            else -> worker.execute {
                if (!link.isLinked) stopSelf() else if (socket == null) connect()
            }
        }
        return START_STICKY
    }

    private fun notify(text: String) {
        val notification = NotificationCompat.Builder(this, Notifications.LINK)
            .setSmallIcon(R.drawable.ic_stat_bee)
            .setContentTitle("msgBee web link is on")
            .setContentText(text)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING else 0
        ServiceCompat.startForeground(this, 1, notification, type)
    }

    private fun connect() {
        val server = bee.prefs.server
        if (closed || server.isEmpty()) return
        socket = client.newWebSocket(Request.Builder().url("https://$server/link").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = run(webSocket) {
                retrySeconds = 2
                state.value = state.value.copy(connected = true)
                link.connected()
            }
            override fun onMessage(webSocket: WebSocket, text: String) = run(webSocket) { link.receive(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = retry(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = retry(webSocket)
        })
    }

    private fun run(from: WebSocket, action: () -> Unit) {
        if (!worker.isShutdown) worker.execute { if (from === socket) action() }
    }

    private fun retry(from: WebSocket) = run(from) {
        socket = null
        state.value = state.value.copy(connected = false)
        worker.schedule({ if (socket == null) connect() }, retrySeconds, TimeUnit.SECONDS)
        retrySeconds = (retrySeconds * 2).coerceAtMost(120)
    }

    override fun onDestroy() {
        closed = true
        instance = null
        socket?.close(1000, null)
        socket = null
        state.value = state.value.copy(connected = false, confirm = null)
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        val state = MutableStateFlow(LinkState())
        @Volatile private var instance: LinkService? = null

        private const val PAIR = "pair"
        private const val APPROVE = "approve"
        private const val REJECT = "reject"
        private const val UNLINK = "unlink"

        private fun command(context: Context, action: String?, code: String? = null) {
            context.startForegroundService(
                Intent(context, LinkService::class.java).setAction(action).putExtra("code", code),
            )
        }

        fun start(context: Context) = command(context, null)
        fun pair(context: Context, code: String) = command(context, PAIR, code)
        fun approve(context: Context) = command(context, APPROVE)
        fun reject(context: Context) = command(context, REJECT)
        fun unlink(context: Context) = command(context, UNLINK)

        fun publish(item: Analyzed) {
            instance?.let { s -> if (!s.worker.isShutdown) s.worker.execute { s.link.pushMessage(item) } }
        }
        fun publish(item: OutboxItem) {
            instance?.let { s -> if (!s.worker.isShutdown) s.worker.execute { s.link.pushOutbox(item) } }
        }
    }
}
