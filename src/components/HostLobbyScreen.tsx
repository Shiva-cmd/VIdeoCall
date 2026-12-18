import React from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import type {
  CallLogEntry,
  ConnectionStatusEvent,
  ServerInfo,
} from '../types/videoCall';
import { ActivityLogCard } from './ActivityLogCard';
import { StatusPill } from './StatusPill';

interface HostLobbyScreenProps {
  serverInfo: ServerInfo | null;
  connection: ConnectionStatusEvent;
  logs: CallLogEntry[];
  onStartServer: () => void;
  onStopServer: () => void;
  onRegenerateRoomId: () => void;
}

export function HostLobbyScreen({
  serverInfo,
  connection,
  logs,
  onStartServer,
  onStopServer,
  onRegenerateRoomId,
}: HostLobbyScreenProps) {
  const isRunning =
    connection.mode === 'host' &&
    connection.state !== 'idle' &&
    connection.state !== 'error';

  const statusTone =
    connection.state === 'connected'
      ? 'success'
      : connection.state === 'listening'
        ? 'info'
        : connection.state === 'error'
          ? 'danger'
          : 'neutral';

  return (
    <ScrollView
      style={styles.scroll}
      contentContainerStyle={styles.content}
      showsVerticalScrollIndicator={false}>
      <View style={styles.card}>
        <View style={styles.headerRow}>
          <View style={styles.headerText}>
            <Text style={styles.cardTitle}>Host Signaling Server</Text>
            <Text style={styles.cardSubtitle}>
              Runs locally on this device over Wi-Fi or Hotspot
            </Text>
          </View>
          <StatusPill
            label={isRunning ? connection.state.toUpperCase() : 'STOPPED'}
            tone={statusTone}
          />
        </View>

        <Pressable
          style={({ pressed }) => [
            styles.primaryBtn,
            isRunning && styles.stopBtn,
            pressed && styles.pressed,
          ]}
          onPress={isRunning ? onStopServer : onStartServer}>
          <Text style={styles.primaryBtnText}>
            {isRunning ? 'Stop Local Server' : 'Start Local Server'}
          </Text>
        </Pressable>

        {isRunning && serverInfo && (
          <View style={styles.detailsBox}>
            <View style={styles.roomRow}>
              <View>
                <Text style={styles.detailLabel}>Room ID</Text>
                <Text style={styles.roomCode}>{serverInfo.roomId}</Text>
              </View>
              <Pressable
                style={({ pressed }) => [
                  styles.newRoomBtn,
                  pressed && styles.pressed,
                ]}
                onPress={onRegenerateRoomId}>
                <Text style={styles.newRoomText}>New Room</Text>
              </Pressable>
            </View>

            <View style={styles.divider} />

            <View style={styles.detailRow}>
              <Text style={styles.detailLabel}>Primary IP</Text>
              <Text style={styles.detailValue}>{serverInfo.primaryIp}</Text>
            </View>

            <View style={styles.detailRow}>
              <Text style={styles.detailLabel}>Port</Text>
              <Text style={styles.detailValue}>{serverInfo.port}</Text>
            </View>

            <View style={styles.detailRow}>
              <Text style={styles.detailLabel}>NSD Service</Text>
              <Text style={styles.detailValue}>{serverInfo.serviceName}</Text>
            </View>

            {serverInfo.ipAddresses.length > 1 && (
              <View style={styles.detailRow}>
                <Text style={styles.detailLabel}>All Local IPs</Text>
                <Text style={styles.detailValue}>
                  {serverInfo.ipAddresses.join(', ')}
                </Text>
              </View>
            )}
          </View>
        )}

        <View style={styles.statusBanner}>
          <Text style={styles.statusLabel}>Status:</Text>
          <Text style={styles.statusValue}>{connection.detail}</Text>
        </View>

        {connection.state === 'connected' && (
          <View style={styles.peerBox}>
            <Text style={styles.peerTitle}>Client Connected</Text>
            <Text style={styles.peerDetail}>
              {connection.peerName || 'Android Client'} is in Room{' '}
              {connection.roomId}. Waiting for client to initiate a video call.
            </Text>
          </View>
        )}
      </View>

      <ActivityLogCard logs={logs} />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  scroll: {
    flex: 1,
  },
  content: {
    padding: 16,
    gap: 14,
    paddingBottom: 32,
  },
  card: {
    backgroundColor: '#0F172A',
    borderRadius: 20,
    borderWidth: 1,
    borderColor: '#1E293B',
    padding: 18,
    gap: 14,
  },
  headerRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    gap: 12,
  },
  headerText: {
    flex: 1,
  },
  cardTitle: {
    color: '#F8FAFC',
    fontSize: 18,
    fontWeight: '700',
  },
  cardSubtitle: {
    color: '#94A3B8',
    fontSize: 13,
    marginTop: 2,
  },
  primaryBtn: {
    backgroundColor: '#2563EB',
    borderRadius: 14,
    paddingVertical: 14,
    alignItems: 'center',
  },
  stopBtn: {
    backgroundColor: '#DC2626',
  },
  primaryBtnText: {
    color: '#FFFFFF',
    fontSize: 15,
    fontWeight: '700',
  },
  detailsBox: {
    backgroundColor: '#020617',
    borderRadius: 14,
    borderWidth: 1,
    borderColor: '#1E293B',
    padding: 14,
    gap: 10,
  },
  roomRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  roomCode: {
    color: '#38BDF8',
    fontSize: 22,
    fontWeight: '800',
    letterSpacing: 3,
    fontFamily: 'monospace',
  },
  newRoomBtn: {
    backgroundColor: '#1E293B',
    borderWidth: 1,
    borderColor: '#334155',
    paddingHorizontal: 12,
    paddingVertical: 7,
    borderRadius: 10,
  },
  newRoomText: {
    color: '#E2E8F0',
    fontSize: 12,
    fontWeight: '700',
  },
  divider: {
    height: 1,
    backgroundColor: '#1E293B',
  },
  detailRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 12,
  },
  detailLabel: {
    color: '#94A3B8',
    fontSize: 13,
    fontWeight: '600',
  },
  detailValue: {
    color: '#F8FAFC',
    fontSize: 13,
    fontWeight: '600',
    fontFamily: 'monospace',
    flexShrink: 1,
    textAlign: 'right',
  },
  statusBanner: {
    flexDirection: 'row',
    gap: 6,
    alignItems: 'center',
    backgroundColor: '#1E293B',
    paddingHorizontal: 12,
    paddingVertical: 10,
    borderRadius: 10,
  },
  statusLabel: {
    color: '#94A3B8',
    fontSize: 12,
    fontWeight: '700',
  },
  statusValue: {
    color: '#E2E8F0',
    fontSize: 12,
    flex: 1,
  },
  peerBox: {
    backgroundColor: '#052E16',
    borderRadius: 12,
    borderWidth: 1,
    borderColor: '#166534',
    padding: 12,
    gap: 4,
  },
  peerTitle: {
    color: '#86EFAC',
    fontSize: 14,
    fontWeight: '700',
  },
  peerDetail: {
    color: '#BBF7D0',
    fontSize: 12,
    lineHeight: 18,
  },
  pressed: {
    opacity: 0.85,
  },
});
