import React from 'react';
import { StyleSheet, Text, View } from 'react-native';
import type { CallLogEntry } from '../types/videoCall';

interface ActivityLogCardProps {
  logs: CallLogEntry[];
}

export function ActivityLogCard({ logs }: ActivityLogCardProps) {
  return (
    <View style={styles.card}>
      <Text style={styles.title}>Session Activity</Text>
      {logs.length === 0 ? (
        <Text style={styles.empty}>No signaling events yet.</Text>
      ) : (
        logs.slice(0, 8).map(entry => (
          <View key={entry.id} style={styles.row}>
            <Text style={styles.time}>{entry.timestamp}</Text>
            <Text
              style={[
                styles.msg,
                entry.level === 'error' && styles.msgError,
                entry.level === 'warn' && styles.msgWarn,
              ]}
              numberOfLines={2}>
              {entry.message}
            </Text>
          </View>
        ))
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: '#0F172A',
    borderRadius: 16,
    borderWidth: 1,
    borderColor: '#1E293B',
    padding: 14,
    gap: 8,
  },
  title: {
    color: '#94A3B8',
    fontSize: 12,
    fontWeight: '700',
    textTransform: 'uppercase',
    letterSpacing: 0.8,
  },
  empty: {
    color: '#64748B',
    fontSize: 13,
  },
  row: {
    flexDirection: 'row',
    gap: 8,
    alignItems: 'flex-start',
  },
  time: {
    color: '#64748B',
    fontSize: 11,
    fontFamily: 'monospace',
    marginTop: 1,
  },
  msg: {
    flex: 1,
    color: '#CBD5E1',
    fontSize: 12,
  },
  msgWarn: {
    color: '#FDE047',
  },
  msgError: {
    color: '#FCA5A5',
  },
});
