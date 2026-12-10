import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { test } from 'node:test';

import type { ExpoConfig } from 'expo/config';

import { readIosMinimumVersion, readPermissions, readUseMavenLocal } from '../build/options';
import { type LokalSdk, mavenRepositories, propertyValue, readSdks, sdkPackageDir, withLokalSdk } from '../build/sdks';

const calling: LokalSdk = {
  name: '@lokal/calling',
  gradlePlugin: { id: 'com.lokalapps.callingsdk.lokal-calling', version: '0.0.1' },
  properties: { lokalCallingProviders: 'acme' },
};

/** An app config after Core's plugin ran. */
const withCore = (): ExpoConfig => ({
  name: 'Demo',
  slug: 'demo',
  _internal: { pluginHistory: { '@lokal-dev/react-native-core': { name: '@lokal-dev/react-native-core', version: '0.0.1' } } },
});

test('SDKs are kept in the order their plugins ran', () => {
  const payment: LokalSdk = { name: '@lokal/payment', gradlePlugin: { id: 'com.lokalapps.paymentsdk.lokal-payment', version: '1.0.0' } };
  const config = withLokalSdk(withLokalSdk(withCore(), calling), payment);
  assert.deepEqual(readSdks(config), [calling, payment]);
});

test('Core must come first in the plugins', () => {
  assert.throws(() => withLokalSdk({ name: 'Demo', slug: 'demo' }, calling), /add "@lokal-dev\/react-native-core" before "@lokal\/calling"/);
});

test('bad SDK entries fail with the reason', () => {
  const fails = (sdk: LokalSdk, why: RegExp) => assert.throws(() => withLokalSdk(withCore(), sdk), why);
  fails({ ...calling, gradlePlugin: { id: 'not a plugin', version: '1' } }, /is not a Gradle plugin ID/);
  fails({ ...calling, gradlePlugin: { id: calling.gradlePlugin.id, version: '1 0' } }, /is not a version/);
  fails({ ...calling, properties: { 'bad key': 'x' } }, /"bad key" is not a Gradle property name/);
  fails({ ...calling, properties: { lokalCoreVersion: '1' } }, /"lokalCoreVersion" belongs to @lokal-dev\/react-native-core/);
  fails({ ...calling, properties: { lokalCallingProviders: 'acme\nlokalCoreVersion=1' } }, /must be one line of text/);
  fails({ ...calling, properties: { lokalCallingProviders: ['acme'] as unknown as string } }, /must be one line of text/);
});

/** An app folder with these packages in node_modules, each with a maven/ folder if asked. Real path: require.resolve gives one. */
function appWith(packages: Record<string, { maven: boolean }>, prefix = 'lokal-app-'): string {
  const appRoot = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), prefix)));
  for (const [name, { maven }] of Object.entries(packages)) {
    const dir = path.join(appRoot, 'node_modules', name);
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, 'package.json'), JSON.stringify({ name }));
    if (maven) fs.mkdirSync(path.join(dir, 'maven'));
  }
  return appRoot;
}

