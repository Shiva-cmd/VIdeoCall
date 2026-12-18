# Local Peer-to-Peer Video Calling App (Android)

A React Native (TypeScript) + Native Android (Kotlin) peer-to-peer video calling application that operates **entirely over a local Wi-Fi network or Mobile Hotspot** without any cloud backend, Firebase, Supabase, STUN, TURN, or external signaling server.

## Features
- **Host (Server) & Client (User) Modes** in a single Android application.
- **Zero-Cloud Local Signaling**: Embedded `Java-WebSocket` signaling server running natively in Kotlin on the Host device with unique Room ID generation and local IPv4 discovery.
- **Automatic Host Discovery + Manual IP Fallback**: Android Network Service Discovery (`NsdManager` `_videocall._tcp.`) with queued resolution plus direct `IP:Port` + optional Room ID connection.
- **Native Kotlin WebRTC Engine**: `PeerConnection` with local `host` ICE candidates only, `Camera2Enumerator` / `Camera1Enumerator` camera capture, hardware AEC/NS audio (`JavaAudioDeviceModule`), and native `SurfaceViewRenderer` UI components (`RTCVideoView`).
- **Full Call Controls**: Initiate call, Host incoming call Accept/Reject modal, live local PiP + fullscreen remote video, mute/unmute mic, enable/disable camera, front/rear camera switch, speaker/earpiece toggle, and two-way call termination.
- **Lifecycle, Network & Resource Resilience**: `ConnectivityManager` monitoring, exponential-backoff auto-reconnection + manual reconnect, background/foreground camera pause/resume, Android `AudioFocus` interruption handling, runtime permission denial/Settings recovery, and deterministic resource disposal.

## Architecture & Documentation
- [Architecture & Signaling Flow Diagrams](docs/ARCHITECTURE.md)
- [Connection Handling, Lifecycle Management & Known Limitations](docs/LIFECYCLE_AND_LIMITATIONS.md)

## Deliverables
| Deliverable | Location / Status |
| --- | --- |
| Complete React Native (TypeScript) source code | [`App.tsx`](App.tsx), [`src/`](src/) |
| Native Android Kotlin implementation | [`android/app/src/main/java/com/videocall/`](android/app/src/main/java/com/videocall/) |
| README & setup instructions | [`README.md`](README.md) |
| Architecture & signaling flow diagram | [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) |
| List of dependencies used | See [Tech Stack & Dependencies](#tech-stack--dependencies), [`package.json`](package.json), and [`android/app/build.gradle`](android/app/build.gradle) |
| APK for testing | [Download APK (Google Drive)](https://drive.google.com/file/d/1-qrsxK44zHzhfqkn8Wi3cDOEsmjqk637/view?usp=sharing) / [`deliverables/LocalVideoCall-v1.0.apk`](deliverables/LocalVideoCall-v1.0.apk) |
| Screen recording of a two-device video call | [Demo Video 1 (Google Drive)](https://drive.google.com/file/d/1GPFoRPuUjrIQZTkxp6VboBOdbrbna_ef/view?usp=sharing) • [Demo Video 2 (Google Drive)](https://drive.google.com/file/d/1hQ6lu9UbAwDj1iqfxBEdsu70U2oWLcd6/view?usp=sharing) |
| Connection handling & lifecycle documentation | [`docs/LIFECYCLE_AND_LIMITATIONS.md`](docs/LIFECYCLE_AND_LIMITATIONS.md) |
| Known limitations & unresolved issues | [`docs/LIFECYCLE_AND_LIMITATIONS.md`](docs/LIFECYCLE_AND_LIMITATIONS.md#4-known-limitations--unresolved-issues) |

## Tech Stack & Dependencies
| Layer | Dependency / API | Purpose |
| --- | --- | --- |
| UI & State | `react` (`19.3.0`), `react-native` (`0.89.1`), TypeScript (`6.0.3`), `react-native-safe-area-context` (`^5.5.2`) | React Native UI, TypeScript types, hooks, safe-area layout |
| WebRTC | `io.getstream:stream-webrtc-android:1.3.10` | Native Android WebRTC (`PeerConnectionFactory`, `Camera2Enumerator`, `SurfaceViewRenderer`, `JavaAudioDeviceModule`) |
| Local Signaling | `org.java-websocket:Java-WebSocket:1.6.0` | Embedded RFC-6455 WebSocket server (Host) and client (Client) |
| Discovery | Android `android.net.nsd.NsdManager` | Zero-config mDNS host discovery (`_videocall._tcp.`) |
| Audio & Network | Android `AudioManager`, `AudioFocusRequest`, `ConnectivityManager` | In-call routing, audio focus interruption handling, LAN state monitoring |
| Testing | `jest` (`^29.6.3`), `react-test-renderer`, `junit:4.13.2` | React Native TypeScript & Kotlin protocol unit tests |

## Prerequisites
- Node.js `>= 22.11.0`
- JDK 17
- Android SDK (compileSdk 37 / minSdk 24) & ADB
- Two physical Android devices on the same Wi-Fi network (without AP isolation) or connected via one device's Mobile Hotspot.

## Setup & Build Instructions

1. **Install JavaScript dependencies**:
   ```sh
   npm install
   # or: yarn install
   ```

2. **Run TypeScript, Lint, and Unit Tests**:
   ```sh
   npx tsc --noEmit
   npm run lint
   npm test
   cd android && ./gradlew testDebugUnitTest
   ```

3. **Build Debug or Release APK**:
   ```sh
   cd android
   ./gradlew assembleRelease
   ```
   The generated APK will be located at:
   - `android/app/build/outputs/apk/release/app-release.apk`
   *(Debug APK: `./gradlew assembleDebug` -> `android/app/build/outputs/apk/debug/app-debug.apk`)*


## Two-Device Verification Walkthrough
1. Connect **Device A** and **Device B** to the same Wi-Fi router (without AP isolation) or turn on Mobile Hotspot on Device A and connect Device B to it.
2. On **Device A (Host)**: Select **Host (Server)** -> Grant Camera, Mic, and Local Network (Android 17+) permissions -> Tap **Start Local Server**. Note the Room ID and Primary IP address.
3. On **Device B (Client)**: Select **Client (User)** -> Tap **Scan** to discover Device A via Android NSD (or enter Device A's IP, port `8888`, and optional Room ID) -> Tap **Connect**.
4. Tap **Start Video Call** on Device B -> Verify the Incoming Call modal appears on Device A -> Test **Reject** and **Accept**.
5. During the active call, verify two-way video/audio, **Flip Cam**, **Mute**, **Cam Off**, **Speaker**, background/foreground transitions, Wi-Fi toggle (disconnect/reconnect), and **End** from either device.
