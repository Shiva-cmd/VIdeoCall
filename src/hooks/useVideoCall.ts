import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState, AppStateStatus } from 'react-native';
import {
  VideoCallNative,
  videoCallEmitter,
  VideoCallEventMap,
} from '../native/VideoCallNative';
import type {
  AppMode,
  AudioInterruptionEvent,
  CallLogEntry,
  CallStatusEvent,
  ConnectionStatusEvent,
  DiscoveredHost,
  MediaState,
  NetworkStatusEvent,
  PermissionStatus,
  ServerInfo,
} from '../types/videoCall';
import { requestCameraAndMicPermissions } from '../utils/permissions';

const INITIAL_CONNECTION: ConnectionStatusEvent = {
  mode: 'idle',
  state: 'idle',
  detail: 'Select Host or Client mode to begin',
  roomId: '',
  hostIp: '',
  port: 8888,
  peerName: '',
  reconnectAttempt: 0,
  ipAddresses: [],
};

const INITIAL_CALL: CallStatusEvent = {
  state: 'idle',
  callId: '',
  peerName: '',
  reason: '',
};

const INITIAL_MEDIA: MediaState = {
  cameraEnabled: true,
  micMuted: false,
  speakerOn: true,
  isFrontCamera: true,
  remoteCameraEnabled: true,
  remoteMicMuted: false,
};

function makeLog(
  message: string,
  level: CallLogEntry['level'] = 'info',
): CallLogEntry {
  const now = new Date();
  const timestamp = now.toTimeString().slice(0, 8);
  return {
    id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
    timestamp,
    message,
    level,
  };
}