test("an SDK's package is found from the app by its name", () => {
  const appRoot = appWith({ '@lokal/calling': { maven: false } });
  assert.equal(sdkPackageDir(appRoot, calling), path.join(appRoot, 'node_modules', '@lokal', 'calling'));
  assert.throws(() => sdkPackageDir(appRoot, { ...calling, name: '@lokal/missing' }), /can't find the package @lokal\/missing/);
});

test("each SDK package's maven\/ is listed, where it ships one, in plugin order, and Core ships none", () => {
  const payment: LokalSdk = { name: '@lokal/payment', gradlePlugin: { id: 'com.lokalapps.paymentsdk.lokal-payment', version: '1.0.0' } };
  const appRoot = appWith({ '@lokal/calling': { maven: true }, '@lokal/payment': { maven: true } });
  assert.deepEqual(mavenRepositories(appRoot, [calling, payment]), [
    path.join(appRoot, 'node_modules', '@lokal', 'calling', 'maven'),
    path.join(appRoot, 'node_modules', '@lokal', 'payment', 'maven'),
  ]);
  // A package without a folder of its own adds nothing.
  assert.deepEqual(mavenRepositories(appWith({ '@lokal/calling': { maven: false } }), [calling]), []);
  // The folders travel as one comma-separated property.
  const commaRoot = appWith({ '@lokal/calling': { maven: true } }, 'lokal,app-');
  assert.throws(() => mavenRepositories(commaRoot, [calling]), /must not hold a comma or a line break/);
});

test('two SDKs setting one property fail', () => {
  const payment: LokalSdk = {
    name: '@lokal/payment',
    gradlePlugin: { id: 'com.lokalapps.paymentsdk.lokal-payment', version: '1.0.0' },
    properties: { lokalCallingProviders: 'x' },
  };
  assert.throws(() => withLokalSdk(withLokalSdk(withCore(), calling), payment), /another SDK already sets "lokalCallingProviders"/);
});

test('an SDK added twice, or two SDKs sharing a plugin, fail', () => {
  const once = withLokalSdk(withCore(), calling);
  assert.throws(() => withLokalSdk(once, calling), /added twice/);
  assert.throws(() => withLokalSdk(once, { ...calling, name: 'other' }), /already adds the Gradle plugin/);
});

test('useMavenLocal must be true or false', () => {
  assert.equal(readUseMavenLocal(undefined), false);
  assert.equal(readUseMavenLocal(true), true);
  assert.throws(() => readUseMavenLocal('yes'), /true or false/);
});

test('property values are escaped so Gradle reads them back as written', () => {
  assert.equal(propertyValue('acme'), 'acme');
  assert.equal(propertyValue('/Users/me/My App'), '/Users/me/My App');
  assert.equal(propertyValue('C:\\apps\\demo'), 'C:\\\\apps\\\\demo');
  assert.equal(propertyValue(' leading'), '\\ leading');
  assert.equal(propertyValue('/Users/José'), '/Users/Jos\\u00e9');
});

test("app.json's permissions are names in capitals, once each", () => {
  assert.deepEqual(readPermissions(undefined), []);
  assert.deepEqual(readPermissions(['microphone', 'MICROPHONE']), ['MICROPHONE']);
  assert.throws(() => readPermissions('microphone'), /permissions must be a list of names/);
  assert.throws(() => readPermissions(['micro,phone']), /permissions must be a list of names/);
});

test("ios.minimumVersion is the app's deployment target when given, checked as a version Core runs on", () => {
  assert.equal(readIosMinimumVersion(undefined, '15.1'), undefined);
  // An empty block is the same as none: every setting in it is optional.
  assert.equal(readIosMinimumVersion({}, '15.1'), undefined);
  assert.equal(readIosMinimumVersion({ minimumVersion: '16.0' }, '15.1'), '16.0');
  assert.equal(readIosMinimumVersion({ minimumVersion: '15.1' }, '15.1'), '15.1');
  // Compared as numbers: 15.10 is later than 15.2.
  assert.equal(readIosMinimumVersion({ minimumVersion: '15.10' }, '15.2'), '15.10');
  for (const notAnObject of ['16.0', 16, null, ['16.0']]) {
    assert.throws(() => readIosMinimumVersion(notAnObject, '15.1'), /ios must be an object, such as \{ "minimumVersion": "16\.0" \}\.$/);
  }
  // A setting it doesn't have is named, not passed over: a guessed name would look like the target was given.
  assert.throws(
    () => readIosMinimumVersion({ minimumVersion: '16.0', deploymentTarget: '16.0' }, '15.1'),
    /it has "deploymentTarget", and the only setting it takes is "minimumVersion"/,
  );
  for (const notAVersion of [16, '16.x', '16,4', '$(MIN_IOS)', '', 'v16', '1.2.3.4']) {
    assert.throws(() => readIosMinimumVersion({ minimumVersion: notAVersion }, '15.1'), /must be a version in quotes/);
  }
  assert.throws(() => readIosMinimumVersion({ minimumVersion: '15.0' }, '15.1'), /is 15\.0, and Lokal Core needs iOS 15\.1 or later/);
  // With the package's own minimum.
  assert.equal(readIosMinimumVersion({ minimumVersion: '99.0' }), '99.0');
});
