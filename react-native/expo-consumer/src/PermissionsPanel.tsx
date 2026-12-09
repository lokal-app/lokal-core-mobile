import { LokalCore, Permission, PermissionState, PermissionStep } from '@lokal-dev/react-native-core';
import { useCallback, useEffect, useState } from 'react';
import { Alert, AppState, Pressable, StyleSheet, Text, View } from 'react-native';

const PERMISSIONS: Permission[] = ['MICROPHONE', 'NOTIFICATIONS', 'FULL_SCREEN'];

type States = Partial<Record<Permission, PermissionState | 'error'>>;

/**
 * Checks Core's permissions: each row shows a permission's state, or asks for it. Asking takes Core's
 * one next step, with an alert as the app's education before it. States are read again whenever the app comes back
 * to the front, so a switch turned on or off in Settings shows here. [onResult] gets every answer, for the log below.
 */
export default function PermissionsPanel({ onResult }: { onResult: (text: string) => void }) {
  const [states, setStates] = useState<States>({});

  const run = useCallback(
    async (permission: Permission, action: 'state' | 'request') => {
      try {
        const state =
          action === 'state'
            ? await LokalCore.permissionState(permission)
            : await LokalCore.requestPermission(permission, (step) => {
                onResult(`${permission} step → ${describe(step)}`);
                return educate(step);
              });
        setStates((all) => ({ ...all, [permission]: state }));
        onResult(`${permission} ${action} → ${state}`);
      } catch (e) {
        setStates((all) => ({ ...all, [permission]: 'error' }));
        onResult(`${permission} ${action} failed: ${String(e)}`);
      }
    },
    [onResult],
  );

  const checkAll = useCallback(() => {
    PERMISSIONS.forEach((permission) => run(permission, 'state'));
  }, [run]);

  useEffect(() => {
    checkAll();
    const subscription = AppState.addEventListener('change', (next) => {
      if (next === 'active') checkAll();
    });
    return () => subscription.remove();
  }, [checkAll]);

  return (
    <View style={styles.panel}>
      <Text style={styles.heading}>Permissions</Text>
      {PERMISSIONS.map((permission) => (
        <View key={permission} style={styles.row}>
          <Text style={styles.name}>{permission}</Text>
          <Text style={[styles.state, stateStyle(states[permission])]}>{states[permission] ?? '…'}</Text>
          <Small label="Check" onPress={() => run(permission, 'state')} />
          <Small label="Ask" onPress={() => run(permission, 'request')} />
        </View>
      ))}
    </View>
  );
}

function describe(step: PermissionStep): string {
  const setting = step.action === 'OPEN_SETTINGS' ? ` ${step.setting}` : '';
  return `${step.action}${setting}`;
}

/** The app's education before a step: an alert the user answers with Continue or Not now. */
function educate(step: PermissionStep): Promise<boolean> {
  const text =
    step.action === 'SHOW_DIALOG'
      ? `The system will ask for ${step.permission}.`
      : `Make sure ${step.setting} is on in the settings page.`;
  return new Promise((resolve) =>
    Alert.alert(step.permission, text, [
      { text: 'Not now', style: 'cancel', onPress: () => resolve(false) },
      { text: 'Continue', onPress: () => resolve(true) },
    ], { cancelable: true, onDismiss: () => resolve(false) }),
  );
}

function stateStyle(state: PermissionState | 'error' | undefined) {
  if (state === 'GRANTED') return styles.granted;
  if (state === 'DENIED' || state === 'UNAVAILABLE' || state === 'error') return styles.blocked;
  return undefined;
}

function Small({ label, onPress }: { label: string; onPress: () => void }) {
  return (
    <Pressable style={styles.small} onPress={onPress}>
      <Text style={styles.smallText}>{label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  panel: { marginBottom: 16, paddingBottom: 12, borderBottomWidth: 1, borderBottomColor: '#ddd' },
  heading: { fontSize: 16, fontWeight: '600', marginBottom: 8 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 6, marginBottom: 6 },
  name: { width: 112, fontFamily: 'monospace', fontSize: 12 },
  state: { width: 64, fontFamily: 'monospace', fontSize: 12 },
  granted: { color: '#1b7f3b' },
  blocked: { color: '#b3261e' },
  small: { backgroundColor: '#1f3a5f', paddingVertical: 6, paddingHorizontal: 8, borderRadius: 6 },
  smallText: { color: '#fff', fontSize: 12 },
});
