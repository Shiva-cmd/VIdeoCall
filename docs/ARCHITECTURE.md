# Architecture & Signaling Flow

## High-Level System Architecture

This application runs **100% locally** on two Android devices connected to the same Wi-Fi LAN or Mobile Hotspot, with zero external backend, STUN, TURN, or cloud signaling dependencies.

```mermaid
flowchart TB
    subgraph RN["React Native Layer (TypeScript)"]
        UI["App.tsx / HostLobbyScreen / ClientLobbyScreen / CallScreen"]
        Hook["useVideoCall Hook (Single EventEmitter Lifecycle)"]
        Bridge["VideoCallNative & RTCVideoView Native Wrapper"]
        UI --> Hook --> Bridge
    end

    subgraph Android["Native Android Layer (Kotlin)"]
        Module["VideoCallModule (NativeModule + LifecycleEventListener)"]
        ViewMgr["RTCVideoViewManager + SurfaceViewRenderer"]
        Server["LocalSignalingServer (Java-WebSocket Server)"]
        Client["LocalSignalingClient (Java-WebSocket Client)"]
        NSD["NsdDiscoveryManager (_videocall._tcp.)"]
        WebRTC["WebRtcManager (PeerConnection + Camera2 + EglBase)"]
        Audio["CallAudioManager (MODE_IN_COMMUNICATION + AudioFocus)"]
        Net["NetworkMonitor (ConnectivityManager.NetworkCallback)"]

        Module --> Server
        Module --> Client
        Module --> NSD
        Module --> WebRTC
        Module --> Audio
        Module --> Net
        ViewMgr --> WebRTC
    end

    Bridge <-- "Native Methods & DeviceEventEmitter" --> Module
    Server <-- "LAN WebSocket (ws://ip:8888)" --> Client
    WebRTC <-- "Direct P2P RTP/SRTP (Host ICE Candidates Only)" --> PeerWebRTC["Remote Device WebRTC"]
```

## Signaling & Call Establishment Flow

```mermaid
sequenceDiagram
    autonumber
    participant H as Device A (Host / Server)
    participant NSD as Android NSD (mDNS)
    participant C as Device B (Client / User)

    H->>H: startLocalServer() -> Generate Room ID, bind 0.0.0.0:8888
    H->>NSD: Register _videocall._tcp. (roomId, deviceName)

    C->>NSD: startDiscovery()
    NSD-->>C: onHostDiscovered(ip, port, roomId, deviceName)
    C->>H: WebSocket Connect + JOIN_ROOM {roomId, clientId, deviceName}
    H-->>C: JOIN_ACK {roomId, hostName}

    C->>H: startVideoCall() -> CALL_REQUEST {callId, callerName}
    H->>H: Display IncomingCallModal (Accept / Reject)

    alt Host Rejects Call
        H-->>C: CALL_REJECT {reason}
    else Host Accepts Call
        H->>H: acceptCall() -> Start CallAudioManager + Prepare WebRTC PeerConnection & Tracks
        H-->>C: CALL_ACCEPT {callId}
        C->>C: Start CallAudioManager + Prepare WebRTC PeerConnection & Tracks
        C->>C: createOffer() + setLocalDescription()
        C-->>H: SDP_OFFER {sdp, callId}
        H->>H: setRemoteDescription() + createAnswer() + setLocalDescription()
        H-->>C: SDP_ANSWER {sdp, callId}
        C-->>H: ICE_CANDIDATE (Host LAN candidates)
        H-->>C: ICE_CANDIDATE (Host LAN candidates)
        Note over H,C: Direct Two-Way P2P Video & Audio Stream Established
    end

    Note over H,C: Mid-call events: MEDIA_STATE (cam/mic), PING/PONG heartbeat, CALL_END
```

## Native Android Bridge Surface

### Exposed `@ReactMethod` APIs (`VideoCallModule`)
| Method | Description |
| --- | --- |
| `startLocalServer()` | Starts embedded WebSocket server, generates Room ID, registers NSD service, returns `{ roomId, port, primaryIp, ipAddresses, serviceName }`. |
| `stopLocalServer()` | Ends any active call, unregisters NSD, and stops the WebSocket server. |
| `startDiscovery()` / `stopDiscovery()` | Starts/stops Android `NsdManager` mDNS discovery for `_videocall._tcp.`. |
| `connectToHost(ip, port, roomId)` | Connects WebSocket client to Host and completes `JOIN_ROOM` handshake. |
| `disconnectFromHost()` / `reconnectToHost()` | Cleanly closes client connection or triggers manual reconnection. |
| `startVideoCall()` | Sends `CALL_REQUEST` to Host after verifying camera/microphone permissions. |
| `acceptCall()` / `rejectCall()` | Host accepts (initializes WebRTC & audio before replying `CALL_ACCEPT`) or rejects call. |
| `switchCamera()` | Switches active `CameraVideoCapturer` between front and rear cameras. |
| `toggleMicrophone()` / `toggleCamera()` / `toggleSpeakerphone()` | Controls local audio/video tracks and `AudioManager` speaker routing, syncing `MEDIA_STATE` to peer. |
| `endCall()` | Sends `CALL_END` (or `CALL_CANCEL` if ringing) and releases all media/WebRTC resources. |
| `checkPermissions()` / `openAppSettings()` | Inspects runtime Camera/Mic grant state and opens Android App Settings if permanently denied. |
| `getLocalIpAddresses()` | Enumerates active IPv4 LAN/Hotspot addresses via `NetworkInterface`. |

### Exposed Native UI Component (`RTCVideoViewManager`)
- View Name: `RTCVideoView`
- Props: `streamType` (`"local"` | `"remote"`), `mirror` (`boolean`), `objectFit` (`"cover"` | `"contain"`), `zOrderMediaOverlay` (`boolean`).
- Wraps `org.webrtc.SurfaceViewRenderer` initialized with the shared `EglBase.Context` and automatically binds/unbinds sinks on mount/unmount.

## Architectural Decisions
1. **Native Kotlin WebRTC (`stream-webrtc-android`) + Embedded `Java-WebSocket` Server**:
   All camera capture (`Camera2Enumerator`/`Camera1Enumerator`), audio routing (`AudioManager` + `AudioFocus`), WebRTC `PeerConnection`, and signaling run natively in Kotlin rather than relying on an external Node/Python server or pure JS WebRTC wrappers.
2. **Host-Ready Sequencing for `CALL_ACCEPT`**:
   Host prepares its local tracks and `PeerConnection` *before* sending `CALL_ACCEPT` so `SDP_OFFER` from Client never races ahead of Host PeerConnection initialization.
3. **Serialized NSD Resolution Queue**:
   Android's `NsdManager.resolveService()` rejects concurrent resolutions with `FAILURE_ALREADY_ACTIVE`; `NsdDiscoveryManager` serializes resolution requests through a synchronized queue.
4. **Dual Discovery + Manual IP Entry**:
   Android NSD (`_videocall._tcp.`) provides zero-config discovery on standard Wi-Fi LANs, while `NetworkUtils.getLocalIpAddresses()` + manual IP entry guarantees connectivity across mobile hotspots where mDNS multicast may be restricted by OEM firmware.
