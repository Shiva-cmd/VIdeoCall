import React from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { RTCVideoView } from '../native/VideoCallNative';
import type {
  AudioInterruptionEvent,
  CallStatusEvent,
  MediaState,
  NetworkStatusEvent,
} from '../types/videoCall';
import { formatCallDuration } from '../utils/permissions';
import { StatusPill } from './StatusPill';

interface CallScreenProps {
  call: CallStatusEvent;
  media: MediaState;
  durationSec: number;
  network: NetworkStatusEvent;
  audioInterruption: AudioInterruptionEvent | null;
  errorMessage?: string | null;
  onClearError?: () => void;
  onToggleMic: () => void;
  onToggleCamera: () => void;
  onSwitchCamera: () => void;
  onToggleSpeaker: () => void;
  onEndCall: () => void;
}

export function CallScreen({
  call,
  media,
  durationSec,
  network,
  audioInterruption,
  errorMessage,
  onClearError,
  onToggleMic,
  onToggleCamera,
  onSwitchCamera,
  onToggleSpeaker,
  onEndCall,
}: CallScreenProps) {
  const isOutgoing = call.state === 'outgoing';
  const isReconnecting = call.state === 'reconnecting';
  const isConnected = call.state === 'connected';

  const statusTone = isConnected
    ? 'success'
    : isReconnecting
      ? 'warning'
      : 'info';

  const statusLabel = isConnected
    ? `Live • ${formatCallDuration(durationSec)}`
    : isReconnecting
      ? 'Reconnecting...'
      : isOutgoing
        ? 'Calling Host...'
        : 'Connecting media...';

  return (
    <View style={styles.container}>
      {/* Remote video full-screen */}
      <RTCVideoView
        style={styles.remoteVideo}
        streamType="remote"
        mirror={false}
        objectFit="cover"
        zOrderMediaOverlay={false}
      />

      {(!isConnected || !media.remoteCameraEnabled) && (
        <View style={styles.remoteOverlay} pointerEvents="none">
          <View style={styles.remoteAvatar}>
            <Text style={styles.remoteAvatarText}>
              {(call.peerName || 'P').slice(0, 1).toUpperCase()}
            </Text>
          </View>
          <Text style={styles.remoteOverlayTitle}>
            {call.peerName || 'Remote Peer'}
          </Text>
          <Text style={styles.remoteOverlaySubtitle}>
            {!isConnected
              ? call.reason || statusLabel
              : 'Remote camera is turned off'}
          </Text>
          {!isConnected && (
            <Text style={styles.diagText}>
              ICE: {call.iceState || 'NEW'} • L:{call.localIceCount ?? 0} / R:
              {call.remoteIceCount ?? 0}
            </Text>
          )}
        </View>
      )}

      {/* Top status bar */}
      <View style={styles.topBar}>
        <View style={styles.topRow}>
          <View style={styles.peerMeta}>
            <Text style={styles.peerName} numberOfLines={1}>
              {call.peerName || 'Local Peer'}
            </Text>
            <StatusPill label={statusLabel} tone={statusTone} />
          </View>

          <View style={styles.badgesColumn}>
            {media.remoteMicMuted && (
              <View style={styles.miniBadge}>
                <Text style={styles.miniBadgeText}>Peer Muted</Text>
              </View>
            )}
            {!network.connected && (
              <View style={[styles.miniBadge, styles.warnBadge]}>
                <Text style={styles.miniBadgeText}>No Local Network</Text>
              </View>
            )}
          </View>
        </View>

        {audioInterruption?.interrupted && (
          <View style={styles.interruptionBanner}>
            <Text style={styles.interruptionText}>
              Audio paused: {audioInterruption.reason}
            </Text>
          </View>
        )}

        {errorMessage && (
          <Pressable style={styles.errorBanner} onPress={onClearError}>
            <Text style={styles.errorBannerText} numberOfLines={2}>
              {errorMessage}
            </Text>
          </Pressable>
        )}
      </View>

      {/* Local PiP preview */}
      {!isOutgoing && (
        <View style={styles.pipContainer}>
          <RTCVideoView
            style={styles.pipVideo}
            streamType="local"
            mirror={media.isFrontCamera}
            objectFit="cover"
            zOrderMediaOverlay={true}
          />
          {!media.cameraEnabled && (
            <View style={styles.pipDisabled}>
              <Text style={styles.pipDisabledText}>Cam Off</Text>
            </View>
          )}
        </View>
      )}

      {/* Bottom control dock */}
      <View style={styles.controlsBar}>
        <ControlButton
          label={media.micMuted ? 'Unmute' : 'Mute'}
          active={media.micMuted}
          disabled={isOutgoing}
          onPress={onToggleMic}
        />
        <ControlButton
          label={media.cameraEnabled ? 'Cam Off' : 'Cam On'}
          active={!media.cameraEnabled}
          disabled={isOutgoing}
          onPress={onToggleCamera}
        />
        <ControlButton
          label={media.isFrontCamera ? 'Flip Cam' : 'Front Cam'}
          active={false}
          disabled={isOutgoing || !media.cameraEnabled}
          onPress={onSwitchCamera}
        />
        <ControlButton
          label={media.speakerOn ? 'Speaker' : 'Earpiece'}
          active={!media.speakerOn}
          disabled={isOutgoing}
          onPress={onToggleSpeaker}
        />
        <Pressable
          style={({ pressed }) => [
            styles.endCallBtn,
            pressed && styles.pressed,
          ]}
          onPress={onEndCall}>
          <Text style={styles.endCallText}>End</Text>
        </Pressable>
      </View>
    </View>
  );
}

