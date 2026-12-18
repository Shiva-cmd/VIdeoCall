# Connection Handling, Lifecycle Management & Known Limitations

## 1. Connection Handling & Reconnection
- **Local IP & Hotspot Support**: `NetworkUtils.getLocalIpAddresses()` enumerates active `NetworkInterface` entries (prioritizing `wlan*`, `ap*`, `swlan*`, `eth*`) so both standard Wi-Fi LANs and Android Mobile Hotspots display the reachable IPv4 address.
- **Heartbeat & Failure Detection**:
  - `LocalSignalingServer` and `LocalSignalingClient` enable WebSocket ping/pong (`connectionLostTimeout = 10s`) plus an application-level `PING`/`PONG` heartbeat every 4 seconds (14-second timeout).
  - `NetworkMonitor` registers a `ConnectivityManager.NetworkCallback` (with local-interface fallback for hotspot hosts) to detect Wi-Fi drops and recoveries immediately.
- **Automatic & Manual Reconnection**:
  - When an established Client connection drops unexpectedly, `VideoCallModule` enters `reconnecting` state and schedules exponential backoff retries (`1s, 2s, 4s, 8s, 15s`, up to 5 attempts).
  - If the local network comes back online while `reconnecting`, `NetworkMonitor` triggers an immediate reconnect attempt without waiting for the remaining backoff timer.
  - On the Host side, if a peer disconnects mid-call, Host holds a 20-second reconnection grace window in `reconnecting` state. If the same `clientId` rejoins and sends a fresh `SDP_OFFER`, media resumes automatically; otherwise Host cleans up call resources cleanly.
  - During ICE degradation (`DISCONNECTED` / `FAILED`), Client triggers an ICE restart offer when signaling is available.

## 2. Application Lifecycle Management
- **Background / Foreground Transitions**:
  - `VideoCallModule` implements React Native's `LifecycleEventListener`.
  - On `onHostPause` during an active call, `WebRtcManager.pauseCaptureForBackground()` stops the `CameraVideoCapturer` (respecting Android's background camera restriction), disables the local video track, and sends `MEDIA_STATE` (`cameraEnabled: false`) to the remote peer.
  - On `onHostResume`, permissions are re-checked (`onPermissionsChanged`) and camera capture automatically resumes if it was enabled prior to backgrounding.
- **Permissions Denial & Recovery**:
  - Client and Host flows verify `CAMERA`, `RECORD_AUDIO`, and (on Android 17+ / API 37+) `ACCESS_LOCAL_NETWORK` permissions before accessing hardware or NSD/LAN sockets (`startLocalServer`, `startDiscovery`, `connectToHost`, `startVideoCall`, `acceptCall`).
  - If denied, a prominent banner lets the user re-prompt; if permanently denied (`never_ask_again`), the banner routes directly to Android App Settings via `openAppSettings()`. Returning to the app automatically updates permission status via `onHostResume`.
- **Audio Interruptions & Routing**:
  - `CallAudioManager` switches `AudioManager.mode` to `MODE_IN_COMMUNICATION`, uses `setCommunicationDevice` on Android 12+ (API 31+, with `isSpeakerphoneOn` fallback) for speaker/earpiece routing, requests transient voice-communication audio focus (`AudioFocusRequest` on API 26+), and listens for `AUDIOFOCUS_LOSS`, `AUDIOFOCUS_LOSS_TRANSIENT`, and `AUDIOFOCUS_GAIN`.
  - During an interruption (e.g., incoming cellular call or media app taking focus), WebRTC microphone/speaker audio is safely muted and an `onAudioInterruption` banner is shown; audio restores automatically on `AUDIOFOCUS_GAIN`.

## 3. Resource Management & Duplicate Listener Prevention
- **Zero Resource Leaks**:
  - `endCall()` / `cleanupCallResources()` stops `CameraVideoCapturer`, disposes `SurfaceTextureHelper`, video/audio sources and tracks, closes & disposes `PeerConnection`, removes all video sinks on the main thread, abandons audio focus, and restores the prior `AudioManager.mode` and speakerphone state.
  - `RTCVideoViewManager.onDropViewInstance` unregisters sinks and calls `SurfaceViewRenderer.release()` safely.
  - `VideoCallModule.invalidate()` tears down NSD (`MulticastLock` included), signaling server/client, `NetworkMonitor`, `PeerConnectionFactory`, and `EglBase`.
- **Preventing Duplicate Listeners**:
  - `useVideoCall` registers all `NativeEventEmitter` subscriptions inside a single mount `useEffect` and removes every subscription (`.remove()`) on unmount.
  - `LocalSignalingServer` enforces one active client session per room (replacing stale sockets only for the same `clientId` on reconnect and rejecting third-party peers with `ROOM_ERROR`).

## 4. Known Limitations & Unresolved Issues
1. **Local Host ICE Candidates Only (No STUN/TURN)**:
   - By design, `PeerConnection.RTCConfiguration` uses an empty `iceServers` list (`host` candidates only). Devices must reside on the same routable local subnet (same Wi-Fi AP or one device's Mobile Hotspot).
   - **AP / Client Isolation**: Public/enterprise/guest Wi-Fi networks with AP Isolation enabled block direct peer-to-peer UDP/TCP traffic between clients, preventing both WebSocket signaling and WebRTC media even on the same SSID.
   - **Dual-Stack / Multi-Homed Interfaces**: If one device simultaneously has an active VPN or corporate tunnel alongside Wi-Fi, ICE may require interface alignment or disabling the VPN for direct LAN media routing.
2. **Android NSD Multicast Reliability Across OEMs**:
   - Some Android devices/routers drop mDNS multicast packets or suppress NSD across a Mobile Hotspot boundary. Manual IP + Port entry is provided as a guaranteed fallback.
3. **Background Audio Without Foreground Service**:
   - Camera capture pauses when backgrounded (Android 11+ restriction). Short background transitions keep the WebSocket and audio alive, but prolonged backgrounding under aggressive OEM battery optimization (Doze/App Standby) may suspend background sockets because a dedicated Android `ForegroundService` notification is not currently attached.
4. **Two-Party (1:1) Topology**:
   - The embedded `LocalSignalingServer` is designed for a 1:1 Host–Client session. Multi-party mesh/SFU calls are outside the scope of this assignment.
5. **Unencrypted Local LAN Signaling (`ws://`)**:
   - WebSocket signaling uses plaintext `ws://` on the trusted local LAN (WebRTC media itself remains DTLS-SRTP encrypted end-to-end). Supporting `wss://` on LAN would require self-signed certificate pinning or pairing tokens.
