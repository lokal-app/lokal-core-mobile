import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { test } from 'node:test';

import { renderIosSettings } from '../build/ios/withIosKmpHost';
import { CORE_SDK_VERSION, KMP_HOST_DIR } from '../build/options';

test("the iOS settings file has the app, Core, the Maven folders and the SDKs' properties", () => {
  const calling = {
    name: '@lokal/calling',
    gradlePlugin: { id: 'com.lokalapps.callingsdk.lokal-calling', version: '0.0.1' },
    properties: { lokalCallingProviders: 'acme' },
  };
  const payment = { name: '@lokal/payment', gradlePlugin: { id: 'com.lokalapps.paymentsdk.lokal-payment', version: '0.0.1' } };
  // An app with both packages installed, Payment's shipping a maven/ folder.
  const appRoot = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'lokal-app-')));
  for (const [name, maven] of [[calling.name, false], [payment.name, true]] as const) {
    const dir = path.join(appRoot, 'node_modules', name);
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, 'package.json'), JSON.stringify({ name }));
    if (maven) fs.mkdirSync(path.join(dir, 'maven'));
  }
  const text = renderIosSettings({ appRoot, iosName: 'Demo', useMavenLocal: false, sdks: [calling, payment] });
  assert.equal(
    text,
    [
      `lokalConsumerRoot=${appRoot}`,
      'lokalIosProjectName=Demo',
      `lokalCoreVersion=${CORE_SDK_VERSION}`,
      'lokalUseMavenLocal=false',
      `lokalMavenRepositories=${path.join(appRoot, 'node_modules', '@lokal', 'payment', 'maven')}`,
      'lokalCorePermissions=',
      'lokal.core.apiCheck=fail',
      'lokalApiCheckFromAppJson=true',
      'lokalCallingProviders=acme',
      '',
    ].join('\n'),
  );
});

test("the iOS settings file has the app's iOS version only when app.json gives it", () => {
  const appRoot = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'lokal-app-')));
  const given = renderIosSettings({ appRoot, iosName: 'Demo', useMavenLocal: false, iosMinimumVersion: '16.0', sdks: [] });
  assert.match(given, /^lokalIosMinimumVersion=16\.0$/m);
  assert.doesNotMatch(renderIosSettings({ appRoot, iosName: 'Demo', useMavenLocal: false, sdks: [] }), /lokalIosMinimumVersion/);
  // The KMP host hands it to Core's host plugin, and leaves it unset without the property.
  const build = fs.readFileSync(path.join(KMP_HOST_DIR, 'build.gradle.kts'), 'utf8');
  assert.match(build, /minimumVersion = providers\.gradleProperty\("lokalIosMinimumVersion"\)\.orNull\?\.takeIf \{ it\.isNotBlank\(\) \}/);
});

test("the KMP host reads the Maven folders, then Maven Local, then Lokal's repository, for plugins and for libraries", () => {
  const readsFolders = /providers\.gradleProperty\("lokalMavenRepositories"\)[^\n]*maven \{ url = java\.io\.File\(folder\)\.toURI\(\) \}/;
  const block = (text: string, name: string) => {
    const start = text.indexOf(`${name} {`);
    assert.ok(start >= 0, `no ${name} block`);
    return text.slice(start, text.indexOf('\n}', start));
  };
  const settings = fs.readFileSync(path.join(KMP_HOST_DIR, 'settings.gradle.kts'), 'utf8');
  const script = fs.readFileSync(path.join(KMP_HOST_DIR, 'build.gradle.kts'), 'utf8');
  for (const [file, text, name] of [
    ['settings.gradle.kts', settings, 'pluginManagement'],
    ['settings.gradle.kts', settings, 'dependencyResolutionManagement'],
    ['build.gradle.kts', script, 'buildscript'],
  ]) {
    const repositories = block(text, name);
    assert.match(repositories, readsFolders, `${file} ${name}`);
    // Maven Local answers only for Lokal's groups, never for whatever else is in ~/.m2.
    assert.doesNotMatch(repositories, /mavenLocal\(\)/, `${file} ${name}: Maven Local must be filtered`);
    const local = repositories.indexOf('mavenLocal { content { includeGroupByRegex("com\\\\.lokalapps(\\\\..*)?") } }');
    assert.ok(local >= 0, `${file} ${name}: Maven Local, filtered`);
    assert.ok(repositories.search(readsFolders) < local, `${file} ${name}: Maven folders come before Maven Local`);
    // Where Core is published: after what's on this computer.
    const lokal = repositories.indexOf('maven { url = java.net.URI("https://maven.getlokalapp.com") }');
    assert.ok(lokal > local, `${file} ${name}: Lokal's Maven repository comes after Maven Local`);
  }
});

test("the pod's iOS minimum is Core's, kept in package.json and equal to the Kotlin constant", () => {
  const packageRoot = path.join(__dirname, '..', '..');
  const minimum = JSON.parse(fs.readFileSync(path.join(packageRoot, 'package.json'), 'utf8')).lokalCoreSdk.iosMinimum;
  assert.match(minimum, /^[0-9]+(\.[0-9]+){0,2}$/);
  // The pod reads it there, and nothing writes the number a second time in this package.
  const podspec = fs.readFileSync(path.join(packageRoot, 'ios', 'LokalReactNativeCore.podspec'), 'utf8');
  assert.match(podspec, /s\.platforms = \{ :ios => package\['lokalCoreSdk'\]\['iosMinimum'\] \}/);
  // Core's Gradle host plugin holds the number, and checks apps against it. CocoaPods reads pods before any Gradle
  // code runs, so the pod has this copy: the two must be the same.
  const kotlin = fs.readFileSync(
    path.join(packageRoot, '..', '..', 'kmp', 'gradle-plugins', 'host-spi', 'src', 'main', 'kotlin', 'com', 'lokalapps', 'sdk', 'core', 'buildtools', 'IosHostConfiguration.kt'),
    'utf8',
  );
  assert.equal(/const val CORE_IOS_MINIMUM: String = "([0-9.]+)"/.exec(kotlin)?.[1], minimum);
});
