import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';

// Compiled to plugin/test-build, two levels under the package.
const packageRoot = path.resolve(__dirname, '..', '..');
const pkg = JSON.parse(fs.readFileSync(path.join(packageRoot, 'package.json'), 'utf8'));

test('package and Core are at one version, and the package ships no Maven artifacts', () => {
  const gradleProperties = fs.readFileSync(path.join(packageRoot, '../../kmp/gradle.properties'), 'utf8');
  const gradleVersion = /^coreSdkVersion=(.+)$/m.exec(gradleProperties)?.[1];
  assert.equal(pkg.version, pkg.lokalCoreSdk.nativeVersion);
  assert.equal(gradleVersion, pkg.lokalCoreSdk.nativeVersion);
  // Core's Kotlin artifacts come from Maven Central, by this version.
  assert.ok(!pkg.files.includes('maven'));
  assert.doesNotMatch(pkg.scripts.prepack, /publishToMavenLocal/);
});

test('package ships its JS API file, and its tests keep the file in step with the code', () => {
  assert.ok(pkg.files.includes('api'));
  assert.match(pkg.scripts.test, /npm run api:check/);
  assert.ok(fs.existsSync(path.join(packageRoot, 'api', 'react-native-core.api')));
});