interface ControlButtonProps {
  label: string;
  active: boolean;
  disabled?: boolean;
  onPress: () => void;
}

function ControlButton({
  label,
  active,
  disabled,
  onPress,
}: ControlButtonProps) {
  return (
    <Pressable
      disabled={disabled}
      style={({ pressed }) => [
        styles.controlBtn,
        active && styles.controlBtnActive,
        disabled && styles.controlBtnDisabled,
        pressed && styles.pressed,
      ]}
      onPress={onPress}>
      <Text
        style={[
          styles.controlText,
          active && styles.controlTextActive,
        ]}>
        {label}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#020617',
  },
  remoteVideo: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    bottom: 0,
  },
  remoteOverlay: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    bottom: 0,
    backgroundColor: 'rgba(15, 23, 42, 0.88)',
    justifyContent: 'center',
    alignItems: 'center',
    padding: 24,
  },
  remoteAvatar: {
    width: 88,
    height: 88,
    borderRadius: 44,
    backgroundColor: '#1E3A8A',
    justifyContent: 'center',
    alignItems: 'center',
    marginBottom: 14,
  },
  remoteAvatarText: {
    color: '#FFFFFF',
    fontSize: 36,
    fontWeight: '700',
  },
  remoteOverlayTitle: {
    color: '#F8FAFC',
    fontSize: 22,
    fontWeight: '700',
  },
  remoteOverlaySubtitle: {
    color: '#94A3B8',
    fontSize: 14,
    marginTop: 6,
    textAlign: 'center',
  },
  diagText: {
    color: '#7DD3FC',
    fontSize: 12,
    fontFamily: 'monospace',
    marginTop: 10,
  },
  topBar: {
    position: 'absolute',
    top: 16,
    left: 16,
    right: 16,
    gap: 8,
  },
  topRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    backgroundColor: 'rgba(2, 6, 23, 0.68)',
    borderRadius: 16,
    padding: 12,
    borderWidth: 1,
    borderColor: 'rgba(51, 65, 85, 0.6)',
  },
  peerMeta: {
    flex: 1,
    gap: 6,
  },
  peerName: {
    color: '#F8FAFC',
    fontSize: 17,
    fontWeight: '700',
  },
  badgesColumn: {
    alignItems: 'flex-end',
    gap: 6,
  },
  miniBadge: {
    backgroundColor: '#334155',
    paddingHorizontal: 8,
    paddingVertical: 4,
    borderRadius: 8,
  },
  warnBadge: {
    backgroundColor: '#991B1B',
  },
  miniBadgeText: {
    color: '#F8FAFC',
    fontSize: 11,
    fontWeight: '600',
  },
  interruptionBanner: {
    backgroundColor: '#78350F',
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 10,
  },
  interruptionText: {
    color: '#FEF3C7',
    fontSize: 12,
    fontWeight: '600',
  },
  errorBanner: {
    backgroundColor: 'rgba(127, 29, 29, 0.92)',
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 10,
  },
  errorBannerText: {
    color: '#FECACA',
    fontSize: 12,
    fontWeight: '600',
  },
  pipContainer: {
    position: 'absolute',
    right: 16,
    bottom: 110,
    width: 116,
    height: 164,
    borderRadius: 16,
    overflow: 'hidden',
    borderWidth: 2,
    borderColor: '#38BDF8',
    backgroundColor: '#0F172A',
  },
  pipVideo: {
    width: '100%',
    height: '100%',
  },
  pipDisabled: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    bottom: 0,
    backgroundColor: '#0F172A',
    justifyContent: 'center',
    alignItems: 'center',
  },
  pipDisabledText: {
    color: '#94A3B8',
    fontSize: 12,
    fontWeight: '600',
  },
  controlsBar: {
    position: 'absolute',
    left: 12,
    right: 12,
    bottom: 20,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    backgroundColor: 'rgba(15, 23, 42, 0.92)',
    borderRadius: 20,
    padding: 10,
    borderWidth: 1,
    borderColor: '#1E293B',
    gap: 6,
  },
  controlBtn: {
    flex: 1,
    backgroundColor: '#1E293B',
    paddingVertical: 13,
    paddingHorizontal: 4,
    borderRadius: 12,
    alignItems: 'center',
  },
  controlBtnActive: {
    backgroundColor: '#F59E0B',
  },
  controlBtnDisabled: {
    opacity: 0.45,
  },
  controlText: {
    color: '#E2E8F0',
    fontSize: 11,
    fontWeight: '700',
  },
  controlTextActive: {
    color: '#0F172A',
  },
  endCallBtn: {
    backgroundColor: '#DC2626',
    paddingVertical: 13,
    paddingHorizontal: 16,
    borderRadius: 12,
    alignItems: 'center',
  },
  endCallText: {
    color: '#FFFFFF',
    fontSize: 12,
    fontWeight: '700',
  },
  pressed: {
    opacity: 0.8,
  },
});
