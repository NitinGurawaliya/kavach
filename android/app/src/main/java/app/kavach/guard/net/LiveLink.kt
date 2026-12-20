package app.kavach.guard.net

import app.kavach.guard.core.ServerMessage
import app.kavach.guard.data.DebugLog
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * wss://SERVER/app?token=deviceToken, open only while a protected call is active.
 * Reconnects with backoff (1 s, 2 s, 4 s … max 15 s). No push service needed.
 */
class LiveLink(private val url: String, private val onMessage: (ServerMessage) -> Unit) {
    private val client = OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).build()
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private var ws: WebSocket? = null
    private var attempt = 0
    @Volatile private var closed = false
    private var retry: ScheduledFuture<*>? = null

    fun open() {
        closed = false
        connect()
    }

    private fun connect() {
        if (closed) return
        val req = Request.Builder().url(url).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                attempt = 0
                DebugLog.log("live link: connected")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = ServerMessage.parse(text)
                if (m is ServerMessage.Risk || m is ServerMessage.Cut) DebugLog.log("live link: got $m")
                onMessage(m)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                DebugLog.log("live link: failed ${t.javaClass.simpleName} ${t.message ?: ""} ${response?.code ?: ""}")
                scheduleReconnect()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!closed) scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (closed) return
        val delay = minOf(15_000L, 1000L shl minOf(attempt, 4))
        attempt++
        retry?.cancel(false)
        retry = timer.schedule({ connect() }, delay, TimeUnit.MILLISECONDS)
    }

    fun close() {
        closed = true
        retry?.cancel(false)
        ws?.close(1000, "call ended")
        ws = null
        timer.shutdown()
    }
}
