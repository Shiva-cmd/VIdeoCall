package com.videocall.signaling

import org.java_websocket.client.WebSocketClient
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * WebSocket signaling client running on the Client Android device.
 */
class LocalSignalingClient(
    private val hostIp: String,
    private val port: Int,
    private val roomId: String,
    private val clientId: String,
    private val deviceName: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onJoinedRoom(roomId: String, hostName: String)
        fun onRoomError(reason: String)
        fun onDisconnected(reason: String, wasRemote: Boolean, wasJoined: Boolean)
        fun onMessageReceived(message: SignalingMessage)
        fun onConnectionError(error: String)
    }

    private var client: InternalWebSocketClient? = null
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private var heartbeatTask: ScheduledFuture<*>? = null
    private val lastPongAt = AtomicLong(0L)
    private val manuallyClosed = AtomicBoolean(false)
    private val joined = AtomicBoolean(false)

    fun connect() {
        manuallyClosed.set(false)
        joined.set(false)
        val uri = URI("ws://$hostIp:$port")
        val ws = InternalWebSocketClient(uri)
        ws.connectionLostTimeout = 10
        client = ws
        try {
            ws.connect()
        } catch (e: Exception) {
            listener.onConnectionError(e.message ?: "Unable to connect to $hostIp:$port")
        }
    }

    fun send(message: SignalingMessage): Boolean {
        val ws = client ?: return false
        if (!ws.isOpen) return false
        return try {
            ws.send(message.toJsonString())
            true
        } catch (e: Exception) {
            listener.onConnectionError("Failed to send message: ${e.message}")
            false
        }
    }

    fun isConnected(): Boolean = client?.isOpen == true && joined.get()

    fun disconnect(reason: String = "Client disconnected") {
        manuallyClosed.set(true)
        stopHeartbeat()
        client?.let { ws ->
            try {
                ws.close(1000, reason)
            } catch (_: Exception) {
            }
        }
        client = null
        scheduler.shutdownNow()
    }

    private fun startHeartbeat() {
        stopHeartbeat()
        lastPongAt.set(System.currentTimeMillis())
        heartbeatTask = scheduler.scheduleAtFixedRate({
            val ws = client
            if (ws == null || !ws.isOpen) return@scheduleAtFixedRate
            val elapsed = System.currentTimeMillis() - lastPongAt.get()
            if (elapsed > 14_000L) {
                try {
                    ws.close(4008, "Signaling heartbeat timeout")
                } catch (_: Exception) {
                }
                return@scheduleAtFixedRate
            }
            try {
                ws.send(SignalingMessage(SignalingType.PING).toJsonString())
            } catch (_: Exception) {
            }
        }, 4, 4, TimeUnit.SECONDS)
    }

    private fun stopHeartbeat() {
        heartbeatTask?.cancel(true)
        heartbeatTask = null
    }

    private inner class InternalWebSocketClient(serverUri: URI) :
        WebSocketClient(serverUri, Draft_6455(), null, 5000) {

        override fun onOpen(handshakedata: ServerHandshake) {
            val payload = JSONObject().apply {
                put("roomId", roomId)
                put("clientId", clientId)
                put("deviceName", deviceName)
            }
            send(SignalingMessage(SignalingType.JOIN_ROOM, payload).toJsonString())
        }

        override fun onMessage(message: String) {
            val parsed = SignalingMessage.fromJsonString(message) ?: return
            lastPongAt.set(System.currentTimeMillis())

            when (parsed.type) {
                SignalingType.PONG -> return
                SignalingType.PING -> {
                    if (isOpen) {
                        send(SignalingMessage(SignalingType.PONG).toJsonString())
                    }
                    return
                }
                SignalingType.JOIN_ACK -> {
                    joined.set(true)
                    startHeartbeat()
                    val ackRoomId = parsed.payload.optString("roomId", roomId)
                    val hostName = parsed.payload.optString("hostName", "Host")
                    listener.onJoinedRoom(ackRoomId, hostName)
                }
                SignalingType.ROOM_ERROR -> {
                    val reason = parsed.payload.optString("reason", "Unable to join room")
                    manuallyClosed.set(true)
                    listener.onRoomError(reason)
                    close(4001, reason)
                }
                else -> {
                    listener.onMessageReceived(parsed)
                }
            }
        }

        override fun onClose(code: Int, reason: String, remote: Boolean) {
            stopHeartbeat()
            val wasJoined = joined.getAndSet(false)
            if (!manuallyClosed.get()) {
                val desc = reason.ifBlank {
                    if (wasJoined) "Lost connection to Host ($code)" else "Could not reach Host ($code)"
                }
                listener.onDisconnected(desc, remote, wasJoined)
            }
        }

        override fun onError(ex: Exception) {
            if (!manuallyClosed.get()) {
                listener.onConnectionError(ex.message ?: "WebSocket client error")
            }
        }
    }
}
