package com.videocall.signaling

import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Embedded WebSocket signaling server running on the Host Android device.
 * Eliminates any external/cloud signaling backend.
 */
class LocalSignalingServer(
    private val requestedPort: Int,
    private val roomId: String,
    private val hostDeviceName: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onServerStarted(boundPort: Int)
        fun onClientJoined(clientId: String, deviceName: String, remoteIp: String)
        fun onClientDisconnected(reason: String)
        fun onMessageReceived(message: SignalingMessage)
        fun onServerError(error: String)
    }

    private var server: InternalWebSocketServer? = null
    private val activeClient = AtomicReference<WebSocket?>(null)
    private val activeClientId = AtomicReference<String?>(null)
    private val isRunning = AtomicBoolean(false)

    @Volatile
    var boundPort: Int = requestedPort
        private set

    fun start(): Boolean {
        if (isRunning.get()) return true

        val startLatch = CountDownLatch(1)
        val started = AtomicBoolean(false)
        val errorRef = AtomicReference<String?>(null)

        val candidatePorts = if (requestedPort > 0) listOf(requestedPort, 0) else listOf(0)
        for (candidatePort in candidatePorts) {
            val attemptLatch = CountDownLatch(1)
            val attemptOk = AtomicBoolean(false)
            val wsServer = InternalWebSocketServer(
                InetSocketAddress("0.0.0.0", candidatePort),
                onReady = { actualPort ->
                    boundPort = actualPort
                    attemptOk.set(true)
                    isRunning.set(true)
                    attemptLatch.countDown()
                },
                onStartupError = { err ->
                    errorRef.set(err)
                    attemptLatch.countDown()
                },
            )
            wsServer.isReuseAddr = true
            wsServer.connectionLostTimeout = 10
            wsServer.start()

            try {
                attemptLatch.await(3, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }

            if (attemptOk.get()) {
                server = wsServer
                started.set(true)
                startLatch.countDown()
                break
            } else {
                try {
                    wsServer.stop(500)
                } catch (_: Exception) {
                }
            }
        }

        if (started.get()) {
            listener.onServerStarted(boundPort)
            return true
        } else {
            listener.onServerError(errorRef.get() ?: "Failed to bind local signaling server")
            return false
        }
    }

    fun send(message: SignalingMessage): Boolean {
        val conn = activeClient.get() ?: return false
        if (!conn.isOpen) return false
        return try {
            conn.send(message.toJsonString())
            true
        } catch (e: Exception) {
            listener.onServerError("Failed to send signaling message: ${e.message}")
            false
        }
    }

    fun hasConnectedClient(): Boolean {
        val conn = activeClient.get()
        return conn != null && conn.isOpen
    }

    fun stop() {
        isRunning.set(false)
        activeClient.getAndSet(null)?.let { conn ->
            try {
                conn.close(1000, "Host stopped server")
            } catch (_: Exception) {
            }
        }
        activeClientId.set(null)
        server?.let { srv ->
            try {
                srv.stop(1000)
            } catch (_: Exception) {
            }
        }
        server = null
    }

    private inner class InternalWebSocketServer(
        address: InetSocketAddress,
        private val onReady: (Int) -> Unit,
        private val onStartupError: (String) -> Unit,
    ) : WebSocketServer(address) {

        private val readySignaled = AtomicBoolean(false)

        override fun onStart() {
            if (readySignaled.compareAndSet(false, true)) {
                onReady(port)
            }
        }

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            // Wait for JOIN_ROOM message before accepting client as active peer
        }

        override fun onMessage(conn: WebSocket, message: String) {
            val parsed = SignalingMessage.fromJsonString(message) ?: return

            if (parsed.type == SignalingType.PING) {
                if (conn.isOpen) {
                    conn.send(SignalingMessage(SignalingType.PONG).toJsonString())
                }
                return
            }

            if (parsed.type == SignalingType.JOIN_ROOM) {
                val requestedRoom = parsed.payload.optString("roomId", "").trim()
                val clientId = parsed.payload.optString("clientId", "").ifBlank {
                    conn.remoteSocketAddress?.toString() ?: "client"
                }
                val deviceName = parsed.payload.optString("deviceName", "Android Client")

                if (requestedRoom.isNotEmpty() && !requestedRoom.equals(roomId, ignoreCase = true)) {
                    val errPayload = JSONObject().apply {
                        put("reason", "Room ID mismatch. Host room is $roomId.")
                    }
                    conn.send(SignalingMessage(SignalingType.ROOM_ERROR, errPayload).toJsonString())
                    conn.close(4001, "Invalid room ID")
                    return
                }

                val existing = activeClient.get()
                val existingId = activeClientId.get()
                if (existing != null && existing !== conn && existing.isOpen) {
                    if (existingId == clientId) {
                        // Same client reconnecting: replace stale socket cleanly
                        try {
                            existing.close(4002, "Replaced by reconnecting session")
                        } catch (_: Exception) {
                        }
                    } else {
                        val busyPayload = JSONObject().apply {
                            put("reason", "Host is already connected to another peer.")
                        }
                        conn.send(SignalingMessage(SignalingType.ROOM_ERROR, busyPayload).toJsonString())
                        conn.close(4003, "Room busy")
                        return
                    }
                }

                activeClient.set(conn)
                activeClientId.set(clientId)
                val ackPayload = JSONObject().apply {
                    put("roomId", roomId)
                    put("hostName", hostDeviceName)
                }
                conn.send(SignalingMessage(SignalingType.JOIN_ACK, ackPayload).toJsonString())
                val remoteIp = conn.remoteSocketAddress?.address?.hostAddress ?: "unknown"
                listener.onClientJoined(clientId, deviceName, remoteIp)
                return
            }

            // Only accept further messages from the joined active client
            if (activeClient.get() === conn) {
                listener.onMessageReceived(parsed)
            }
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
            if (activeClient.compareAndSet(conn, null)) {
                activeClientId.set(null)
                val desc = reason.ifBlank { if (remote) "Client closed connection" else "Connection closed ($code)" }
                listener.onClientDisconnected(desc)
            }
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            val msg = ex.message ?: "WebSocket server error"
            if (conn == null && readySignaled.compareAndSet(false, true)) {
                onStartupError(msg)
            } else {
                listener.onServerError(msg)
            }
        }
    }
}
