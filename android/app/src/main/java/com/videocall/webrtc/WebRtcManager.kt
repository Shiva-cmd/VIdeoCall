package com.videocall.webrtc

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSink
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Native WebRTC engine managing PeerConnectionFactory, local camera/audio capture,
 * host-only local ICE negotiation, and rendering sinks.
 */
class WebRtcManager(
    context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onLocalSdpCreated(type: SessionDescription.Type, sdp: String)
        fun onLocalIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String)
        fun onIceConnectionStateChanged(state: PeerConnection.IceConnectionState)
        fun onRemoteTrackStateChanged(hasRemoteVideo: Boolean, hasRemoteAudio: Boolean)
        fun onCameraSwitched(isFrontCamera: Boolean)
        fun onWebRtcError(error: String)
    }

    companion object {
        private const val TAG = "VideoCallWebRTC"
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    val eglBase: EglBase = EglBase.create()
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null

    private var peerConnection: PeerConnection? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var remoteAudioTrack: AudioTrack? = null

    private val localSinks = CopyOnWriteArraySet<VideoSink>()
    private val remoteSinks = CopyOnWriteArraySet<VideoSink>()
    private val pendingRemoteIceCandidates = mutableListOf<IceCandidate>()
    private val pendingLock = Any()

    private var isRemoteDescriptionSet = false

    @Volatile
    var isFrontCamera: Boolean = true
        private set

    @Volatile
    var isCameraEnabled: Boolean = true
        private set

    @Volatile
    var isMicMuted: Boolean = false
        private set

    @Volatile
    private var isCapturerRunning: Boolean = false

    @Volatile
    private var wasCameraEnabledBeforeBackground: Boolean = true

    @Volatile
    private var isDisposed: Boolean = false

    init {
        ensureFactoryInitialized()
    }

    private fun ensureFactoryInitialized() {
        if (peerConnectionFactory != null || isDisposed) return

        val initOptions = PeerConnectionFactory.InitializationOptions.builder(appContext)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)

        val adm = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                override fun onWebRtcAudioRecordInitError(errorMessage: String?) {
                    Log.e(TAG, "AudioRecord init error: $errorMessage")
                    listener.onWebRtcError("Mic init error: $errorMessage")
                }

                override fun onWebRtcAudioRecordStartError(
                    errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                    errorMessage: String?,
                ) {
                    Log.e(TAG, "AudioRecord start error ($errorCode): $errorMessage")
                    listener.onWebRtcError("Mic start error: $errorMessage")
                }

                override fun onWebRtcAudioRecordError(errorMessage: String?) {
                    Log.e(TAG, "AudioRecord error: $errorMessage")
                    listener.onWebRtcError("Mic error: $errorMessage")
                }
            })
            .setAudioTrackErrorCallback(object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                override fun onWebRtcAudioTrackInitError(errorMessage: String?) {
                    Log.e(TAG, "AudioTrack init error: $errorMessage")
                    listener.onWebRtcError("Speaker init error: $errorMessage")
                }

                override fun onWebRtcAudioTrackStartError(
                    errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                    errorMessage: String?,
                ) {
                    Log.e(TAG, "AudioTrack start error ($errorCode): $errorMessage")
                    listener.onWebRtcError("Speaker start error: $errorMessage")
                }

                override fun onWebRtcAudioTrackError(errorMessage: String?) {
                    Log.e(TAG, "AudioTrack error: $errorMessage")
                    listener.onWebRtcError("Speaker error: $errorMessage")
                }
            })
            .createAudioDeviceModule()
        audioDeviceModule = adm

        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
        Log.d(TAG, "PeerConnectionFactory initialized")
    }

    fun registerLocalSink(sink: VideoSink) {
        localSinks.add(sink)
        mainHandler.post {
            localVideoTrack?.addSink(sink)
        }
    }

    fun unregisterLocalSink(sink: VideoSink) {
        localSinks.remove(sink)
        mainHandler.post {
            try {
                localVideoTrack?.removeSink(sink)
            } catch (_: Exception) {
            }
        }
    }

    fun registerRemoteSink(sink: VideoSink) {
        remoteSinks.add(sink)
        mainHandler.post {
            remoteVideoTrack?.addSink(sink)
        }
    }

    fun unregisterRemoteSink(sink: VideoSink) {
        remoteSinks.remove(sink)
        mainHandler.post {
            try {
                remoteVideoTrack?.removeSink(sink)
            } catch (_: Exception) {
            }
        }
    }

    fun prepareCallSession(onReady: () -> Unit) {
        executor.execute {
            if (isDisposed) return@execute
            try {
                closeCallResourcesSync()
                ensureFactoryInitialized()
                createLocalTracksSync()
                createPeerConnectionSync()
                Log.d(TAG, "Call session prepared cleanly")
                mainHandler.post { onReady() }
            } catch (e: Exception) {
                Log.e(TAG, "prepareCallSession failed", e)
                listener.onWebRtcError("Failed to initialize WebRTC session: ${e.message}")
            }
        }
    }

    fun createOffer(iceRestart: Boolean = false) {
        executor.execute {
            val pc = peerConnection ?: run {
                listener.onWebRtcError("PeerConnection not initialized")
                return@execute
            }
            val constraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                if (iceRestart) {
                    mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
                }
            }
            pc.createOffer(object : SimpleSdpObserver() {
                override fun onCreateSuccess(desc: SessionDescription) {
                    Log.d(TAG, "Created local SDP offer (len=${desc.description.length})")
                    pc.setLocalDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            listener.onLocalSdpCreated(desc.type, desc.description)
                        }

                        override fun onSetFailure(error: String?) {
                            listener.onWebRtcError("Failed to set local offer: $error")
                        }
                    }, desc)
                }

                override fun onCreateFailure(error: String?) {
                    listener.onWebRtcError("Failed to create SDP offer: $error")
                }
            }, constraints)
        }
    }

    fun handleRemoteOffer(sdp: String) {
        executor.execute {
            val pc = peerConnection ?: run {
                listener.onWebRtcError("PeerConnection not initialized for remote offer")
                return@execute
            }
            Log.d(TAG, "Applying remote SDP offer (len=${sdp.length})")
            val remoteDesc = SessionDescription(SessionDescription.Type.OFFER, sdp)
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    flushPendingIceCandidates(pc)

                    val constraints = MediaConstraints().apply {
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                    }
                    pc.createAnswer(object : SimpleSdpObserver() {
                        override fun onCreateSuccess(answerDesc: SessionDescription) {
                            Log.d(TAG, "Created local SDP answer (len=${answerDesc.description.length})")
                            pc.setLocalDescription(object : SimpleSdpObserver() {
                                override fun onSetSuccess() {
                                    listener.onLocalSdpCreated(answerDesc.type, answerDesc.description)
                                }

                                override fun onSetFailure(error: String?) {
                                    listener.onWebRtcError("Failed to set local answer: $error")
                                }
                            }, answerDesc)
                        }

                        override fun onCreateFailure(error: String?) {
                            listener.onWebRtcError("Failed to create SDP answer: $error")
                        }
                    }, constraints)
                }

                override fun onSetFailure(error: String?) {
                    listener.onWebRtcError("Failed to set remote offer: $error")
                }
            }, remoteDesc)
        }
    }

    fun handleRemoteAnswer(sdp: String) {
        executor.execute {
            val pc = peerConnection ?: return@execute
            Log.d(TAG, "Applying remote SDP answer (len=${sdp.length})")
            val remoteDesc = SessionDescription(SessionDescription.Type.ANSWER, sdp)
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    flushPendingIceCandidates(pc)
                }

                override fun onSetFailure(error: String?) {
                    listener.onWebRtcError("Failed to set remote answer: $error")
                }
            }, remoteDesc)
        }
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        executor.execute {
            val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
            val pc = peerConnection
            val shouldQueue = synchronized(pendingLock) {
                if (pc == null || !isRemoteDescriptionSet) {
                    pendingRemoteIceCandidates.add(ice)
                    true
                } else {
                    false
                }
            }
            if (shouldQueue) {
                Log.d(TAG, "Queued remote ICE candidate: $sdpMid")
                return@execute
            }
            val added = pc?.addIceCandidate(ice) ?: false
            Log.d(TAG, "Added remote ICE candidate ($sdpMid): $added")
        }
    }

    fun switchCamera() {
        val capturer = videoCapturer ?: return
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                isFrontCamera = isFront
                listener.onCameraSwitched(isFront)
            }

            override fun onCameraSwitchError(errorDescription: String?) {
                listener.onWebRtcError("Camera switch failed: $errorDescription")
            }
        })
    }

    fun setCameraEnabled(enabled: Boolean): Boolean {
        isCameraEnabled = enabled
        localVideoTrack?.setEnabled(enabled)
        return isCameraEnabled
    }

    fun setMicrophoneMuted(muted: Boolean): Boolean {
        isMicMuted = muted
        localAudioTrack?.setEnabled(!muted)
        audioDeviceModule?.setMicrophoneMute(muted)
        return isMicMuted
    }

    fun setAudioInterruptionMuted(muted: Boolean) {
        audioDeviceModule?.setMicrophoneMute(muted || isMicMuted)
        audioDeviceModule?.setSpeakerMute(muted)
        localAudioTrack?.setEnabled(!muted && !isMicMuted)
    }

    fun pauseCaptureForBackground() {
        executor.execute {
            wasCameraEnabledBeforeBackground = isCameraEnabled
            if (isCapturerRunning) {
                try {
                    videoCapturer?.stopCapture()
                    isCapturerRunning = false
                } catch (_: Exception) {
                }
            }
            localVideoTrack?.setEnabled(false)
        }
    }

    fun resumeCaptureFromBackground() {
        executor.execute {
            if (videoCapturer != null && !isCapturerRunning && wasCameraEnabledBeforeBackground) {
                try {
                    videoCapturer?.startCapture(640, 480, 30)
                    isCapturerRunning = true
                    localVideoTrack?.setEnabled(isCameraEnabled)
                } catch (e: Exception) {
                    listener.onWebRtcError("Unable to resume camera capture: ${e.message}")
                }
            }
        }
    }

    fun closeCallResources() {
        executor.execute {
            closeCallResourcesSync()
        }
    }

    fun releaseAll() {
        isDisposed = true
        executor.execute {
            closeCallResourcesSync()
            try {
                audioDeviceModule?.release()
            } catch (_: Exception) {
            }
            audioDeviceModule = null
            try {
                peerConnectionFactory?.dispose()
            } catch (_: Exception) {
            }
            peerConnectionFactory = null
            try {
                eglBase.release()
            } catch (_: Exception) {
            }
        }
        executor.shutdown()
    }

    private fun createLocalTracksSync() {
        val factory = peerConnectionFactory ?: return
        isCameraEnabled = true
        isMicMuted = false
        isFrontCamera = true
        wasCameraEnabledBeforeBackground = true

        audioDeviceModule?.setMicrophoneMute(false)
        audioDeviceModule?.setSpeakerMute(false)

        // Audio
        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
        }
        val aSource = factory.createAudioSource(audioConstraints)
        audioSource = aSource
        localAudioTrack = factory.createAudioTrack("ARDAMSa0", aSource).apply {
            setEnabled(true)
        }

        // Video
        val capturer = createCameraCapturer()
        if (capturer != null) {
            videoCapturer = capturer
            val texHelper = SurfaceTextureHelper.create("CaptureThread", eglBase.eglBaseContext)
            surfaceTextureHelper = texHelper
            val vSource = factory.createVideoSource(capturer.isScreencast)
            videoSource = vSource
            capturer.initialize(texHelper, appContext, vSource.capturerObserver)
            try {
                capturer.startCapture(640, 480, 30)
                isCapturerRunning = true
            } catch (_: Exception) {
                try {
                    capturer.startCapture(640, 480, 24)
                    isCapturerRunning = true
                } catch (e: Exception) {
                    listener.onWebRtcError("Failed to start camera capture: ${e.message}")
                }
            }
            val vTrack = factory.createVideoTrack("ARDAMSv0", vSource).apply {
                setEnabled(true)
            }
            localVideoTrack = vTrack
            mainHandler.post {
                localSinks.forEach { sink -> vTrack.addSink(sink) }
            }
        } else {
            listener.onWebRtcError("No camera device available")
        }
    }

    private fun createPeerConnectionSync() {
        val factory = peerConnectionFactory ?: return
        // Local-only WebRTC configuration: zero STUN/TURN servers, host ICE candidates only.
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        synchronized(pendingLock) {
            isRemoteDescriptionSet = false
            pendingRemoteIceCandidates.clear()
        }

        val pc = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState) {
                Log.d(TAG, "Signaling state -> $newState")
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
                Log.d(TAG, "ICE connection state -> $newState")
                listener.onIceConnectionStateChanged(newState)
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
                Log.d(TAG, "PeerConnection state -> $newState")
                if (newState == PeerConnection.PeerConnectionState.CONNECTED) {
                    listener.onIceConnectionStateChanged(PeerConnection.IceConnectionState.CONNECTED)
                } else if (newState == PeerConnection.PeerConnectionState.FAILED) {
                    listener.onIceConnectionStateChanged(PeerConnection.IceConnectionState.FAILED)
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {}

            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) {
                Log.d(TAG, "ICE gathering state -> $newState")
            }

            override fun onIceCandidate(candidate: IceCandidate) {
                Log.d(TAG, "Local ICE candidate: ${candidate.sdp}")
                listener.onLocalIceCandidate(
                    candidate.sdpMid ?: "0",
                    candidate.sdpMLineIndex,
                    candidate.sdp,
                )
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}

            override fun onAddStream(stream: MediaStream) {
                Log.d(TAG, "onAddStream: video=${stream.videoTracks.size}, audio=${stream.audioTracks.size}")
                stream.audioTracks.firstOrNull()?.let { attachRemoteAudioTrack(it) }
                stream.videoTracks.firstOrNull()?.let { attachRemoteVideoTrack(it) }
            }

            override fun onRemoveStream(stream: MediaStream) {}

            override fun onDataChannel(dataChannel: DataChannel) {}

            override fun onRenegotiationNeeded() {}

            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out MediaStream>) {
                handleReceivedTrack(receiver.track())
            }

            override fun onTrack(transceiver: RtpTransceiver) {
                handleReceivedTrack(transceiver.receiver.track())
            }
        })

        if (pc == null) {
            listener.onWebRtcError("Failed to create PeerConnection")
            return
        }

        val streamIds = listOf("ARDAMS")
        localAudioTrack?.let { pc.addTrack(it, streamIds) }
        localVideoTrack?.let { pc.addTrack(it, streamIds) }
        peerConnection = pc
    }

    private fun handleReceivedTrack(track: MediaStreamTrack?) {
        if (track == null) return
        Log.d(TAG, "Received remote track kind=${track.kind()} id=${track.id()}")
        when (track) {
            is VideoTrack -> attachRemoteVideoTrack(track)
            is AudioTrack -> attachRemoteAudioTrack(track)
        }
    }

    private fun attachRemoteAudioTrack(track: AudioTrack) {
        remoteAudioTrack = track
        track.setEnabled(true)
        track.setVolume(1.0)
        listener.onRemoteTrackStateChanged(
            hasRemoteVideo = remoteVideoTrack != null,
            hasRemoteAudio = true,
        )
    }

    private fun attachRemoteVideoTrack(track: VideoTrack) {
        mainHandler.post {
            val previous = remoteVideoTrack
            if (previous === track) return@post
            if (previous != null) {
                remoteSinks.forEach { sink ->
                    try {
                        previous.removeSink(sink)
                    } catch (_: Exception) {
                    }
                }
            }
            remoteVideoTrack = track
            track.setEnabled(true)
            remoteSinks.forEach { sink -> track.addSink(sink) }
            Log.d(TAG, "Attached remote VideoTrack to ${remoteSinks.size} sinks")
            listener.onRemoteTrackStateChanged(
                hasRemoteVideo = true,
                hasRemoteAudio = remoteAudioTrack != null,
            )
        }
    }

    private fun flushPendingIceCandidates(pc: PeerConnection) {
        val buffered = synchronized(pendingLock) {
            isRemoteDescriptionSet = true
            val copy = pendingRemoteIceCandidates.toList()
            pendingRemoteIceCandidates.clear()
            copy
        }
        Log.d(TAG, "Flushing ${buffered.size} queued remote ICE candidates")
        buffered.forEach { pc.addIceCandidate(it) }
    }

    private fun closeCallResourcesSync() {
        synchronized(pendingLock) {
            isRemoteDescriptionSet = false
            pendingRemoteIceCandidates.clear()
        }

        val lTrack = localVideoTrack
        val rTrack = remoteVideoTrack
        localVideoTrack = null
        remoteVideoTrack = null
        remoteAudioTrack = null

        mainHandler.post {
            localSinks.forEach { sink ->
                try {
                    lTrack?.removeSink(sink)
                } catch (_: Exception) {
                }
            }
            remoteSinks.forEach { sink ->
                try {
                    rTrack?.removeSink(sink)
                } catch (_: Exception) {
                }
            }
        }

        try {
            if (isCapturerRunning) {
                videoCapturer?.stopCapture()
                isCapturerRunning = false
            }
        } catch (_: Exception) {
        }
        try {
            videoCapturer?.dispose()
        } catch (_: Exception) {
        }
        videoCapturer = null

        try {
            surfaceTextureHelper?.dispose()
        } catch (_: Exception) {
        }
        surfaceTextureHelper = null

        try {
            lTrack?.dispose()
        } catch (_: Exception) {
        }
        try {
            localAudioTrack?.dispose()
        } catch (_: Exception) {
        }
        localAudioTrack = null

        try {
            videoSource?.dispose()
        } catch (_: Exception) {
        }
        videoSource = null

        try {
            audioSource?.dispose()
        } catch (_: Exception) {
        }
        audioSource = null

        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (_: Exception) {
        }
        peerConnection = null
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val enumerator: CameraEnumerator = if (Camera2Enumerator.isSupported(appContext)) {
            Camera2Enumerator(appContext)
        } else {
            Camera1Enumerator(true)
        }

        val deviceNames = enumerator.deviceNames
        // Prefer front camera first
        for (name in deviceNames) {
            if (enumerator.isFrontFacing(name)) {
                enumerator.createCapturer(name, null)?.let {
                    isFrontCamera = true
                    return it
                }
            }
        }
        // Fallback to any available camera
        for (name in deviceNames) {
            enumerator.createCapturer(name, null)?.let {
                isFrontCamera = enumerator.isFrontFacing(name)
                return it
            }
        }
        return null
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
