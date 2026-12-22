import assert from 'node:assert/strict';
import { test } from 'node:test';

import { AndroidConfig } from 'expo/config-plugins';

import {
  configureAppBuildGradle,
  configureBuildscriptClasspath,
  configureGradleProperties,
  configurePluginRepositories,
  configureProjectRepositories,
  configureRepositoryForwarding,
  configureSettings,
  configureSettingsPlugins,
  LOKAL_MAVEN,
  MAVEN_LOCAL,
} from '../build/android/withAndroidKmpHost';
import { CORE_SDK_VERSION } from '../build/options';

type PropertiesItem = AndroidConfig.Properties.PropertiesItem;

// The parts of Expo's generated android/settings.gradle that the plugin edits.
const SETTINGS = [
  'pluginManagement {',
  '  includeBuild(reactNativeGradlePlugin)',
  '}',
  'plugins {',
  '  id("com.facebook.react.settings")',
  '}',
  'extensions.configure(com.facebook.react.ReactSettingsExtension) { ex ->',
  '}',
  "rootProject.name = 'App'",
  "include ':app'",
  'includeBuild(expoAutolinking.reactNativeGradlePlugin)',
  '',
].join('\n');

const BUILD_GRADLE = ['allprojects {', '  repositories {', '    google()', '  }', '}', ''].join('\n');

test("settings include the app's copy of the KMP host after the app, once", () => {
  const once = configureSettings(SETTINGS, '../.lokal-kmp/host');
  assert.match(once, /include ':app'\n\/\/ @generated begin lokal-kmp-project/);
  assert.match(once, /project\(':lokal-kmp'\)\.projectDir = file\('\.\.\/\.lokal-kmp\/host'\)/);
  assert.equal(configureSettings(once, '../.lokal-kmp/host'), once);
});

const FOLDERS = ['/apps/demo/node_modules/@lokal/core/maven', "/apps/O'Brien/node_modules/@lokal/payment/maven"];
const NO_FOLDERS: string[] = [];

test("every Maven folder comes before Maven Local, which is added only when asked, and Lokal's repository is last", () => {
  const on = configureProjectRepositories(BUILD_GRADLE, true, FOLDERS);
  const lines = on.split('\n');
  const begin = lines.findIndex((line) => line.startsWith('// @generated begin lokal-kmp-repositories'));
  assert.equal(lines[begin - 1], '  repositories {');
  assert.deepEqual(lines.slice(begin + 1, begin + 5), [
    "    maven { url = new File('/apps/demo/node_modules/@lokal/core/maven').toURI() }",
    "    maven { url = new File('/apps/O\\'Brien/node_modules/@lokal/payment/maven').toURI() }",
    `    ${MAVEN_LOCAL}`,
    `    ${LOKAL_MAVEN}`,
  ]);
  assert.ok(lines[begin + 5].startsWith('// @generated end lokal-kmp-repositories'));
  assert.equal(configureProjectRepositories(on, true, FOLDERS), on);
  const off = configureProjectRepositories(on, false, FOLDERS);
  assert.doesNotMatch(off, /mavenLocal/);
  assert.match(off, /@lokal\/payment\/maven/);
  // With nothing on this computer to use, Lokal's repository is the only line: it's where Core comes from.
  const alone = configureProjectRepositories(on, false, []).split('\n');
  const first = alone.findIndex((line) => line.startsWith('// @generated begin lokal-kmp-repositories'));
  assert.deepEqual(alone.slice(first + 1, first + 3), [`    ${LOKAL_MAVEN}`, '// @generated end lokal-kmp-repositories']);
});

test("Lokal's repository is the one Core is published to", () => {
  assert.equal(LOKAL_MAVEN, "maven { url = uri('https://maven.getlokalapp.com') }");
});

