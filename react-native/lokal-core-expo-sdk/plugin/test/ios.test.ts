import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { test } from 'node:test';

import { readDeploymentTarget, renderIosSettings } from '../build/ios/withIosKmpHost';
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
  const text = renderIosSettings({ appRoot, iosName: 'Demo', minimumVersion: '16.4', useMavenLocal: false, sdks: [calling, payment] });
  assert.equal(
    text,
    [
      `lokalConsumerRoot=${appRoot}`,
      'lokalIosProjectName=Demo',
      'lokalIosMinimumVersion=16.4',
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
    // Where Core is published: after what's on this computer, and for Lokal's groups only.
    const lokal = repositories.indexOf('maven { url = java.net.URI("https://lokal-app.github.io/maven"); content { includeGroupByRegex("com\\\\.lokalapps(\\\\..*)?") } }');
    assert.ok(lokal > local, `${file} ${name}: Lokal's Maven repository comes after Maven Local`);
  }
});

test('the deployment target is the lowest one in the project', () => {
  const file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'lokal-')), 'project.pbxproj');
  fs.writeFileSync(file, 'IPHONEOS_DEPLOYMENT_TARGET = 16.4;\nIPHONEOS_DEPLOYMENT_TARGET = "15.10";\nIPHONEOS_DEPLOYMENT_TARGET = 15.2;\n');
  assert.equal(readDeploymentTarget(file), '15.2');
});

test('a project without a deployment target fails clearly', () => {
  const file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'lokal-')), 'project.pbxproj');
  fs.writeFileSync(file, '{}');
  assert.throws(() => readDeploymentTarget(file), /no IPHONEOS_DEPLOYMENT_TARGET/);
});
