import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { test } from 'node:test';

import { hostDir, readSdkScript, renderHostBuildScript, renderHostSettings, settingsPluginLines, writeKmpHost } from '../build/host';
import { CORE_SDK_VERSION, KMP_HOST_DIR } from '../build/options';
import type { LokalSdk } from '../build/sdks';

const PROVIDER_IMPORT = 'import com.lokalapps.callingsdk.host.LokalCallingProvider';
const CALLING_SCRIPT = [
  PROVIDER_IMPORT,
  'import com.lokalapps.callingsdk.host.calling',
  'import com.lokalapps.sdk.core.buildtools.LokalSdkHostExtension',
  '',
  'val selected = listOf(LokalCallingProvider.ACME)',
  'the<LokalSdkHostExtension>().calling {',
  '    providers = selected',
  '}',
  '',
].join('\n');

const calling: LokalSdk = { name: '@lokal/calling', gradlePlugin: { id: 'com.lokalapps.callingsdk.lokal-calling', version: '0.0.1' } };
const payment: LokalSdk = { name: '@lokal/payment', gradlePlugin: { id: 'com.lokalapps.paymentsdk.lokal-payment', version: '1.0.0' } };
const CALLING_DIR = '/apps/demo/node_modules/@lokal/calling';
const PAYMENT_DIR = '/apps/demo/node_modules/@lokal/payment';

const template = fs.readFileSync(path.join(KMP_HOST_DIR, 'build.gradle.kts'), 'utf8');
const settingsTemplate = fs.readFileSync(path.join(KMP_HOST_DIR, 'settings.gradle.kts'), 'utf8');

/** An app folder with these packages in node_modules, each with its Kotlin file if given. */
function appWith(packages: Record<string, string | undefined>): string {
  const appRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'lokal-app-'));
  for (const [name, script] of Object.entries(packages)) {
    const dir = path.join(appRoot, 'node_modules', name);
    fs.mkdirSync(path.join(dir, 'kmp'), { recursive: true });
    fs.writeFileSync(path.join(dir, 'package.json'), JSON.stringify({ name }));
    if (script !== undefined) fs.writeFileSync(path.join(dir, 'kmp', 'lokal-sdk.gradle.kts'), script);
  }
  return appRoot;
}

