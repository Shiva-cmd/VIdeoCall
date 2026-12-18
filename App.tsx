import React from 'react';
import {
  Pressable,
  StatusBar,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import {
  SafeAreaProvider,
  SafeAreaView,
} from 'react-native-safe-area-context';
import { CallScreen } from './src/components/CallScreen';
import { ClientLobbyScreen } from './src/components/ClientLobbyScreen';
import { HostLobbyScreen } from './src/components/HostLobbyScreen';
import { IncomingCallModal } from './src/components/IncomingCallModal';
import { StatusPill } from './src/components/StatusPill';
import { useVideoCall } from './src/hooks/useVideoCall';

function AppContent() {
  const {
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
  } = useVideoCall();

  const inCallView =
    call.state === 'outgoing' ||
    call.state === 'connecting' ||
    call.state === 'connected' ||
    call.state === 'reconnecting';

  if (inCallView) {
    return (
      <SafeAreaView style={styles.root} edges={['top', 'bottom']}>
        <CallScreen
          call={call}
          media={media}
          durationSec={callDurationSec}
          network={network}
          audioInterruption={audioInterruption}
          errorMessage={errorMessage}
          onClearError={clearError}
          onToggleMic={toggleMicrophone}
          onToggleCamera={toggleCamera}
          onSwitchCamera={switchCamera}
          onToggleSpeaker={toggleSpeakerphone}
          onEndCall={endCall}
        />
      </SafeAreaView>
    );
  }

  return (
    <SafeAreaView style={styles.root} edges={['top', 'bottom']}>
      {/* Top App Bar */}
      <View style={styles.topBar}>
        <View>
          <Text style={styles.appTitle}>Local P2P VideoCall</Text>
          <Text style={styles.appSubtitle}>Zero-Cloud WebRTC + Kotlin</Text>
        </View>
        <StatusPill
          label={
            network.connected
              ? `LAN: ${network.transport.toUpperCase()}`
              : 'NO NETWORK'
          }
          tone={network.connected ? 'success' : 'danger'}
        />
      </View>

      {/* Mode Switcher */}
      <View style={styles.modeTabs}>
        <Pressable
          style={[
            styles.modeTab,
            selectedMode === 'host' && styles.modeTabActive,
          ]}
          onPress={() => switchMode('host')}>
          <Text
            style={[
              styles.modeTabText,
              selectedMode === 'host' && styles.modeTabTextActive,
            ]}>
            Host (Server)
          </Text>
        </Pressable>
        <Pressable
          style={[
            styles.modeTab,
            selectedMode === 'client' && styles.modeTabActive,
          ]}
          onPress={() => switchMode('client')}>
          <Text
            style={[
              styles.modeTabText,
              selectedMode === 'client' && styles.modeTabTextActive,
            ]}>
            Client (User)
          </Text>
        </Pressable>
      </View>

      {/* Permission Guard Banner */}
      {!permissions.allGranted && (
        <View style={styles.permissionBanner}>
          <View style={styles.bannerBody}>
            <Text style={styles.bannerTitle}>Permissions Required</Text>
            <Text style={styles.bannerText}>
              Grant camera, microphone, and local network access for P2P calls.
            </Text>
          </View>
          <Pressable
            style={styles.bannerBtn}
            onPress={
              permissions.neverAskAgain ? openAppSettings : ensurePermissions
            }>
            <Text style={styles.bannerBtnText}>
              {permissions.neverAskAgain ? 'Settings' : 'Grant'}
            </Text>
          </Pressable>
        </View>
      )}

      {/* Call End / Rejected Feedback */}
      {(call.state === 'ended' || call.state === 'rejected') && (
        <View style={styles.infoBanner}>
          <Text style={styles.infoBannerText}>
            {call.state === 'rejected'
              ? `Call Rejected: ${call.reason || 'Declined by host'}`
              : `Call Ended: ${call.reason || 'Session closed'}`}
          </Text>
          <Pressable onPress={dismissCallStatus}>
            <Text style={styles.dismissText}>Dismiss</Text>
          </Pressable>
        </View>
      )}

      {/* Error Banner */}
      {errorMessage && (
        <View style={styles.errorBanner}>
          <Text style={styles.errorText}>{errorMessage}</Text>
          <Pressable onPress={clearError}>
            <Text style={styles.dismissText}>Dismiss</Text>
          </Pressable>
        </View>
      )}

      {/* Lobby View */}
      {selectedMode === 'host' ? (
        <HostLobbyScreen
          serverInfo={serverInfo}
          connection={connection}
          logs={logs}
          onStartServer={startHostServer}
          onStopServer={stopHostServer}
          onRegenerateRoomId={regenerateRoomId}
        />
      ) : (
        <ClientLobbyScreen
          connection={connection}
          discoveredHosts={discoveredHosts}
          isDiscovering={isDiscovering}
          logs={logs}
          onStartDiscovery={startNsdDiscovery}
          onStopDiscovery={stopNsdDiscovery}
          onConnectToHost={connectToHost}
          onDisconnect={disconnectFromHost}
          onReconnect={reconnectToHost}
          onStartVideoCall={startVideoCall}
        />
      )}

      {/* Host Incoming Call Modal */}
      <IncomingCallModal
        visible={call.state === 'incoming'}
        callerName={call.peerName}
        roomId={connection.roomId}
        onAccept={acceptCall}
        onReject={rejectCall}
      />
    </SafeAreaView>
  );
}

export default function App() {
  return (
    <SafeAreaProvider>
      <StatusBar barStyle="light-content" />
      <AppContent />
    </SafeAreaProvider>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
    backgroundColor: '#020617',
  },
  topBar: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    paddingHorizontal: 16,
    paddingTop: 12,
    paddingBottom: 10,
  },
  appTitle: {
    color: '#F8FAFC',
    fontSize: 20,
    fontWeight: '800',
  },
  appSubtitle: {
    color: '#64748B',
    fontSize: 12,
    marginTop: 1,
  },
  modeTabs: {
    flexDirection: 'row',
    marginHorizontal: 16,
    marginBottom: 8,
    backgroundColor: '#0F172A',
    borderRadius: 14,
    padding: 4,
    borderWidth: 1,
    borderColor: '#1E293B',
  },
  modeTab: {
    flex: 1,
    paddingVertical: 10,
    borderRadius: 10,
    alignItems: 'center',
  },
  modeTabActive: {
    backgroundColor: '#2563EB',
  },
  modeTabText: {
    color: '#94A3B8',
    fontSize: 14,
    fontWeight: '700',
  },
  modeTabTextActive: {
    color: '#FFFFFF',
  },
  permissionBanner: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    backgroundColor: '#422006',
    borderWidth: 1,
    borderColor: '#A16207',
    marginHorizontal: 16,
    marginTop: 6,
    padding: 12,
    borderRadius: 14,
    gap: 10,
  },
  bannerBody: {
    flex: 1,
  },
  bannerTitle: {
    color: '#FEF08A',
    fontSize: 13,
    fontWeight: '700',
  },
  bannerText: {
    color: '#FDE68A',
    fontSize: 11,
    marginTop: 2,
  },
  bannerBtn: {
    backgroundColor: '#EAB308',
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 8,
  },
  bannerBtnText: {
    color: '#0F172A',
    fontSize: 12,
    fontWeight: '800',
  },
  infoBanner: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    backgroundColor: '#0C4A6E',
    marginHorizontal: 16,
    marginTop: 6,
    paddingHorizontal: 12,
    paddingVertical: 10,
    borderRadius: 12,
    gap: 10,
  },
  infoBannerText: {
    color: '#BAE6FD',
    fontSize: 12,
    fontWeight: '600',
    flex: 1,
  },
  errorBanner: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    backgroundColor: '#450A0A',
    borderWidth: 1,
    borderColor: '#991B1B',
    marginHorizontal: 16,
    marginTop: 6,
    paddingHorizontal: 12,
    paddingVertical: 10,
    borderRadius: 12,
    gap: 10,
  },
  errorText: {
    color: '#FECACA',
    fontSize: 12,
    fontWeight: '600',
    flex: 1,
  },
  dismissText: {
    color: '#F8FAFC',
    fontSize: 12,
    fontWeight: '700',
    textDecorationLine: 'underline',
  },
});