test("the app's plugin repositories list every Maven folder, Maven Local when asked, Lokal's repository, then the public ones", () => {
  const once = configurePluginRepositories(SETTINGS, FOLDERS, false);
  assert.match(once, /^pluginManagement \{\n\/\/ @generated begin lokal-kmp-plugin-repositories[^\n]*\n {2}repositories \{\n {4}maven \{ url = new File\('\/apps\/demo\/node_modules\/@lokal\/core\/maven'\)/);
  assert.match(once, /@lokal\/payment\/maven/);
  assert.doesNotMatch(once, /mavenLocal/);
  assert.ok(once.includes(`payment/maven').toURI() }\n    ${LOKAL_MAVEN}\n    gradlePluginPortal()\n    google()\n    mavenCentral()\n  }`), once);
  assert.equal(configurePluginRepositories(once, FOLDERS, false), once);
  assert.doesNotMatch(configurePluginRepositories(once, FOLDERS.slice(0, 1), false), /@lokal\/payment\/maven/);
  const on = configurePluginRepositories(once, FOLDERS, true);
  assert.ok(on.includes(`payment/maven').toURI() }\n    ${MAVEN_LOCAL}\n    ${LOKAL_MAVEN}\n    gradlePluginPortal()`), on);
  assert.doesNotMatch(configurePluginRepositories(on, FOLDERS, false), /mavenLocal/);
});

const calling = { name: '@lokal/calling', gradlePlugin: { id: 'com.lokalapps.callingsdk.lokal-calling', version: '0.0.1' } };
const payment = { name: '@lokal/payment', gradlePlugin: { id: 'com.lokalapps.paymentsdk.lokal-payment', version: '1.0.0' } };

test("the settings plugins block names Core's settings plugin, then each SDK's, once", () => {
  const once = configureSettingsPlugins(SETTINGS, [calling, payment]);
  assert.match(once, new RegExp(`^plugins \\{\\n\\/\\/ @generated begin lokal-kmp-settings-plugins[^\\n]*\\n {2}id\\("com\\.lokalapps\\.sdk\\.core\\.settings"\\) version "${CORE_SDK_VERSION}"\\n {2}id\\("com\\.lokalapps\\.callingsdk\\.lokal-calling"\\) version "0\\.0\\.1"\\n {2}id\\("com\\.lokalapps\\.paymentsdk\\.lokal-payment"\\) version "1\\.0\\.0"\\n\\/\\/ @generated end lokal-kmp-settings-plugins\\n {2}id\\("com\\.facebook\\.react\\.settings"\\)`, 'm'));
  assert.equal(configureSettingsPlugins(once, [calling, payment]), once);
  assert.doesNotMatch(configureSettingsPlugins(once, [calling]), /paymentsdk/);
  assert.throws(() => configureSettingsPlugins('rootProject.name = "App"\n', [calling]), /no plugins \{ \} block/);
});

test("settings-managed repositories are forwarded to every project, before React's settings extension", () => {
  const once = configureRepositoryForwarding(SETTINGS);
  assert.match(once, /\/\/ @generated begin lokal-kmp-repository-forwarding[^\n]*\ndependencyResolutionManagement\.repositories\n[\s\S]*targetProject\.repositories\.maven \{ url = sdkRepository\.url \}[\s\S]*\/\/ @generated end lokal-kmp-repository-forwarding\nextensions\.configure\(com\.facebook\.react\.ReactSettingsExtension\)/);
  assert.equal(configureRepositoryForwarding(once), once);
});

const CLASSPATH = `    classpath("com.lokalapps.sdk.core.host-android:com.lokalapps.sdk.core.host-android.gradle.plugin:${CORE_SDK_VERSION}")`;

test("Core's Android host plugin is on the root buildscript classpath, in a block of its own ahead of the template's", () => {
  const root = ['// Top-level build file', '', 'buildscript {', '  repositories {', '    google()', '  }', '}', ''].join('\n');
  const on = configureBuildscriptClasspath(root, true, FOLDERS);
  const lines = on.split('\n');
  const begin = lines.findIndex((line) => line.startsWith('// @generated begin lokal-kmp-buildscript'));
  assert.deepEqual(lines.slice(begin + 1, begin + 14), [
    'buildscript {',
    '  repositories {',
    "    maven { url = new File('/apps/demo/node_modules/@lokal/core/maven').toURI() }",
    "    maven { url = new File('/apps/O\\'Brien/node_modules/@lokal/payment/maven').toURI() }",
    `    ${MAVEN_LOCAL}`,
    `    ${LOKAL_MAVEN}`,
    // For the plugin's own dependencies, whatever the root file's own block lists.
    '    mavenCentral()',
    '  }',
    '  dependencies {',
    CLASSPATH,
    '  }',
    '}',
    '// @generated end lokal-kmp-buildscript',
  ]);
  assert.deepEqual(lines.slice(begin + 14, begin + 16), ['buildscript {', '  repositories {']);
  assert.equal(configureBuildscriptClasspath(on, true, FOLDERS), on);
  const off = configureBuildscriptClasspath(on, false, NO_FOLDERS);
  assert.doesNotMatch(off, /mavenLocal|@lokal\/payment/);
  assert.ok(off.includes(`  repositories {\n    ${LOKAL_MAVEN}\n    mavenCentral()\n  }\n  dependencies {\n${CLASSPATH}`), off);
});

test("a root buildscript block whose brace is on the next line still gets Core's block ahead of it", () => {
  const on = configureBuildscriptClasspath('// Top-level build file\nbuildscript\n{\n  repositories {\n    google()\n  }\n}\n', false, NO_FOLDERS);
  assert.match(on, /^\/\/ Top-level build file\n\/\/ @generated begin lokal-kmp-buildscript/);
  assert.match(on, /\/\/ @generated end lokal-kmp-buildscript\nbuildscript\n\{\n/);
  assert.equal(configureBuildscriptClasspath(on, false, NO_FOLDERS), on);
});

test('a root build file with no buildscript block gets one at the top', () => {
  const on = configureBuildscriptClasspath('plugins {\n  id("com.android.application") apply false\n}\n', false, NO_FOLDERS);
  assert.match(on, /^\/\/ @generated begin lokal-kmp-buildscript[^\n]*\nbuildscript \{\n {2}repositories \{\n[^\n]*maven\.getlokalapp\.com[^\n]*\n {4}mavenCentral\(\)\n {2}\}/);
  assert.match(on, /\/\/ @generated end lokal-kmp-buildscript\nplugins \{/);
  assert.equal(configureBuildscriptClasspath(on, false, NO_FOLDERS), on);
});

test("Core's Android host plugin is applied to the app module by an apply line, once, ahead of the Android plugin", () => {
  const app = 'apply plugin: "com.android.application"\napply plugin: "com.facebook.react"\n';
  const on = configureAppBuildGradle(app);
  assert.match(on, /^\/\/ @generated begin lokal-kmp-android-host[^\n]*\napply plugin: "com\.lokalapps\.sdk\.core\.host-android"\n\/\/ @generated end lokal-kmp-android-host\napply plugin: "com\.android\.application"/);
  assert.equal(configureAppBuildGradle(on), on);
});

test("no plugins block is written to the app module, where one below another config plugin's statement stops Gradle", () => {
  // What expo-datadog leaves at the top of the file.
  const app = ['plugins {', '  id "com.datadoghq.dd-sdk-android-gradle-plugin" version "1.0.0"', '}', 'datadog {', '}', 'apply plugin: "com.android.application"', ''].join('\n');
  const on = configureAppBuildGradle(app);
  assert.equal(on.match(/^plugins\s*\{/gm)?.length, 1);
  assert.match(on, /datadog \{\n\}\n\/\/ @generated begin lokal-kmp-android-host/);
});

test('the plugins block an earlier version wrote is replaced on the next prebuild', () => {
  const old = [
    '// @generated begin lokal-kmp-android-host - expo prebuild (DO NOT MODIFY) sync-bfe31c0be0f40c9ef75f1e0c07397476b9d73ac8',
    'plugins {',
    '  id "com.lokalapps.sdk.core.host-android" version "1.0.0-rc.7"',
    '}',
    '// @generated end lokal-kmp-android-host',
    'apply plugin: "com.android.application"',
    '',
  ].join('\n');
  const on = configureAppBuildGradle(old);
  assert.doesNotMatch(on, /plugins \{/);
  assert.match(on, /apply plugin: "com\.lokalapps\.sdk\.core\.host-android"\n\/\/ @generated end lokal-kmp-android-host\napply plugin: "com\.android\.application"/);
});

test("Gradle properties carry the Core version, Maven Local, the Maven folders and the SDKs' properties", () => {
  const calling = {
    name: '@lokal/calling',
    gradlePlugin: { id: 'com.lokalapps.callingsdk.lokal-calling', version: '0.0.1' },
    properties: { lokalCallingProviders: 'acme' },
  };
  const callingMaven = '/apps/demo/node_modules/@lokal/calling/maven';
   const properties = configureGradleProperties([], true, [calling], [callingMaven], ['MICROPHONE'], 'warn');
  assert.deepEqual(properties, [
    { type: 'property', key: 'lokalCoreVersion', value: CORE_SDK_VERSION },
    { type: 'property', key: 'lokalUseMavenLocal', value: 'true' },
    { type: 'property', key: 'lokalMavenRepositories', value: callingMaven },
    { type: 'property', key: 'lokalCorePermissions', value: 'MICROPHONE' },
    // Core's Android host plugin looks for SDK modules only in the KMP host, so it never evaluates libraries like notifee.
    { type: 'property', key: 'lokalSdkProjects', value: ':lokal-kmp' },
    // app.json's nativeApiCheck, and that it came from there, for the Gradle check's messages.
    { type: 'property', key: 'lokal.core.apiCheck', value: 'warn' },
    { type: 'property', key: 'lokalApiCheckFromAppJson', value: 'true' },
    { type: 'property', key: 'lokalCallingProviders', value: 'acme' },
    { type: 'property', key: 'lokalSdkPropertyKeys', value: 'lokalCallingProviders' },
  ]);
});

test('a property an SDK stops setting is removed; one the app wrote stays', () => {
  const sdk = (properties: Record<string, string>) => ({ name: '@example/sdk', gradlePlugin: { id: 'example.sdk', version: '1.0' }, properties });
  const first = configureGradleProperties([{ type: 'property', key: 'appOwn', value: 'kept' }], false, [sdk({ kept: 'a', gone: 'b' })], NO_FOLDERS);
  const second = configureGradleProperties(first, false, [sdk({ kept: 'a' })], NO_FOLDERS);
  const keys = second.flatMap((entry) => (entry.type === 'property' ? [entry.key] : []));
  assert.ok(keys.includes('appOwn'));
  assert.ok(keys.includes('kept'));
  assert.ok(!keys.includes('gone'));
  assert.deepEqual(second.find((entry) => entry.type === 'property' && entry.key === 'lokalSdkPropertyKeys'),
    { type: 'property', key: 'lokalSdkPropertyKeys', value: 'kept' });
});

test('accepted dotted, hyphenated and empty SDK properties reach Android unchanged', () => {
  const properties = { 'demo.sdk': 'enabled', 'demo-mode': 'two words', demo_plain: 'a=b', empty: '' };
  const sdk = { name: '@example/sdk', gradlePlugin: { id: 'example.sdk', version: '1.0' }, properties };
  const result = configureGradleProperties([], false, [sdk], NO_FOLDERS);
  for (const [key, value] of Object.entries(properties)) {
    assert.deepEqual(result.find((entry) => entry.type === 'property' && entry.key === key), { type: 'property', key, value });
  }
});

test("an SDK property the app's own file sets fails, naming both", () => {
  const sdk = { name: '@example/sdk', gradlePlugin: { id: 'example.sdk', version: '1.0' }, properties: { exampleMode: 'sdk' } };
  const appOwn: PropertiesItem[] = [{ type: 'property', key: 'exampleMode', value: 'app' }];
  assert.throws(() => configureGradleProperties(appOwn, false, [sdk], NO_FOLDERS), /android\/gradle\.properties sets "exampleMode", which @example\/sdk sets/);
  // The plugin's own earlier write is fine to replace.
  const written = configureGradleProperties([], false, [sdk], NO_FOLDERS);
  assert.doesNotThrow(() => configureGradleProperties(written, false, [sdk], NO_FOLDERS));
});
