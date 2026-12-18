import React from 'react';
import { StyleSheet, Text, View } from 'react-native';

interface StatusPillProps {
  label: string;
  tone?: 'neutral' | 'success' | 'warning' | 'danger' | 'info';
}

const TONE_MAP = {
  neutral: { bg: '#1E293B', border: '#334155', text: '#CBD5E1', dot: '#94A3B8' },
  success: { bg: '#052E16', border: '#166534', text: '#86EFAC', dot: '#22C55E' },
  warning: { bg: '#422006', border: '#A16207', text: '#FDE047', dot: '#EAB308' },
  danger: { bg: '#450A0A', border: '#991B1B', text: '#FCA5A5', dot: '#EF4444' },
  info: { bg: '#0C4A6E', border: '#0369A1', text: '#7DD3FC', dot: '#38BDF8' },
};

export function StatusPill({ label, tone = 'neutral' }: StatusPillProps) {
  const palette = TONE_MAP[tone];
  return (
    <View
      style={[
        styles.pill,
        { backgroundColor: palette.bg, borderColor: palette.border },
      ]}>
      <View style={[styles.dot, { backgroundColor: palette.dot }]} />
      <Text style={[styles.text, { color: palette.text }]} numberOfLines={1}>
        {label}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    alignSelf: 'flex-start',
    paddingHorizontal: 10,
    paddingVertical: 5,
    borderRadius: 999,
    borderWidth: 1,
    gap: 6,
  },
  dot: {
    width: 8,
    height: 8,
    borderRadius: 4,
  },
  text: {
    fontSize: 12,
    fontWeight: '600',
  },
});
