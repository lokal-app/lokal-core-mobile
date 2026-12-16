import { LokalCore, LokalLogger } from '@lokal-dev/react-native-core';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import CoreLogProbe from '../modules/core-log-probe';
import LockPanel from './LockPanel';
import PermissionsPanel from './PermissionsPanel';

type Line = { id: number; level: string; text: string };

// Backend-like JSON: whole and fractional numbers, null, a nested object and an array.
const SAMPLE = {
  call_id: 'c-1',
  expires_at: 1800000000000,
  ratio: 0.5,
  wakes: true,
  none: null,
  provider_data: { channel: 'room', uids: [1, 2] },
};

/** JSON with sorted keys, so two objects compare equal whatever order their keys came in. */
function canonical(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(canonical).join(',')}]`;
  if (value !== null && typeof value === 'object') {
    const entries = Object.entries(value as Record<string, unknown>).sort(([a], [b]) => a.localeCompare(b));
    return `{${entries.map(([key, inner]) => `${JSON.stringify(key)}:${canonical(inner)}`).join(',')}}`;
  }
  return JSON.stringify(value);
}

/** Checks the shared logger: each button writes to Core's Log, and every line the JS logger gets is listed. */
export default function App() {
  const [lines, setLines] = useState<Line[]>([]);
  const [installed, setInstalled] = useState(false);
  const [appLinesPrinted, setAppLinesPrinted] = useState(true);
  const logger = useRef<LokalLogger | null>(null);
  const nextId = useRef(0);

  useEffect(() => {
    // Echoed to the console too, so a run can be read from Metro's output or the device's log without the screen.
    const add = (level: string, text: string) => {
      console.log(`[lokal-line] [${level}] ${text}`);
      setLines((all) => [{ id: nextId.current++, level, text }, ...all].slice(0, 50));
    };
    const made = LokalLogger.create();
    const subscriptions = [
      made.onDebug((c) => add('d', `${c.message} · tag=${c.tag} · forceLog=${c.forceLog}`)),
      made.onInfo((c) => add('i', `${c.message} · tag=${c.tag} · forceLog=${c.forceLog}`)),
      made.onWarn((c) => add('w', `${c.message} · tag=${c.tag} · forceLog=${c.forceLog}`)),
      made.onError((c) =>
        add('e', `${c.message} · tag=${c.tag} · forceLog=${c.forceLog} · error=${c.error?.description ?? 'none'}`),
      ),
      made.onNonFatal((c) =>
        add('nonFatal', `${c.message} · extras=${JSON.stringify(c.extras)} · error=${c.error.description}`),
      ),
    ];
    logger.current = made;
    LokalCore.setLogger(made);
    setInstalled(true);
    return () => {
      subscriptions.forEach((s) => s.remove());
      made.destroy();
    };
  }, []);

  const jsonRoundTrip = () => {
    const back = CoreLogProbe.jsonRoundTrip(SAMPLE);
    const same = canonical(back.value) === canonical(SAMPLE);
    setLines((all) => [{ id: nextId.current++, level: 'json', text: `same=${same} · ${back.text}` }, ...all]);
  };

  const toggle = () => {
    LokalCore.setLogger(installed ? null : logger.current);
    setInstalled(!installed);
  };

  // The probe is the app's own native code, so its lines are app lines: unprinted, only its non-fatals get here.
  const toggleAppLines = () => {
    LokalCore.setAppLinesPrinted(!appLinesPrinted);
    setAppLinesPrinted(!appLinesPrinted);
  };

  const permissionResult = useCallback(
    (text: string) => setLines((all) => [{ id: nextId.current++, level: 'perm', text }, ...all].slice(0, 50)),
    [],
  );

  return (
    <View style={styles.screen}>
      <PermissionsPanel onResult={permissionResult} />
      <LockPanel onResult={permissionResult} />
      <Text style={styles.title}>Lokal Core logger</Text>
      <Text style={styles.status}>
        Logger: {installed ? 'set' : 'not set'} · App lines: {appLinesPrinted ? 'printed' : 'not printed'}
      </Text>
      <View style={styles.buttons}>
        <Button label={installed ? 'Unset logger' : 'Set logger'} onPress={toggle} />
        <Button label={appLinesPrinted ? 'Mute app lines' : 'Print app lines'} onPress={toggleAppLines} />
        <Button label="d" onPress={() => CoreLogProbe.d('debug line', false, 'probe-d')} />
        <Button label="i forced" onPress={() => CoreLogProbe.i('info line', true, null)} />
        <Button label="w" onPress={() => CoreLogProbe.w('warning line', false, 'probe-w')} />
        <Button label="e" onPress={() => CoreLogProbe.e('error line', false, 'probe-tag', true)} />
        <Button label="e bare" onPress={() => CoreLogProbe.e('error line without error', false, null, false)} />
        <Button label="nonFatal" onPress={() => CoreLogProbe.nonFatal('non-fatal line', { screen: 'probe' })} />
        <Button label="i background" onPress={() => CoreLogProbe.iFromBackground('background line')} />
        <Button label="JSON" onPress={jsonRoundTrip} />
        <Button label="Clear" onPress={() => setLines([])} />
      </View>
      <ScrollView style={styles.lines}>
        {lines.map((line) => (
          <Text key={line.id} style={styles.line}>
            [{line.level}] {line.text}
          </Text>
        ))}
      </ScrollView>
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
  screen: { flex: 1, paddingTop: 64, paddingHorizontal: 16, backgroundColor: '#fff' },
  title: { fontSize: 22, fontWeight: '600' },
  status: { marginTop: 4, marginBottom: 12 },
  buttons: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  button: { backgroundColor: '#1f3a5f', paddingVertical: 8, paddingHorizontal: 12, borderRadius: 6 },
  buttonText: { color: '#fff' },
  lines: { marginTop: 16 },
  line: { fontFamily: 'monospace', fontSize: 12, marginBottom: 6 },
});
