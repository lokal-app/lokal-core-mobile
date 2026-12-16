import { LokalCore } from '@lokal-dev/react-native-core';
import { useState } from 'react';
import { Platform, Pressable, StyleSheet, Text, View } from 'react-native';

import CoreLogProbe from '../modules/core-log-probe';

/**
 * Checks Core's device lock: whether the phone is locked, and the system's unlock screen. On Android 8.1 and newer the
 * first button shows this app over the lock screen, so the other two can be pressed while the phone is locked.
 * [onResult] gets every answer, for the log below.
 */
export default function LockPanel({ onResult }: { onResult: (text: string) => void }) {
  const [overLockScreen, setOverLockScreen] = useState(false);

  const report = (text: string) => {
    // Echoed to the console too, so a run can be read from the device's log without the screen.
    console.log(`[lokal-lock] ${text}`);
    onResult(text);
  };

  const toggleOverLockScreen = () => {
    CoreLogProbe.setShownOverLockScreen(!overLockScreen);
    setOverLockScreen(!overLockScreen);
    report(`shown over lock screen → ${!overLockScreen}`);
  };

  const unlock = async () => {
    try {
      report(`requestUnlock → ${await LokalCore.requestUnlock()} · locked after: ${LokalCore.isDeviceLocked()}`);
    } catch (e) {
      report(`requestUnlock failed: ${String(e)}`);
    }
  };

  return (
    <View style={styles.panel}>
      <Text style={styles.title}>Device lock</Text>
      <View style={styles.buttons}>
        {Platform.OS === 'android' && Platform.Version >= 27 && (
          <Button label={overLockScreen ? 'Hide when locked' : 'Show when locked'} onPress={toggleOverLockScreen} />
        )}
        <Button label="Locked?" onPress={() => report(`isDeviceLocked → ${LokalCore.isDeviceLocked()}`)} />
        <Button label="Unlock" onPress={unlock} />
      </View>
    </View>
  );
}

function Button({ label, onPress }: { label: string; onPress: () => void }) {
  return (
    <Pressable style={styles.button} onPress={onPress}>
      <Text style={styles.buttonText}>{label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  panel: { marginBottom: 16 },
  title: { fontSize: 22, fontWeight: '600', marginBottom: 8 },
  buttons: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  button: { backgroundColor: '#1f3a5f', paddingVertical: 8, paddingHorizontal: 12, borderRadius: 6 },
  buttonText: { color: '#fff' },
});