export function useVideoCall() {
  const [selectedMode, setSelectedMode] = useState<AppMode>('host');
  const [serverInfo, setServerInfo] = useState<ServerInfo | null>(null);
  const [connection, setConnection] =
    useState<ConnectionStatusEvent>(INITIAL_CONNECTION);
  const [call, setCall] = useState<CallStatusEvent>(INITIAL_CALL);
  const [media, setMedia] = useState<MediaState>(INITIAL_MEDIA);
  const [permissions, setPermissions] = useState<PermissionStatus>({
    camera: false,
    microphone: false,
    allGranted: false,
  });
  const [discoveredHosts, setDiscoveredHosts] = useState<DiscoveredHost[]>([]);
  const [isDiscovering, setIsDiscovering] = useState(false);
  const [network, setNetwork] = useState<NetworkStatusEvent>({
    connected: true,
    transport: 'wifi',
  });
  const [audioInterruption, setAudioInterruption] =
    useState<AudioInterruptionEvent | null>(null);
  const [callDurationSec, setCallDurationSec] = useState(0);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [logs, setLogs] = useState<CallLogEntry[]>([]);

  const isMountedRef = useRef(true);

  const appendLog = useCallback(
    (message: string, level: CallLogEntry['level'] = 'info') => {
      if (!isMountedRef.current) return;
      setLogs(prev => [makeLog(message, level), ...prev].slice(0, 25));
    },
    [],
  );

  const refreshPermissions = useCallback(async () => {
    try {
      const status = await VideoCallNative.checkPermissions();
      if (isMountedRef.current) {
        setPermissions(prev => ({
          ...status,
          neverAskAgain: status.allGranted ? false : prev.neverAskAgain,
        }));
      }
      return status;
    } catch {
      return { camera: false, microphone: false, allGranted: false };
    }
  }, []);

  const ensurePermissions = useCallback(async (): Promise<boolean> => {
    const current = await refreshPermissions();
    if (current.allGranted) return true;
    const requested = await requestCameraAndMicPermissions();
    if (isMountedRef.current) {
      setPermissions(requested);
    }
    if (!requested.allGranted) {
      setErrorMessage(
        requested.neverAskAgain
          ? 'Camera, Microphone & Local Network permissions are permanently denied. Please enable them in App Settings.'
          : 'Camera, Microphone, and Local Network permissions are required.',
      );
      appendLog('Required permissions denied by user', 'warn');
    } else {
      setErrorMessage(null);
      appendLog('Camera, Microphone & Local Network permissions granted');
    }
    return requested.allGranted;
  }, [appendLog, refreshPermissions]);

  // Register native listeners once; clean up on unmount to prevent duplicate listeners
  useEffect(() => {
    isMountedRef.current = true;
    refreshPermissions();

    const subscribe = <K extends keyof VideoCallEventMap>(
      event: K,
      handler: (data: VideoCallEventMap[K]) => void,
    ) =>
      videoCallEmitter.addListener(
        event,
        handler as (...args: readonly object[]) => void,
      );

    const subs = [
      subscribe('onConnectionStateChanged', data => {
        setConnection(data);
        appendLog(
          `[${data.mode.toUpperCase()}] ${data.state}: ${data.detail}`,
          data.state === 'error' ? 'error' : 'info',
        );
      }),
      subscribe('onCallStateChanged', data => {
        setCall(data);
        if (data.state === 'idle' || data.state === 'ended' || data.state === 'rejected') {
          setAudioInterruption(null);
        }
        appendLog(
          `Call -> ${data.state}${data.reason ? ` (${data.reason})` : ''}`,
          data.state === 'rejected' ? 'warn' : 'info',
        );
      }),
      subscribe('onMediaStateChanged', data => {
        setMedia(data);
      }),
      subscribe('onHostDiscovered', host => {
        setDiscoveredHosts(prev => {
          const filtered = prev.filter(h => h.serviceName !== host.serviceName);
          return [host, ...filtered];
        });
        appendLog(`Discovered host ${host.deviceName} (${host.hostIp}:${host.port})`);
      }),
      subscribe('onHostLost', ({ serviceName }) => {
        setDiscoveredHosts(prev =>
          prev.filter(h => h.serviceName !== serviceName),
        );
      }),
      subscribe('onNetworkStateChanged', data => {
        setNetwork(data);
        appendLog(
          `Network: ${data.connected ? data.transport : 'disconnected'}`,
          data.connected ? 'info' : 'warn',
        );
      }),
      subscribe('onAudioInterruption', data => {
        setAudioInterruption(data.interrupted ? data : null);
        appendLog(
          data.interrupted
            ? `Audio interrupted: ${data.reason}`
            : 'Audio focus restored',
          data.interrupted ? 'warn' : 'info',
        );
      }),
      subscribe('onPermissionsChanged', status => {
        setPermissions(prev => ({
          ...status,
          neverAskAgain: status.allGranted ? false : prev.neverAskAgain,
        }));
      }),
      subscribe('onLifecycleStateChanged', ({ state }) => {
        appendLog(`App moved to ${state}`);
      }),
      subscribe('onError', err => {
        setErrorMessage(err.message);
        appendLog(`Error [${err.code}]: ${err.message}`, 'error');
      }),
    ];

    const appStateSub = AppState.addEventListener(
      'change',
      (nextState: AppStateStatus) => {
        if (nextState === 'active') {
          refreshPermissions();
        }
      },
    );

    return () => {
      isMountedRef.current = false;
      subs.forEach(s => s.remove());
      appStateSub.remove();
    };
  }, [appendLog, refreshPermissions]);

  // Call duration timer
  useEffect(() => {
    if (call.state !== 'connected') {
      if (call.state === 'idle' || call.state === 'ended' || call.state === 'rejected') {
        setCallDurationSec(0);
      }
      return;
    }
    const timer = setInterval(() => {
      setCallDurationSec(prev => prev + 1);
    }, 1000);
    return () => clearInterval(timer);
  }, [call.state]);

  const startHostServer = useCallback(async () => {
    setErrorMessage(null);
    const ok = await ensurePermissions();
    if (!ok) return;
    try {
      const info = await VideoCallNative.startLocalServer();
      setServerInfo(info);
      setCall(INITIAL_CALL);
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to start local server';
      setErrorMessage(msg);
    }
  }, [ensurePermissions]);

  const stopHostServer = useCallback(async () => {
    setErrorMessage(null);
    try {
      await VideoCallNative.stopLocalServer();
      setServerInfo(null);
      setCall(INITIAL_CALL);
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to stop local server';
      setErrorMessage(msg);
    }
  }, []);

  const regenerateRoomId = useCallback(async () => {
    setErrorMessage(null);
    const ok = await ensurePermissions();
    if (!ok) return;
    try {
      const result = await VideoCallNative.regenerateRoomId();
      if (typeof result === 'object' && result !== null && 'roomId' in result) {
        setServerInfo(result);
      }
      appendLog('Generated new Room ID');
    } catch (e: unknown) {
      const msg =
        e instanceof Error ? e.message : 'Failed to generate new Room ID';
      setErrorMessage(msg);
    }
  }, [appendLog, ensurePermissions]);

  const startNsdDiscovery = useCallback(async () => {
    setErrorMessage(null);
    const ok = await ensurePermissions();
    if (!ok) return;
    try {
      setDiscoveredHosts([]);
      await VideoCallNative.startDiscovery();
      setIsDiscovering(true);
      appendLog('Started NSD local host discovery');
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to start discovery';
      setErrorMessage(msg);
    }
  }, [appendLog, ensurePermissions]);

  const stopNsdDiscovery = useCallback(async () => {
    try {
      await VideoCallNative.stopDiscovery();
      setIsDiscovering(false);
    } catch {
      setIsDiscovering(false);
    }
  }, []);

  const connectToHost = useCallback(
    async (ip: string, port: number, roomId = '') => {
      setErrorMessage(null);
      const ok = await ensurePermissions();
      if (!ok) return;
      try {
        await VideoCallNative.connectToHost(ip, port, roomId);
        setIsDiscovering(false);
      } catch (e: unknown) {
        const msg = e instanceof Error ? e.message : 'Unable to connect to Host';
        setErrorMessage(msg);
        throw e;
      }
    },
    [ensurePermissions],
  );

  const disconnectFromHost = useCallback(async () => {
    setErrorMessage(null);
    try {
      await VideoCallNative.disconnectFromHost();
      setCall(INITIAL_CALL);
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to disconnect';
      setErrorMessage(msg);
    }
  }, []);

  const reconnectToHost = useCallback(async () => {
    setErrorMessage(null);
    try {
      await VideoCallNative.reconnectToHost();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Reconnect failed';
      setErrorMessage(msg);
    }
  }, []);

  const startVideoCall = useCallback(async () => {
    setErrorMessage(null);
    const ok = await ensurePermissions();
    if (!ok) return;
    try {
      await VideoCallNative.startVideoCall();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Unable to start video call';
      setErrorMessage(msg);
    }
  }, [ensurePermissions]);

  const acceptCall = useCallback(async () => {
    setErrorMessage(null);
    const ok = await ensurePermissions();
    if (!ok) return;
    try {
      await VideoCallNative.acceptCall();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Unable to accept call';
      setErrorMessage(msg);
    }
  }, [ensurePermissions]);

  const rejectCall = useCallback(async () => {
    setErrorMessage(null);
    try {
      await VideoCallNative.rejectCall();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Unable to reject call';
      setErrorMessage(msg);
    }
  }, []);

  const endCall = useCallback(async () => {
    try {
      await VideoCallNative.endCall();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to end call';
      setErrorMessage(msg);
    }
  }, []);

  const switchCamera = useCallback(async () => {
    try {
      await VideoCallNative.switchCamera();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to switch camera';
      setErrorMessage(msg);
    }
  }, []);

  const toggleMicrophone = useCallback(async () => {
    try {
      await VideoCallNative.toggleMicrophone();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to toggle mic';
      setErrorMessage(msg);
    }
  }, []);

  const toggleCamera = useCallback(async () => {
    try {
      await VideoCallNative.toggleCamera();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to toggle camera';
      setErrorMessage(msg);
    }
  }, []);

  const toggleSpeakerphone = useCallback(async () => {
    try {
      await VideoCallNative.toggleSpeakerphone();
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'Failed to toggle speaker';
      setErrorMessage(msg);
    }
  }, []);

  const switchMode = useCallback(
    async (mode: 'host' | 'client') => {
      if (mode === selectedMode) return;
      if (connection.mode === 'host' && connection.state !== 'idle') {
        await stopHostServer();
      } else if (connection.mode === 'client' && connection.state !== 'idle') {
        await disconnectFromHost();
      }
      if (isDiscovering) {
        await stopNsdDiscovery();
      }
      setErrorMessage(null);
      setCall(INITIAL_CALL);
      setSelectedMode(mode);
    },
    [
      connection.mode,
      connection.state,
      disconnectFromHost,
      isDiscovering,
      selectedMode,
      stopHostServer,
      stopNsdDiscovery,
    ],
  );

  const openAppSettings = useCallback(async () => {
    await VideoCallNative.openAppSettings();
  }, []);

  const clearError = useCallback(() => setErrorMessage(null), []);
  const dismissCallStatus = useCallback(() => setCall(INITIAL_CALL), []);

  return {
    selectedMode,
    switchMode,
    serverInfo,
    connection,
    call,
    media,
    permissions,
    discoveredHosts,
    isDiscovering,
    network,
    audioInterruption,
    callDurationSec,
    errorMessage,
    logs,
    clearError,
    dismissCallStatus,
    ensurePermissions,
    openAppSettings,
    startHostServer,
    stopHostServer,
    regenerateRoomId,
    startNsdDiscovery,
    stopNsdDiscovery,
    connectToHost,
    disconnectFromHost,
    reconnectToHost,
    startVideoCall,
    acceptCall,
    rejectCall,
    endCall,
    switchCamera,
    toggleMicrophone,
    toggleCamera,
    toggleSpeakerphone,
  };
}
