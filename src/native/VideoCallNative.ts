import {
  NativeEventEmitter,
  NativeModules,
  requireNativeComponent,
  ViewProps,
} from 'react-native';
import type {
  AudioInterruptionEvent,
  CallStatusEvent,
  ConnectionStatusEvent,
  DiscoveredHost,
  JoinResult,
  LifecycleStatusEvent,
  MediaState,
  NativeErrorEvent,
  NetworkStatusEvent,
  PermissionStatus,
  ServerInfo,
} from '../types/videoCall';

export interface RTCVideoViewProps extends ViewProps {
  streamType: 'local' | 'remote';
  mirror?: boolean;
  objectFit?: 'cover' | 'contain';
  zOrderMediaOverlay?: boolean;
}

interface VideoCallNativeInterface {
  startLocalServer(): Promise<ServerInfo>;
  stopLocalServer(): Promise<boolean>;
  regenerateRoomId(): Promise<ServerInfo | string>;
  startDiscovery(): Promise<boolean>;
  stopDiscovery(): Promise<boolean>;
  connectToHost(ip: string, port: number, roomId: string): Promise<JoinResult>;
  disconnectFromHost(): Promise<boolean>;
  reconnectToHost(): Promise<void>;
  startVideoCall(): Promise<string>;
  acceptCall(): Promise<boolean>;
  rejectCall(): Promise<boolean>;
  switchCamera(): Promise<boolean>;
  toggleMicrophone(): Promise<boolean>;
  toggleCamera(): Promise<boolean>;
  toggleSpeakerphone(): Promise<boolean>;
  endCall(): Promise<boolean>;
  getLocalIpAddresses(): Promise<string[]>;
  checkPermissions(): Promise<PermissionStatus>;
  openAppSettings(): Promise<boolean>;
  addListener(eventName: string): void;
  removeListeners(count: number): void;
}

const NativeModule = NativeModules.VideoCallModule as VideoCallNativeInterface;

export const RTCVideoView =
  requireNativeComponent<RTCVideoViewProps>('RTCVideoView');

export const videoCallEmitter = new NativeEventEmitter(
  NativeModule as unknown as ConstructorParameters<typeof NativeEventEmitter>[0],
);

export type VideoCallEventMap = {
  onConnectionStateChanged: ConnectionStatusEvent;
  onCallStateChanged: CallStatusEvent;
  onMediaStateChanged: MediaState;
  onHostDiscovered: DiscoveredHost;
  onHostLost: { serviceName: string };
  onNsdRegistered: { serviceName: string };
  onNetworkStateChanged: NetworkStatusEvent;
  onAudioInterruption: AudioInterruptionEvent;
  onLifecycleStateChanged: LifecycleStatusEvent;
  onPermissionsChanged: PermissionStatus;
  onError: NativeErrorEvent;
};

export const VideoCallNative = {
  startLocalServer: () => NativeModule.startLocalServer(),
  stopLocalServer: () => NativeModule.stopLocalServer(),
  regenerateRoomId: () => NativeModule.regenerateRoomId(),
  startDiscovery: () => NativeModule.startDiscovery(),
  stopDiscovery: () => NativeModule.stopDiscovery(),
  connectToHost: (ip: string, port: number, roomId = '') =>
    NativeModule.connectToHost(ip, port, roomId),
  disconnectFromHost: () => NativeModule.disconnectFromHost(),
  reconnectToHost: () => NativeModule.reconnectToHost(),
  startVideoCall: () => NativeModule.startVideoCall(),
  acceptCall: () => NativeModule.acceptCall(),
  rejectCall: () => NativeModule.rejectCall(),
  switchCamera: () => NativeModule.switchCamera(),
  toggleMicrophone: () => NativeModule.toggleMicrophone(),
  toggleCamera: () => NativeModule.toggleCamera(),
  toggleSpeakerphone: () => NativeModule.toggleSpeakerphone(),
  endCall: () => NativeModule.endCall(),
  getLocalIpAddresses: () => NativeModule.getLocalIpAddresses(),
  checkPermissions: () => NativeModule.checkPermissions(),
  openAppSettings: () => NativeModule.openAppSettings(),
};
