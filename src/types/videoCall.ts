export type AppMode = 'idle' | 'host' | 'client';

export type ConnectionState =
  | 'idle'
  | 'starting'
  | 'listening'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'disconnected'
  | 'error';

export type CallState =
  | 'idle'
  | 'outgoing'
  | 'incoming'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'ended'
  | 'rejected';

export interface ServerInfo {
  roomId: string;
  port: number;
  primaryIp: string;
  serviceName: string;
  ipAddresses: string[];
}

export interface JoinResult {
  roomId: string;
  hostName: string;
  hostIp: string;
  port: number;
}

export interface DiscoveredHost {
  serviceName: string;
  hostIp: string;
  port: number;
  roomId: string;
  deviceName: string;
}

export interface ConnectionStatusEvent {
  mode: AppMode;
  state: ConnectionState;
  detail: string;
  roomId: string;
  hostIp: string;
  port: number;
  peerName: string;
  reconnectAttempt: number;
  ipAddresses: string[];
}

export interface CallStatusEvent {
  state: CallState;
  callId: string;
  peerName: string;
  reason: string;
  iceState?: string;
  localIceCount?: number;
  remoteIceCount?: number;
  hasRemoteVideo?: boolean;
  hasRemoteAudio?: boolean;
}

export interface MediaState {
  cameraEnabled: boolean;
  micMuted: boolean;
  speakerOn: boolean;
  isFrontCamera: boolean;
  remoteCameraEnabled: boolean;
  remoteMicMuted: boolean;
}

export interface PermissionStatus {
  camera: boolean;
  microphone: boolean;
  localNetwork?: boolean;
  allGranted: boolean;
  neverAskAgain?: boolean;
}

export interface NetworkStatusEvent {
  connected: boolean;
  transport: string;
}

export interface AudioInterruptionEvent {
  interrupted: boolean;
  reason: string;
}

export interface LifecycleStatusEvent {
  state: 'foreground' | 'background';
}

export interface NativeErrorEvent {
  code: string;
  message: string;
}

export interface CallLogEntry {
  id: string;
  timestamp: string;
  message: string;
  level: 'info' | 'warn' | 'error';
}