test("the build script has each SDK's imports and Kotlin file, and applies no SDK plugin", () => {
  const script = renderHostBuildScript(template, [{ sdk: calling, packageDir: CALLING_DIR, script: CALLING_SCRIPT }, { sdk: payment, packageDir: PAYMENT_DIR }]);
  assert.match(script, /^import com\.lokalapps\.callingsdk\.host\.LokalCallingProvider$/m);
  assert.match(script, /^import com\.lokalapps\.callingsdk\.host\.calling$/m);
  assert.ok(
    script.includes(
      [
        '// @lokal/calling: kmp/lokal-sdk.gradle.kts',
        'run {',
        `val sdkPackageDir = file("${CALLING_DIR}")`,
        'val selected = listOf(LokalCallingProvider.ACME)',
        'the<LokalSdkHostExtension>().calling {',
        '    providers = selected',
        '}',
        '}',
        '',
      ].join('\n'),
    ),
  );
  // SDK plugins are settings plugins now: nothing of theirs goes on the buildscript classpath or gets applied here.
  assert.doesNotMatch(script, /classpath\("com\.lokalapps\.(callingsdk|paymentsdk)/);
  assert.doesNotMatch(script, /apply\(plugin = "com\.lokalapps\.(callingsdk|paymentsdk)/);
  // A package without a Kotlin file adds nothing to the build script.
  assert.doesNotMatch(script, /@lokal\/payment/);
  // The imports moved to the top.
  assert.equal(script.split(`${PROVIDER_IMPORT}\n`).length - 1, 1);
  // Every marker line is replaced.
  assert.doesNotMatch(script, /^\s*\/\/ lokal: SDK /m);
});

test('with no SDKs, the markers go and nothing is added', () => {
  const script = renderHostBuildScript(template, []);
  assert.doesNotMatch(script, /^\s*\/\/ lokal: SDK /m);
  assert.doesNotMatch(script, /com\.lokalapps\.callingsdk/);
});

test("imports the template already has are not repeated", () => {
  const script = renderHostBuildScript(template, [{ sdk: calling, packageDir: CALLING_DIR, script: CALLING_SCRIPT }]);
  assert.equal(script.split("import com.lokalapps.sdk.core.buildtools.LokalSdkHostExtension\n").length - 1, 1);
});

test("the package folder reaches the SDK's block as a Kotlin string, whatever it holds", () => {
  const script = renderHostBuildScript(template, [{ sdk: calling, packageDir: 'C:\\apps\\$demo "x"', script: 'println(1)\n' }]);
  assert.ok(script.includes('val sdkPackageDir = file("C:\\\\apps\\\\\\$demo \\"x\\"")'));
});

test('imports two SDKs share are written once', () => {
  const script = renderHostBuildScript(template, [
    { sdk: calling, packageDir: CALLING_DIR, script: CALLING_SCRIPT },
    { sdk: payment, packageDir: PAYMENT_DIR, script: `${PROVIDER_IMPORT}\nprintln(LokalCallingProvider.ACME)\n` },
  ]);
  assert.equal(script.split(`${PROVIDER_IMPORT}\n`).length - 1, 1);
});

test('a template without a marker fails clearly', () => {
  assert.throws(() => renderHostBuildScript('plugins {}\n', [{ sdk: calling, packageDir: CALLING_DIR }]), /has no "\/\/ lokal: SDK imports" line/);
});

test("the settings script names Core's settings plugin, then each SDK's, at their versions", () => {
  assert.deepEqual(settingsPluginLines([calling, payment]), [
    `id("com.lokalapps.sdk.core.settings") version "${CORE_SDK_VERSION}"`,
    'id("com.lokalapps.callingsdk.lokal-calling") version "0.0.1"',
    'id("com.lokalapps.paymentsdk.lokal-payment") version "1.0.0"',
  ]);
  const settings = renderHostSettings(settingsTemplate, [calling, payment]);
  assert.match(settings, /^plugins \{\n {4}id\("com\.lokalapps\.sdk\.core\.settings"\) version "[^"]+"\n {4}id\("com\.lokalapps\.callingsdk\.lokal-calling"\) version "0\.0\.1"\n {4}id\("com\.lokalapps\.paymentsdk\.lokal-payment"\) version "1\.0\.0"\n\}/m);
  assert.doesNotMatch(settings, /^\s*\/\/ lokal: SDK /m);
  // Core's settings plugin is named even with no SDK.
  assert.match(renderHostSettings(settingsTemplate, []), /^plugins \{\n {4}id\("com\.lokalapps\.sdk\.core\.settings"\) version "[^"]+"\n\}/m);
});

test("an SDK's Kotlin file is found through the app's node_modules", () => {
  const appRoot = appWith({ '@lokal/calling': CALLING_SCRIPT, '@lokal/payment': undefined });
  assert.equal(readSdkScript(appRoot, calling), CALLING_SCRIPT);
  assert.equal(readSdkScript(appRoot, payment), undefined);
  assert.throws(() => readSdkScript(appRoot, { ...calling, name: '@lokal/missing' }), /can't find the package @lokal\/missing/);
});

test("the app's copy is fresh, runnable and rendered", () => {
  const appRoot = appWith({ '@lokal/calling': CALLING_SCRIPT });
  fs.mkdirSync(path.join(hostDir(appRoot), 'stale'), { recursive: true });
  const dir = writeKmpHost(appRoot, [calling]);
  assert.equal(dir, path.join(appRoot, '.lokal-kmp', 'host'));
  assert.equal(fs.existsSync(path.join(dir, 'stale')), false);
  assert.equal(fs.readFileSync(path.join(appRoot, '.lokal-kmp', '.gitignore'), 'utf8'), '*\n');
  for (const file of ['settings.gradle.kts', 'gradle.properties', 'gradle/wrapper/gradle-wrapper.properties', 'src']) {
    assert.ok(fs.existsSync(path.join(dir, file)), file);
  }
  assert.ok(fs.statSync(path.join(dir, 'gradlew')).mode & 0o100, 'gradlew is executable');
  for (const skipped of ['build', '.gradle', '.kotlin']) assert.equal(fs.existsSync(path.join(dir, skipped)), false, skipped);
  const script = fs.readFileSync(path.join(dir, 'build.gradle.kts'), 'utf8');
  assert.doesNotMatch(script, /apply\(plugin = "com\.lokalapps\.callingsdk/);
  assert.match(script, /^the<LokalSdkHostExtension>\(\)\.calling \{$/m);
  assert.match(script, /^val sdkPackageDir = file\(".*\/node_modules\/@lokal\/calling"\)$/m);
  const settings = fs.readFileSync(path.join(dir, 'settings.gradle.kts'), 'utf8');
  assert.match(settings, /^ {4}id\("com\.lokalapps\.callingsdk\.lokal-calling"\) version "0\.0\.1"$/m);
});
