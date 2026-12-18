/**
 * @format
 */

import React from 'react';
import ReactTestRenderer from 'react-test-renderer';

jest.mock('react-native-safe-area-context', () => {
  const inset = { top: 0, right: 0, bottom: 0, left: 0 };
  return {
    SafeAreaProvider: ({ children }: { children: React.ReactNode }) => children,
    SafeAreaView: ({ children }: { children: React.ReactNode }) => children,
    useSafeAreaInsets: () => inset,
  };
});

jest.mock('react-native', () => {
  const RN = jest.requireActual('react-native');
  class MockNativeEventEmitter {
    addListener() {
      return { remove: jest.fn() };
    }
    removeAllListeners() {}
  }
  RN.NativeEventEmitter = MockNativeEventEmitter;
  RN.NativeModules.VideoCallModule = {
    startLocalServer: jest.fn().mockResolvedValue({
      roomId: 'A7K9M2',
      port: 8888,
      primaryIp: '192.168.1.10',
      serviceName: 'VideoCall-A7K9M2',
      ipAddresses: ['192.168.1.10'],
    }),
    stopLocalServer: jest.fn().mockResolvedValue(true),
    regenerateRoomId: jest.fn().mockResolvedValue('A7K9M2'),
    startDiscovery: jest.fn().mockResolvedValue(true),
    stopDiscovery: jest.fn().mockResolvedValue(true),
    connectToHost: jest.fn().mockResolvedValue({
      roomId: 'A7K9M2',
      hostName: 'Pixel',
      hostIp: '192.168.1.10',
      port: 8888,
    }),
    disconnectFromHost: jest.fn().mockResolvedValue(true),
    reconnectToHost: jest.fn().mockResolvedValue(undefined),
    startVideoCall: jest.fn().mockResolvedValue('call-1'),
    acceptCall: jest.fn().mockResolvedValue(true),
    rejectCall: jest.fn().mockResolvedValue(true),
    switchCamera: jest.fn().mockResolvedValue(true),
    toggleMicrophone: jest.fn().mockResolvedValue(true),
    toggleCamera: jest.fn().mockResolvedValue(false),
    toggleSpeakerphone: jest.fn().mockResolvedValue(true),
    endCall: jest.fn().mockResolvedValue(true),
    getLocalIpAddresses: jest.fn().mockResolvedValue(['192.168.1.10']),
    checkPermissions: jest.fn().mockResolvedValue({
      camera: true,
      microphone: true,
      allGranted: true,
    }),
    openAppSettings: jest.fn().mockResolvedValue(true),
    addListener: jest.fn(),
    removeListeners: jest.fn(),
  };
  RN.requireNativeComponent = jest.fn(() => 'RTCVideoView');
  return RN;
});

import App from '../App';

test('renders Host and Client modes cleanly', async () => {
  let tree: ReactTestRenderer.ReactTestRenderer;
  await ReactTestRenderer.act(async () => {
    tree = ReactTestRenderer.create(<App />);
  });
  const json = JSON.stringify(tree!.toJSON());
  expect(json).toContain('Local P2P VideoCall');
  expect(json).toContain('Host Signaling Server');
});
