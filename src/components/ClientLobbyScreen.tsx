import React, { useState } from 'react';
import {
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import type {
  CallLogEntry,
  ConnectionStatusEvent,
  DiscoveredHost,
} from '../types/videoCall';
import { validateHostInput } from '../utils/permissions';
import { ActivityLogCard } from './ActivityLogCard';
import { StatusPill } from './StatusPill';

interface ClientLobbyScreenProps {
  connection: ConnectionStatusEvent;
  discoveredHosts: DiscoveredHost[];
  isDiscovering: boolean;
  logs: CallLogEntry[];
  onStartDiscovery: () => void;
  onStopDiscovery: () => void;
  onConnectToHost: (ip: string, port: number, roomId?: string) => Promise<void>;
  onDisconnect: () => void;
  onReconnect: () => void;
  onStartVideoCall: () => void;
}

export function ClientLobbyScreen({
  connection,
  discoveredHosts,
  isDiscovering,
  logs,
  onStartDiscovery,
  onStopDiscovery,
  onConnectToHost,
  onDisconnect,
  onReconnect,
  onStartVideoCall,
}: ClientLobbyScreenProps) {
  const [ipInput, setIpInput] = useState('');
  const [portInput, setPortInput] = useState('8888');
  const [roomInput, setRoomInput] = useState('');
  const [formError, setFormError] = useState<string | null>(null);

  const isClientActive =
    connection.mode === 'client' && connection.state !== 'idle';
  const isConnected =
    connection.mode === 'client' && connection.state === 'connected';
  const isReconnecting =
    connection.mode === 'client' && connection.state === 'reconnecting';
  const isConnecting =
    connection.mode === 'client' && connection.state === 'connecting';

  const statusTone = isConnected
    ? 'success'
    : isReconnecting
      ? 'warning'
      : connection.state === 'error'
        ? 'danger'
        : isConnecting
          ? 'info'
          : 'neutral';

  const handleManualConnect = async () => {
    const check = validateHostInput(ipInput, portInput);
    if (!check.valid || !check.ip || !check.port) {
      setFormError(check.error || 'Invalid host address');
      return;
    }
    setFormError(null);
    try {
      await onConnectToHost(check.ip, check.port, roomInput.trim().toUpperCase());
    } catch {
      // Error surfaced via hook banner
    }
  };

  const handleConnectDiscovered = async (host: DiscoveredHost) => {
    setFormError(null);
    setIpInput(host.hostIp);
    setPortInput(String(host.port));
    setRoomInput(host.roomId);
    try {
      await onConnectToHost(host.hostIp, host.port, host.roomId);
    } catch {
      // Error surfaced via hook banner
    }
  };

  return (
    <ScrollView
      style={styles.scroll}
      contentContainerStyle={styles.content}
      keyboardShouldPersistTaps="handled"
      showsVerticalScrollIndicator={false}>
      {/* Active connection / call launch card */}
      {isClientActive && (
        <View style={styles.card}>
          <View style={styles.headerRow}>
            <View style={styles.headerText}>
              <Text style={styles.cardTitle}>
                {isConnected
                  ? `Connected to ${connection.peerName || 'Host'}`
                  : isReconnecting
                    ? 'Reconnecting to Host...'
                    : 'Connecting to Host...'}
              </Text>
              <Text style={styles.cardSubtitle}>
                {connection.hostIp}:{connection.port}
                {connection.roomId ? ` • Room ${connection.roomId}` : ''}
              </Text>
            </View>
            <StatusPill
              label={connection.state.toUpperCase()}
              tone={statusTone}
            />
          </View>

          <Text style={styles.detailText}>{connection.detail}</Text>

          <View style={styles.rowActions}>
            {isConnected && (
              <Pressable
                style={({ pressed }) => [
                  styles.callBtn,
                  pressed && styles.pressed,
                ]}
                onPress={onStartVideoCall}>
                <Text style={styles.btnText}>Start Video Call</Text>
              </Pressable>
            )}

            {(connection.state === 'disconnected' ||
              connection.state === 'error' ||
              isReconnecting) && (
              <Pressable
                style={({ pressed }) => [
                  styles.reconnectBtn,
                  pressed && styles.pressed,
                ]}
                onPress={onReconnect}>
                <Text style={styles.btnText}>Reconnect</Text>
              </Pressable>
            )}

            <Pressable
              style={({ pressed }) => [
                styles.disconnectBtn,
                pressed && styles.pressed,
              ]}
              onPress={onDisconnect}>
              <Text style={styles.btnText}>Disconnect</Text>
            </Pressable>
          </View>
        </View>
      )}

      {/* NSD Local Host Discovery */}
      {!isConnected && (
        <View style={styles.card}>
          <View style={styles.headerRow}>
            <View style={styles.headerText}>
              <Text style={styles.cardTitle}>Nearby Hosts (Android NSD)</Text>
              <Text style={styles.cardSubtitle}>
                Auto-discovers hosts on the same Wi-Fi or Hotspot
              </Text>
            </View>
            <Pressable
              style={({ pressed }) => [
                styles.scanBtn,
                isDiscovering && styles.scanBtnActive,
                pressed && styles.pressed,
              ]}
              onPress={isDiscovering ? onStopDiscovery : onStartDiscovery}>
              <Text style={styles.scanBtnText}>
                {isDiscovering ? 'Stop Scan' : 'Scan'}
              </Text>
            </Pressable>
          </View>

          {discoveredHosts.length === 0 ? (
            <Text style={styles.emptyText}>
              {isDiscovering
                ? 'Searching local network for _videocall._tcp services...'
                : 'Tap Scan to discover nearby hosts automatically, or enter IP below.'}
            </Text>
          ) : (
            discoveredHosts.map(host => (
              <View key={host.serviceName} style={styles.hostItem}>
                <View style={styles.hostMeta}>
                  <Text style={styles.hostName}>{host.deviceName}</Text>
                  <Text style={styles.hostAddress}>
                    {host.hostIp}:{host.port} • Room {host.roomId}
                  </Text>
                </View>
                <Pressable
                  style={({ pressed }) => [
                    styles.connectMiniBtn,
                    pressed && styles.pressed,
                  ]}
                  onPress={() => handleConnectDiscovered(host)}>
                  <Text style={styles.connectMiniText}>Connect</Text>
                </Pressable>
              </View>
            ))
          )}
        </View>
      )}

      {/* Manual IP Connection */}
      {!isConnected && (
        <View style={styles.card}>
          <Text style={styles.cardTitle}>Manual IP Connection</Text>
          <Text style={styles.cardSubtitle}>
            Use the IP & Room ID shown on the Host device
          </Text>

          <View style={styles.inputRow}>
            <View style={styles.ipField}>
              <Text style={styles.inputLabel}>Host IP Address</Text>
              <TextInput
                style={styles.input}
                value={ipInput}
                onChangeText={setIpInput}
                placeholder="192.168.1.25"
                placeholderTextColor="#475569"
                keyboardType="numeric"
                autoCapitalize="none"
                autoCorrect={false}
              />
            </View>
            <View style={styles.portField}>
              <Text style={styles.inputLabel}>Port</Text>
              <TextInput
                style={styles.input}
                value={portInput}
                onChangeText={setPortInput}
                placeholder="8888"
                placeholderTextColor="#475569"
                keyboardType="number-pad"
              />
            </View>
          </View>

          <View>
            <Text style={styles.inputLabel}>Room ID (Optional)</Text>
            <TextInput
              style={styles.input}
              value={roomInput}
              onChangeText={text => setRoomInput(text.toUpperCase())}
              placeholder="e.g. A7K9M2"
              placeholderTextColor="#475569"
              autoCapitalize="characters"
              autoCorrect={false}
              maxLength={8}
            />
          </View>

          {formError && <Text style={styles.formError}>{formError}</Text>}

          <Pressable
            disabled={isConnecting}
            style={({ pressed }) => [
              styles.connectBtn,
              isConnecting && styles.disabledBtn,
              pressed && styles.pressed,
            ]}
            onPress={handleManualConnect}>
            <Text style={styles.btnText}>
              {isConnecting ? 'Connecting...' : 'Connect to Host'}
            </Text>
          </Pressable>
        </View>
      )}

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
    gap: 12,
  },
  headerRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    gap: 10,
  },
  headerText: {
    flex: 1,
  },
  cardTitle: {
    color: '#F8FAFC',
    fontSize: 17,
    fontWeight: '700',
  },
  cardSubtitle: {
    color: '#94A3B8',
    fontSize: 12,
    marginTop: 2,
  },
  detailText: {
    color: '#CBD5E1',
    fontSize: 13,
  },
  rowActions: {
    flexDirection: 'row',
    gap: 10,
    marginTop: 4,
  },
  callBtn: {
    flex: 2,
    backgroundColor: '#16A34A',
    borderRadius: 12,
    paddingVertical: 13,
    alignItems: 'center',
  },
  reconnectBtn: {
    flex: 1,
    backgroundColor: '#D97706',
    borderRadius: 12,
    paddingVertical: 13,
    alignItems: 'center',
  },
  disconnectBtn: {
    flex: 1,
    backgroundColor: '#334155',
    borderRadius: 12,
    paddingVertical: 13,
    alignItems: 'center',
  },
  scanBtn: {
    backgroundColor: '#1E293B',
    borderWidth: 1,
    borderColor: '#334155',
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 10,
  },
  scanBtnActive: {
    backgroundColor: '#0C4A6E',
    borderColor: '#0284C7',
  },
  scanBtnText: {
    color: '#E2E8F0',
    fontSize: 13,
    fontWeight: '700',
  },
  emptyText: {
    color: '#64748B',
    fontSize: 13,
    lineHeight: 19,
  },
  hostItem: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    backgroundColor: '#020617',
    borderRadius: 12,
    borderWidth: 1,
    borderColor: '#1E293B',
    padding: 12,
    gap: 10,
  },
  hostMeta: {
    flex: 1,
    gap: 2,
  },
  hostName: {
    color: '#F8FAFC',
    fontSize: 14,
    fontWeight: '700',
  },
  hostAddress: {
    color: '#94A3B8',
    fontSize: 12,
    fontFamily: 'monospace',
  },
  connectMiniBtn: {
    backgroundColor: '#2563EB',
    paddingHorizontal: 14,
    paddingVertical: 8,
    borderRadius: 10,
  },
  connectMiniText: {
    color: '#FFFFFF',
    fontSize: 13,
    fontWeight: '700',
  },
  inputRow: {
    flexDirection: 'row',
    gap: 10,
  },
  ipField: {
    flex: 2,
  },
  portField: {
    flex: 1,
  },
  inputLabel: {
    color: '#94A3B8',
    fontSize: 12,
    fontWeight: '600',
    marginBottom: 6,
  },
  input: {
    backgroundColor: '#020617',
    borderWidth: 1,
    borderColor: '#334155',
    borderRadius: 12,
    paddingHorizontal: 12,
    paddingVertical: 10,
    color: '#F8FAFC',
    fontSize: 14,
    fontFamily: 'monospace',
  },
  formError: {
    color: '#FCA5A5',
    fontSize: 12,
    fontWeight: '600',
  },
  connectBtn: {
    backgroundColor: '#2563EB',
    borderRadius: 14,
    paddingVertical: 14,
    alignItems: 'center',
    marginTop: 4,
  },
  disabledBtn: {
    opacity: 0.6,
  },
  btnText: {
    color: '#FFFFFF',
    fontSize: 14,
    fontWeight: '700',
  },
  pressed: {
    opacity: 0.85,
  },
});
