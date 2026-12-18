import { Permission, PermissionsAndroid, Platform } from 'react-native';
import type { PermissionStatus } from '../types/videoCall';

const ACCESS_LOCAL_NETWORK =
  'android.permission.ACCESS_LOCAL_NETWORK' as Permission;

export async function requestCameraAndMicPermissions(): Promise<PermissionStatus> {
  if (Platform.OS !== 'android') {
    return {
      camera: true,
      microphone: true,
      localNetwork: true,
      allGranted: true,
    };
  }

  const permsToRequest: Permission[] = [
    PermissionsAndroid.PERMISSIONS.CAMERA,
    PermissionsAndroid.PERMISSIONS.RECORD_AUDIO,
  ];
  const needsLocalNet = Number(Platform.Version) >= 37;
  if (needsLocalNet) {
    permsToRequest.push(ACCESS_LOCAL_NETWORK);
  }

  const results = await PermissionsAndroid.requestMultiple(permsToRequest);

  const camResult = results[PermissionsAndroid.PERMISSIONS.CAMERA];
  const micResult = results[PermissionsAndroid.PERMISSIONS.RECORD_AUDIO];
  const localNetResult = needsLocalNet
    ? results[ACCESS_LOCAL_NETWORK]
    : PermissionsAndroid.RESULTS.GRANTED;

  const camera = camResult === PermissionsAndroid.RESULTS.GRANTED;
  const microphone = micResult === PermissionsAndroid.RESULTS.GRANTED;
  const localNetwork = localNetResult === PermissionsAndroid.RESULTS.GRANTED;
  const neverAskAgain =
    camResult === PermissionsAndroid.RESULTS.NEVER_ASK_AGAIN ||
    micResult === PermissionsAndroid.RESULTS.NEVER_ASK_AGAIN ||
    localNetResult === PermissionsAndroid.RESULTS.NEVER_ASK_AGAIN;

  return {
    camera,
    microphone,
    localNetwork,
    allGranted: camera && microphone && localNetwork,
    neverAskAgain,
  };
}

export function validateHostInput(
  ipInput: string,
  portInput: string,
): { valid: boolean; ip?: string; port?: number; error?: string } {
  const ip = ipInput.trim();
  const port = Number.parseInt(portInput.trim(), 10);

  if (!ip) {
    return { valid: false, error: 'Host IP address is required.' };
  }

  const ipv4Regex =
    /^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$/;
  if (!ipv4Regex.test(ip)) {
    return { valid: false, error: 'Enter a valid IPv4 address (e.g., 192.168.1.15).' };
  }

  if (Number.isNaN(port) || port < 1 || port > 65535) {
    return { valid: false, error: 'Port must be a number between 1 and 65535.' };
  }

  return { valid: true, ip, port };
}

export function formatCallDuration(seconds: number): string {
  const safe = Math.max(0, Math.floor(seconds));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}
