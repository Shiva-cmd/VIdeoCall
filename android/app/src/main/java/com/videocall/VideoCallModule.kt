package com.videocall

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.videocall.audio.CallAudioManager
import com.videocall.discovery.DiscoveredHost
import com.videocall.discovery.NsdDiscoveryManager
import com.videocall.network.NetworkMonitor
import com.videocall.signaling.LocalSignalingClient
import com.videocall.signaling.LocalSignalingServer
import com.videocall.signaling.NetworkUtils
import com.videocall.signaling.SignalingMessage
import com.videocall.signaling.SignalingType
import com.videocall.webrtc.WebRtcManager
import org.json.JSONObject
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class VideoCallModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext),
    LifecycleEventListener {

    companion object {
        const val NAME = "VideoCallModule"
        private const val DEFAULT_PORT = 8888
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val HOST_RECONNECT_GRACE_MS = 20_000L

        @Volatile
        var activeWebRtcManager: WebRtcManager? = null
            private set
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val prefs = reactContext.getSharedPreferences("videocall_prefs", Context.MODE_PRIVATE)

    private var listenerCount = 0

    // Modes & State
    @Volatile private var currentMode: String = "idle" // idle | host | client
    @Volatile private var connectionState: String = "idle" // idle | starting | listening | connecting | connected | reconnecting | disconnected | error
    @Volatile private var callState: String = "idle" // idle | outgoing | incoming | connecting | connected | reconnecting | ended | rejected

    @Volatile private var currentRoomId: String = ""
    @Volatile private var currentPort: Int = DEFAULT_PORT
    @Volatile private var currentPeerName: String = ""
    @Volatile private var currentCallId: String = ""
    @Volatile private var remoteCameraEnabled: Boolean = true
    @Volatile private var remoteMicMuted: Boolean = false
    @Volatile private var speakerOn: Boolean = true
    @Volatile private var iceConnectionState: String = "NEW"
    @Volatile private var localIceCount: Int = 0
    @Volatile private var remoteIceCount: Int = 0
    @Volatile private var hasRemoteVideo: Boolean = false
    @Volatile private var hasRemoteAudio: Boolean = false

    // Client reconnect metadata
    private val clientId = UUID.randomUUID().toString()
    @Volatile private var lastHostIp: String? = null
    @Volatile private var lastHostPort: Int = DEFAULT_PORT
    @Volatile private var lastRoomId: String = ""
    @Volatile private var manualDisconnect: Boolean = false
    @Volatile private var reconnectAttempt: Int = 0
    @Volatile private var wasInCallBeforeDisconnect: Boolean = false

    private var reconnectTask: ScheduledFuture<*>? = null
    private var hostGraceTask: ScheduledFuture<*>? = null
    private val pendingConnectPromise = AtomicReference<Promise?>(null)

    private var signalingServer: LocalSignalingServer? = null
    private var signalingClient: LocalSignalingClient? = null

    private val webRtcManager: WebRtcManager = WebRtcManager(
        reactContext.applicationContext,
        object : WebRtcManager.Listener {
            override fun onLocalSdpCreated(type: SessionDescription.Type, sdp: String) {
                val msgType = if (type == SessionDescription.Type.OFFER) {
                    SignalingType.SDP_OFFER
                } else {
                    SignalingType.SDP_ANSWER
                }
                val payload = JSONObject().apply {
                    put("sdp", sdp)
                    put("callId", currentCallId)
                }
                sendSignalingMessage(SignalingMessage(msgType, payload))
            }

            override fun onLocalIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
                localIceCount += 1
                val payload = JSONObject().apply {
                    put("sdpMid", sdpMid)
                    put("sdpMLineIndex", sdpMLineIndex)
                    put("candidate", candidate)
                }
                sendSignalingMessage(SignalingMessage(SignalingType.ICE_CANDIDATE, payload))
                emitCallState()
            }

            override fun onIceConnectionStateChanged(state: PeerConnection.IceConnectionState) {
                iceConnectionState = state.name
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        cancelHostGraceTimer()
                        wasInCallBeforeDisconnect = false
                        updateCallState("connected", currentPeerName, "Media stream active")
                        emitMediaState()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        if (callState == "connected" || callState == "connecting") {
                            updateCallState("reconnecting", currentPeerName, "Media connection interrupted")
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        if (currentMode == "client" && signalingClient?.isConnected() == true &&
                            (callState == "connected" || callState == "connecting" || callState == "reconnecting")
                        ) {
                            updateCallState("reconnecting", currentPeerName, "Restarting ICE connection")
                            webRtcManager.createOffer(iceRestart = true)
                        } else {
                            emitCallState()
                        }
                    }
                    else -> {
                        emitCallState()
                    }
                }
            }

            override fun onRemoteTrackStateChanged(hasVideo: Boolean, hasAudio: Boolean) {
                hasRemoteVideo = hasVideo
                hasRemoteAudio = hasAudio
                emitCallState()
            }

            override fun onCameraSwitched(isFrontCamera: Boolean) {
                emitMediaState()
            }

            override fun onWebRtcError(error: String) {
                emitError("WEBRTC_ERROR", error)
            }
        },
    ).also {
        activeWebRtcManager = it
    }

    private val callAudioManager = CallAudioManager(reactContext.applicationContext) { interrupted, reason ->
        webRtcManager.setAudioInterruptionMuted(interrupted)
        emitEvent(
            "onAudioInterruption",
            Arguments.createMap().apply {
                putBoolean("interrupted", interrupted)
                putString("reason", reason)
            },
        )
    }

    private val nsdManager = NsdDiscoveryManager(
        reactContext.applicationContext,
        object : NsdDiscoveryManager.Listener {
            override fun onServiceRegistered(serviceName: String) {
                emitEvent(
                    "onNsdRegistered",
                    Arguments.createMap().apply {
                        putString("serviceName", serviceName)
                    },
                )
            }

            override fun onRegistrationFailed(errorCode: Int) {
                emitError("NSD_REGISTER_ERROR", "NSD registration failed with code $errorCode")
            }

            override fun onHostDiscovered(host: DiscoveredHost) {
                emitEvent(
                    "onHostDiscovered",
                    Arguments.createMap().apply {
                        putString("serviceName", host.serviceName)
                        putString("hostIp", host.hostIp)
                        putInt("port", host.port)
                        putString("roomId", host.roomId)
                        putString("deviceName", host.deviceName)
                    },
                )
            }

            override fun onHostLost(serviceName: String) {
                emitEvent(
                    "onHostLost",
                    Arguments.createMap().apply {
                        putString("serviceName", serviceName)
                    },
                )
            }

            override fun onDiscoveryError(error: String) {
                emitError("NSD_ERROR", error)
            }
        },
    )

    private val networkMonitor = NetworkMonitor(reactContext.applicationContext) { connected, transport ->
        emitEvent(
            "onNetworkStateChanged",
            Arguments.createMap().apply {
                putBoolean("connected", connected)
                putString("transport", transport)
            },
        )

        if (!connected && (connectionState == "connected" || callState == "connected")) {
            updateConnectionState(
                if (currentMode == "host") "listening" else "reconnecting",
                "Local network disconnected",
            )
        } else if (connected && currentMode == "client" && connectionState == "reconnecting" && !manualDisconnect) {
            scheduleClientReconnect(immediate = true)
        }
    }

    init {
        reactContext.addLifecycleEventListener(this)
        networkMonitor.start()
    }

    override fun getName(): String = NAME

    @ReactMethod
    fun addListener(eventName: String) {
        listenerCount += 1
    }

    @ReactMethod
    fun removeListeners(count: Int) {
        listenerCount = (listenerCount - count).coerceAtLeast(0)
    }

    @ReactMethod
    fun startLocalServer(promise: Promise) {
        try {
            stopClientInternal(manual = true)
            stopServerInternal()

            currentMode = "host"
            val roomId = getOrCreateHostRoomId()
            currentRoomId = roomId
            updateConnectionState("starting", "Starting local signaling server")

            val deviceName = Build.MODEL ?: "Android Host"
            val server = LocalSignalingServer(
                requestedPort = DEFAULT_PORT,
                roomId = roomId,
                hostDeviceName = deviceName,
                listener = object : LocalSignalingServer.Listener {
                    override fun onServerStarted(boundPort: Int) {
                        currentPort = boundPort
                        nsdManager.registerHostService(boundPort, roomId)
                        updateConnectionState("listening", "Waiting for client connection")
                    }

                    override fun onClientJoined(clientId: String, deviceName: String, remoteIp: String) {
                        cancelHostGraceTimer()
                        currentPeerName = deviceName
                        updateConnectionState("connected", "Connected to $deviceName ($remoteIp)")

                        // If client reconnected within grace window of an active call, renegotiate media
                        if (callState == "reconnecting") {
                            updateCallState("connecting", currentPeerName, "Re-establishing media after reconnect")
                        }
                    }

                    override fun onClientDisconnected(reason: String) {
                        if (callState == "connected" || callState == "connecting" || callState == "reconnecting") {
                            updateConnectionState("listening", "Client disconnected; waiting for reconnect")
                            updateCallState("reconnecting", currentPeerName, reason)
                            startHostGraceTimer()
                        } else if (callState == "incoming") {
                            cleanupCallResources("Caller disconnected", sendRemoteEnd = false, finalState = "ended")
                            updateConnectionState("listening", reason)
                        } else {
                            currentPeerName = ""
                            updateConnectionState("listening", reason)
                        }
                    }

                    override fun onMessageReceived(message: SignalingMessage) {
                        handleSignalingMessage(message)
                    }

                    override fun onServerError(error: String) {
                        emitError("SERVER_ERROR", error)
                    }
                },
            )

            signalingServer = server
            val ok = server.start()
            if (!ok) {
                currentMode = "idle"
                updateConnectionState("error", "Failed to start local server")
                promise.reject("SERVER_START_FAILED", "Could not start local signaling server")
                return
            }

            val ips = NetworkUtils.getLocalIpAddresses()
            val primaryIp = ips.firstOrNull() ?: "0.0.0.0"
            val result = Arguments.createMap().apply {
                putString("roomId", roomId)
                putInt("port", server.boundPort)
                putString("primaryIp", primaryIp)
                putString("serviceName", "VideoCall-$roomId")
                putArray(
                    "ipAddresses",
                    Arguments.createArray().apply {
                        ips.forEach { pushString(it) }
                    },
                )
            }
            promise.resolve(result)
        } catch (e: Exception) {
            emitError("SERVER_START_EXCEPTION", e.message ?: "Unknown server start error")
            promise.reject("SERVER_START_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun regenerateRoomId(promise: Promise) {
        val newRoomId = NetworkUtils.generateRoomId()
        prefs.edit().putString("host_room_id", newRoomId).apply()
        if (currentMode == "host" && signalingServer != null) {
            startLocalServer(promise)
        } else {
            currentRoomId = newRoomId
            promise.resolve(newRoomId)
        }
    }

    @ReactMethod
    fun stopLocalServer(promise: Promise) {
        try {
            cleanupCallResources("Host closed server", sendRemoteEnd = true, finalState = "idle")
            stopServerInternal()
            currentMode = "idle"
            currentPeerName = ""
            updateConnectionState("idle", "Server stopped")
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("SERVER_STOP_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun startDiscovery(promise: Promise) {
        if (!hasLocalNetworkPermission()) {
            promise.reject("PERMISSION_DENIED", "Local network permission is required for NSD discovery")
            return
        }
        try {
            nsdManager.startDiscovery()
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("DISCOVERY_START_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun stopDiscovery(promise: Promise) {
        try {
            nsdManager.stopDiscovery()
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("DISCOVERY_STOP_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun connectToHost(ip: String, port: Int, roomId: String, promise: Promise) {
        val cleanIp = ip.trim()
        val cleanRoom = roomId.trim().uppercase()
        if (cleanIp.isEmpty() || port !in 1..65535) {
            promise.reject("INVALID_ADDRESS", "Please enter a valid host IP address and port")
            return
        }

        stopServerInternal()
        stopClientInternal(manual = true)

        currentMode = "client"
        lastHostIp = cleanIp
        lastHostPort = port
        lastRoomId = cleanRoom
        manualDisconnect = false
        reconnectAttempt = 0
        wasInCallBeforeDisconnect = false

        pendingConnectPromise.getAndSet(promise)?.reject("CANCELLED", "Superseded by a new connection attempt")
        initiateClientConnection(cleanIp, port, cleanRoom)
    }

    @ReactMethod
    fun disconnectFromHost(promise: Promise) {
        try {
            cleanupCallResources("Disconnected from host", sendRemoteEnd = true, finalState = "idle")
            stopClientInternal(manual = true)
            currentMode = "idle"
            currentRoomId = ""
            currentPeerName = ""
            updateConnectionState("idle", "Disconnected")
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("DISCONNECT_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun reconnectToHost(promise: Promise) {
        val ip = lastHostIp
        if (ip.isNullOrBlank()) {
            promise.reject("NO_PREVIOUS_HOST", "No previous host address available to reconnect")
            return
        }
        manualDisconnect = false
        reconnectAttempt = 0
        pendingConnectPromise.getAndSet(promise)?.reject("CANCELLED", "Superseded by manual reconnect")
        initiateClientConnection(ip, lastHostPort, lastRoomId)
    }

    @ReactMethod
    fun startVideoCall(promise: Promise) {
        if (!hasMediaPermissions()) {
            promise.reject("PERMISSION_DENIED", "Camera and microphone permissions are required")
            return
        }
        val client = signalingClient
        if (currentMode != "client" || client == null || !client.isConnected()) {
            promise.reject("NOT_CONNECTED", "Connect to a Host before starting a video call")
            return
        }
        if (callState == "outgoing" || callState == "connecting" || callState == "connected") {
            promise.reject("CALL_IN_PROGRESS", "A video call is already in progress")
            return
        }

        val callId = UUID.randomUUID().toString()
        currentCallId = callId
        remoteCameraEnabled = true
        remoteMicMuted = false
        updateCallState("outgoing", currentPeerName, "Ringing host...")

        val payload = JSONObject().apply {
            put("callId", callId)
            put("callerName", Build.MODEL ?: "Android Client")
        }
        val sent = client.send(SignalingMessage(SignalingType.CALL_REQUEST, payload))
        if (sent) {
            promise.resolve(callId)
        } else {
            updateCallState("idle", currentPeerName, "Failed to send call request")
            promise.reject("SIGNALING_ERROR", "Unable to send call request to Host")
        }
    }

    @ReactMethod
    fun acceptCall(promise: Promise) {
        if (!hasMediaPermissions()) {
            promise.reject("PERMISSION_DENIED", "Camera and microphone permissions are required")
            return
        }
        if (currentMode != "host" || callState != "incoming") {
            promise.reject("NO_INCOMING_CALL", "No incoming call to accept")
            return
        }

        updateCallState("connecting", currentPeerName, "Initializing camera and WebRTC...")
        speakerOn = true
        callAudioManager.start(speakerOn = true)
        webRtcManager.prepareCallSession {
            val payload = JSONObject().apply {
                put("callId", currentCallId)
            }
            val sent = sendSignalingMessage(SignalingMessage(SignalingType.CALL_ACCEPT, payload))
            if (sent) {
                emitMediaState()
                promise.resolve(true)
            } else {
                cleanupCallResources("Client unreachable", sendRemoteEnd = false, finalState = "ended")
                promise.reject("SIGNALING_ERROR", "Client disconnected before call could start")
            }
        }
    }

    @ReactMethod
    fun rejectCall(promise: Promise) {
        if (callState != "incoming") {
            promise.resolve(false)
            return
        }
        val payload = JSONObject().apply {
            put("callId", currentCallId)
            put("reason", "Call declined by host")
        }
        sendSignalingMessage(SignalingMessage(SignalingType.CALL_REJECT, payload))
        currentCallId = ""
        updateCallState("rejected", currentPeerName, "Call rejected")
        promise.resolve(true)
    }

    @ReactMethod
    fun switchCamera(promise: Promise) {
        try {
            webRtcManager.switchCamera()
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("SWITCH_CAMERA_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun toggleMicrophone(promise: Promise) {
        try {
            val nextMuted = !webRtcManager.isMicMuted
            webRtcManager.setMicrophoneMuted(nextMuted)
            sendMediaStateToPeer()
            emitMediaState()
            promise.resolve(nextMuted)
        } catch (e: Exception) {
            promise.reject("TOGGLE_MIC_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun toggleCamera(promise: Promise) {
        try {
            val nextEnabled = !webRtcManager.isCameraEnabled
            webRtcManager.setCameraEnabled(nextEnabled)
            sendMediaStateToPeer()
            emitMediaState()
            promise.resolve(nextEnabled)
        } catch (e: Exception) {
            promise.reject("TOGGLE_CAMERA_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun toggleSpeakerphone(promise: Promise) {
        try {
            speakerOn = !speakerOn
            callAudioManager.setSpeakerphoneOn(speakerOn)
            emitMediaState()
            promise.resolve(speakerOn)
        } catch (e: Exception) {
            promise.reject("TOGGLE_SPEAKER_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun endCall(promise: Promise) {
        try {
            if (callState == "outgoing" && currentMode == "client") {
                val payload = JSONObject().apply { put("callId", currentCallId) }
                sendSignalingMessage(SignalingMessage(SignalingType.CALL_CANCEL, payload))
                cleanupCallResources("Call cancelled", sendRemoteEnd = false, finalState = "ended")
            } else {
                cleanupCallResources("Call ended", sendRemoteEnd = true, finalState = "ended")
            }
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("END_CALL_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun getLocalIpAddresses(promise: Promise) {
        val ips = NetworkUtils.getLocalIpAddresses()
        promise.resolve(
            Arguments.createArray().apply {
                ips.forEach { pushString(it) }
            },
        )
    }

    @ReactMethod
    fun checkPermissions(promise: Promise) {
        promise.resolve(buildPermissionMap())
    }

    @ReactMethod
    fun openAppSettings(promise: Promise) {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", reactContext.packageName, null),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            reactContext.startActivity(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("OPEN_SETTINGS_FAILED", e.message, e)
        }
    }

    private fun initiateClientConnection(ip: String, port: Int, roomId: String) {
        cancelReconnectTimer()
        signalingClient?.disconnect("Replacing client connection")
        signalingClient = null

        updateConnectionState("connecting", "Connecting to $ip:$port...")

        val client = LocalSignalingClient(
            hostIp = ip,
            port = port,
            roomId = roomId,
            clientId = clientId,
            deviceName = Build.MODEL ?: "Android Client",
            listener = object : LocalSignalingClient.Listener {
                override fun onJoinedRoom(roomId: String, hostName: String) {
                    reconnectAttempt = 0
                    currentRoomId = roomId
                    currentPeerName = hostName
                    updateConnectionState("connected", "Joined room $roomId ($hostName)")

                    pendingConnectPromise.getAndSet(null)?.resolve(
                        Arguments.createMap().apply {
                            putString("roomId", roomId)
                            putString("hostName", hostName)
                            putString("hostIp", ip)
                            putInt("port", port)
                        },
                    )

                    if (wasInCallBeforeDisconnect) {
                        wasInCallBeforeDisconnect = false
                        updateCallState("connecting", hostName, "Resuming video call...")
                        speakerOn = true
                        callAudioManager.start(speakerOn = true)
                        webRtcManager.prepareCallSession {
                            webRtcManager.createOffer(iceRestart = false)
                            emitMediaState()
                        }
                    }
                }

                override fun onRoomError(reason: String) {
                    manualDisconnect = true
                    updateConnectionState("error", reason)
                    emitError("ROOM_ERROR", reason)
                    pendingConnectPromise.getAndSet(null)?.reject("ROOM_ERROR", reason)
                }

                override fun onDisconnected(reason: String, wasRemote: Boolean, wasJoined: Boolean) {
                    if (manualDisconnect) {
                        updateConnectionState("disconnected", reason)
                        return
                    }

                    pendingConnectPromise.getAndSet(null)?.reject("CONNECTION_FAILED", reason)

                    if (!wasJoined && !wasInCallBeforeDisconnect && reconnectAttempt == 0) {
                        updateConnectionState("error", reason)
                        return
                    }

                    val inActiveCall = callState == "connected" || callState == "connecting" || callState == "reconnecting"
                    if (inActiveCall) {
                        wasInCallBeforeDisconnect = true
                        updateCallState("reconnecting", currentPeerName, "Connection dropped, reconnecting...")
                    } else if (callState == "outgoing") {
                        cleanupCallResources("Host disconnected", sendRemoteEnd = false, finalState = "ended")
                    }

                    scheduleClientReconnect(immediate = false)
                }

                override fun onMessageReceived(message: SignalingMessage) {
                    handleSignalingMessage(message)
                }

                override fun onConnectionError(error: String) {
                    emitError("CLIENT_ERROR", error)
                }
            },
        )

        signalingClient = client
        client.connect()
    }

    private fun scheduleClientReconnect(immediate: Boolean) {
        if (manualDisconnect || currentMode != "client") return
        val ip = lastHostIp ?: return

        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
            wasInCallBeforeDisconnect = false
            cleanupCallResources("Unable to reconnect to Host", sendRemoteEnd = false, finalState = "ended")
            updateConnectionState("disconnected", "Reconnection failed after $MAX_RECONNECT_ATTEMPTS attempts")
            return
        }

        reconnectAttempt += 1
        val delaySec = if (immediate) 0L else minOf(1L shl (reconnectAttempt - 1), 15L)
        updateConnectionState(
            "reconnecting",
            "Reconnecting to $ip:$lastHostPort (attempt $reconnectAttempt/$MAX_RECONNECT_ATTEMPTS)...",
        )

        cancelReconnectTimer()
        reconnectTask = scheduler.schedule({
            if (!manualDisconnect && currentMode == "client") {
                initiateClientConnection(ip, lastHostPort, lastRoomId)
            }
        }, delaySec, TimeUnit.SECONDS)
    }

    private fun handleSignalingMessage(message: SignalingMessage) {
        val payload = message.payload
        when (message.type) {
            SignalingType.CALL_REQUEST -> {
                if (currentMode != "host") return
                currentCallId = payload.optString("callId", UUID.randomUUID().toString())
                currentPeerName = payload.optString("callerName", currentPeerName.ifBlank { "Android Client" })
                remoteCameraEnabled = true
                remoteMicMuted = false
                updateCallState("incoming", currentPeerName, "Incoming video call")
            }

            SignalingType.CALL_ACCEPT -> {
                if (currentMode != "client") return
                updateCallState("connecting", currentPeerName, "Host accepted, establishing media...")
                speakerOn = true
                callAudioManager.start(speakerOn = true)
                webRtcManager.prepareCallSession {
                    webRtcManager.createOffer(iceRestart = false)
                    emitMediaState()
                }
            }

            SignalingType.CALL_REJECT -> {
                val reason = payload.optString("reason", "Call declined")
                cleanupCallResources(reason, sendRemoteEnd = false, finalState = "rejected")
            }

            SignalingType.CALL_CANCEL -> {
                if (callState == "incoming") {
                    cleanupCallResources("Caller cancelled", sendRemoteEnd = false, finalState = "ended")
                }
            }

            SignalingType.CALL_END -> {
                wasInCallBeforeDisconnect = false
                cleanupCallResources("Peer ended the call", sendRemoteEnd = false, finalState = "ended")
            }

            SignalingType.SDP_OFFER -> {
                val sdp = payload.optString("sdp", "")
                if (sdp.isBlank()) return
                if (currentMode == "host" && callState == "reconnecting") {
                    // Client reconnected and sent a fresh offer
                    speakerOn = true
                    callAudioManager.start(speakerOn = true)
                    webRtcManager.prepareCallSession {
                        webRtcManager.handleRemoteOffer(sdp)
                        emitMediaState()
                    }
                } else {
                    webRtcManager.handleRemoteOffer(sdp)
                }
            }

            SignalingType.SDP_ANSWER -> {
                val sdp = payload.optString("sdp", "")
                if (sdp.isNotBlank()) {
                    webRtcManager.handleRemoteAnswer(sdp)
                }
            }

            SignalingType.ICE_CANDIDATE -> {
                val sdpMid = payload.optString("sdpMid", "0")
                val sdpMLineIndex = payload.optInt("sdpMLineIndex", 0)
                val candidate = payload.optString("candidate", "")
                if (candidate.isNotBlank()) {
                    remoteIceCount += 1
                    webRtcManager.addRemoteIceCandidate(sdpMid, sdpMLineIndex, candidate)
                    emitCallState()
                }
            }

            SignalingType.MEDIA_STATE -> {
                remoteCameraEnabled = payload.optBoolean("cameraEnabled", true)
                remoteMicMuted = payload.optBoolean("micMuted", false)
                emitMediaState()
            }

            else -> {}
        }
    }

    private fun sendSignalingMessage(message: SignalingMessage): Boolean {
        return when (currentMode) {
            "host" -> signalingServer?.send(message) ?: false
            "client" -> signalingClient?.send(message) ?: false
            else -> false
        }
    }

    private fun sendMediaStateToPeer() {
        val payload = JSONObject().apply {
            put("cameraEnabled", webRtcManager.isCameraEnabled)
            put("micMuted", webRtcManager.isMicMuted)
        }
        sendSignalingMessage(SignalingMessage(SignalingType.MEDIA_STATE, payload))
    }

    private fun cleanupCallResources(reason: String, sendRemoteEnd: Boolean, finalState: String) {
        cancelHostGraceTimer()
        if (sendRemoteEnd && callState != "idle" && callState != "ended") {
            val payload = JSONObject().apply {
                put("callId", currentCallId)
                put("reason", reason)
            }
            sendSignalingMessage(SignalingMessage(SignalingType.CALL_END, payload))
        }
        webRtcManager.closeCallResources()
        callAudioManager.stop()
        currentCallId = ""
        remoteCameraEnabled = true
        remoteMicMuted = false
        iceConnectionState = "NEW"
        localIceCount = 0
        remoteIceCount = 0
        hasRemoteVideo = false
        hasRemoteAudio = false
        updateCallState(finalState, currentPeerName, reason)
    }

    private fun startHostGraceTimer() {
        cancelHostGraceTimer()
        hostGraceTask = scheduler.schedule({
            if (currentMode == "host" && callState == "reconnecting") {
                cleanupCallResources("Peer failed to reconnect", sendRemoteEnd = false, finalState = "ended")
                currentPeerName = ""
                updateConnectionState("listening", "Waiting for client connection")
            }
        }, HOST_RECONNECT_GRACE_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelHostGraceTimer() {
        hostGraceTask?.cancel(true)
        hostGraceTask = null
    }

    private fun cancelReconnectTimer() {
        reconnectTask?.cancel(true)
        reconnectTask = null
    }

    private fun stopServerInternal() {
        cancelHostGraceTimer()
        nsdManager.unregisterHostService()
        signalingServer?.stop()
        signalingServer = null
    }

    private fun stopClientInternal(manual: Boolean) {
        manualDisconnect = manual
        cancelReconnectTimer()
        nsdManager.stopDiscovery()
        signalingClient?.disconnect()
        signalingClient = null
        if (manual) {
            pendingConnectPromise.getAndSet(null)?.reject("DISCONNECTED", "Connection cancelled")
        }
    }

    private fun getOrCreateHostRoomId(): String {
        val existing = prefs.getString("host_room_id", null)?.trim().orEmpty()
        if (existing.isNotEmpty()) return existing
        val generated = NetworkUtils.generateRoomId()
        prefs.edit().putString("host_room_id", generated).apply()
        return generated
    }

    private fun hasLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 37) return true
        return ContextCompat.checkSelfPermission(
            reactContext,
            "android.permission.ACCESS_LOCAL_NETWORK",
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasMediaPermissions(): Boolean {
        val cam = ContextCompat.checkSelfPermission(reactContext, Manifest.permission.CAMERA)
        val mic = ContextCompat.checkSelfPermission(reactContext, Manifest.permission.RECORD_AUDIO)
        return cam == PackageManager.PERMISSION_GRANTED && mic == PackageManager.PERMISSION_GRANTED
    }

    private fun buildPermissionMap(): WritableMap {
        val cam = ContextCompat.checkSelfPermission(reactContext, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val mic = ContextCompat.checkSelfPermission(reactContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val localNetwork = hasLocalNetworkPermission()
        return Arguments.createMap().apply {
            putBoolean("camera", cam)
            putBoolean("microphone", mic)
            putBoolean("localNetwork", localNetwork)
            putBoolean("allGranted", cam && mic && localNetwork)
        }
    }

    private fun updateConnectionState(state: String, detail: String) {
        connectionState = state
        val ips = NetworkUtils.getLocalIpAddresses()
        emitEvent(
            "onConnectionStateChanged",
            Arguments.createMap().apply {
                putString("mode", currentMode)
                putString("state", state)
                putString("detail", detail)
                putString("roomId", currentRoomId)
                putString("hostIp", lastHostIp ?: ips.firstOrNull() ?: "")
                putInt("port", if (currentMode == "client") lastHostPort else currentPort)
                putString("peerName", currentPeerName)
                putInt("reconnectAttempt", reconnectAttempt)
                putArray(
                    "ipAddresses",
                    Arguments.createArray().apply {
                        ips.forEach { pushString(it) }
                    },
                )
            },
        )
    }

    @Volatile private var lastCallReason: String = ""

    private fun updateCallState(state: String, peerName: String, reason: String) {
        callState = state
        lastCallReason = reason
        emitCallState()
    }

    private fun emitCallState() {
        emitEvent(
            "onCallStateChanged",
            Arguments.createMap().apply {
                putString("state", callState)
                putString("callId", currentCallId)
                putString("peerName", currentPeerName)
                putString("reason", lastCallReason)
                putString("iceState", iceConnectionState)
                putInt("localIceCount", localIceCount)
                putInt("remoteIceCount", remoteIceCount)
                putBoolean("hasRemoteVideo", hasRemoteVideo)
                putBoolean("hasRemoteAudio", hasRemoteAudio)
            },
        )
    }

    private fun emitMediaState() {
        emitEvent(
            "onMediaStateChanged",
            Arguments.createMap().apply {
                putBoolean("cameraEnabled", webRtcManager.isCameraEnabled)
                putBoolean("micMuted", webRtcManager.isMicMuted)
                putBoolean("speakerOn", speakerOn)
                putBoolean("isFrontCamera", webRtcManager.isFrontCamera)
                putBoolean("remoteCameraEnabled", remoteCameraEnabled)
                putBoolean("remoteMicMuted", remoteMicMuted)
            },
        )
    }

    private fun emitError(code: String, message: String) {
        emitEvent(
            "onError",
            Arguments.createMap().apply {
                putString("code", code)
                putString("message", message)
            },
        )
    }

    private fun emitEvent(eventName: String, params: WritableMap) {
        mainHandler.post {
            if (!reactContext.hasActiveReactInstance()) return@post
            try {
                reactContext
                    .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                    .emit(eventName, params)
            } catch (_: Exception) {
            }
        }
    }

    override fun onHostResume() {
        emitEvent(
            "onLifecycleStateChanged",
            Arguments.createMap().apply {
                putString("state", "foreground")
            },
        )
        emitEvent("onPermissionsChanged", buildPermissionMap())
        if (callState == "connected" || callState == "connecting") {
            webRtcManager.resumeCaptureFromBackground()
            sendMediaStateToPeer()
            emitMediaState()
        }
    }

    override fun onHostPause() {
        emitEvent(
            "onLifecycleStateChanged",
            Arguments.createMap().apply {
                putString("state", "background")
            },
        )
        if (callState == "connected" || callState == "connecting") {
            webRtcManager.pauseCaptureForBackground()
            val payload = JSONObject().apply {
                put("cameraEnabled", false)
                put("micMuted", webRtcManager.isMicMuted)
            }
            sendSignalingMessage(SignalingMessage(SignalingType.MEDIA_STATE, payload))
        }
    }

    override fun onHostDestroy() {
        // Full cleanup happens in invalidate() when React instance is destroyed
    }

    override fun invalidate() {
        super.invalidate()
        reactContext.removeLifecycleEventListener(this)
        networkMonitor.stop()
        cleanupCallResources("App shutting down", sendRemoteEnd = true, finalState = "idle")
        stopServerInternal()
        stopClientInternal(manual = true)
        nsdManager.release()
        webRtcManager.releaseAll()
        if (activeWebRtcManager === webRtcManager) {
            activeWebRtcManager = null
        }
        scheduler.shutdownNow()
    }
}
