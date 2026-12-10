import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { test, type TestContext } from 'node:test';

import {
  checkSdkPackagesJs, dangerousWarning, hasJs, missingJs, missingJsMessage, packageJsFiles, parseJsApi, scanJsUses, sdkPackages, withWayOut,
} from '../build/jsApi';
import { readApiCheck, readJsApiCheck } from '../build/options';

const CORE = '@lokal-dev/react-native-core';

const api = parseJsApi(
  [
    '// a comment',
    'core class LokalLogger',
    'core const LokalCore',
    'core constructor JsObjectCache<T>()',
    'core function bridgeJsonText(value: unknown): string',
    'core member LokalCore.setLogger(logger: LokalLogger | null): void',
    'core member LokalLogger.destroy(): void',
    'core static LokalLogger.create(): LokalLogger',
    'core type Permission',
    "core value Permission 'MICROPHONE'",
    'core type LokalLogError',
    'core field LokalLogError.stack: string | null',
    'core type QuestionAnswerer<P> = (payload: P) => Promise<Record<string, unknown> | null>',
    'plugin alias AndroidManifest = AndroidConfig.Manifest.AndroidManifest',
    'plugin const withLokalSdk(config: ExpoConfig, props: LokalSdk): ExpoConfig',
    'plugin function setDeepLink(manifest: AndroidManifest, key: string, link?: DeepLink): AndroidManifest',
  ].join('\n'),
);

const uses = (source: string) => scanJsUses(source, CORE).map((use) => `${use.entry}:${use.name}${use.member ? `.${use.member}` : ''}`);

test('an API file gives the exported names, and the members that can be read off an object or a class itself', () => {
  // A type is a name. Its fields and values aren't, and neither is a name the package keeps to itself: `core field
  // LokalLogError.stack` and `plugin alias AndroidManifest` add nothing an import can ask for.
  assert.deepEqual([...api.names].sort(), [
    'core:LokalCore', 'core:LokalLogError', 'core:LokalLogger', 'core:Permission', 'core:QuestionAnswerer', 'core:bridgeJsonText',
    'plugin:setDeepLink', 'plugin:withLokalSdk',
  ]);
  assert.deepEqual([...api.owners].sort(), ['core:LokalCore', 'core:LokalLogger']);
  // LokalLogger.destroy is reached through an instance, not through the class.
  assert.deepEqual([...api.members].sort(), ['core:LokalCore.setLogger', 'core:LokalLogger.create']);
});

test('ES module imports are found, with renamed, namespace and re-exported names', () => {
  assert.deepEqual(uses(`import { bridgeJsonText, LokalCore as Core } from '${CORE}';\nCore.setLogger(null); Core.gone();`), [
    'core:bridgeJsonText', 'core:LokalCore', 'core:LokalCore.setLogger', 'core:LokalCore.gone',
  ]);
  assert.deepEqual(uses(`import * as core from "${CORE}";\ncore.bridgeJsonText(1); other.core.nope();`), ['core:bridgeJsonText']);
  assert.deepEqual(uses(`export { bridgeJsonText as toJson, LokalLogger } from '${CORE}';`), ['core:bridgeJsonText', 'core:LokalLogger']);
  assert.deepEqual(uses(`import type { Permission } from '${CORE}';\nimport { type PermissionState, LokalCore } from '${CORE}';`), ['core:LokalCore']);
});

test('CommonJS requires are found, as TypeScript and as people write them', () => {
  assert.deepEqual(uses(`const build_1 = require("${CORE}/plugin/build");\nconfig = (0, build_1.withLokalSdk)(config, {});\nbuild_1.setDeepLink(a, b);`), [
    'plugin:withLokalSdk', 'plugin:setDeepLink',
  ]);
  assert.deepEqual(uses(`const { bridgeJsonText, LokalCore: Core } = require('${CORE}');\nCore.setLogger(null);`), [
    'core:bridgeJsonText', 'core:LokalCore', 'core:LokalCore.setLogger',
  ]);
  assert.deepEqual(uses(`const core_1 = __importStar(require("${CORE}"));\ncore_1.LokalCore.setLogger(null); core_1.default;`), ['core:LokalCore']);
  assert.deepEqual(uses(`module.exports = require('${CORE}').bridgeJsonText;`), ['core:bridgeJsonText']);
});

test('comments, other packages, paths that are not an entry point and built-in properties are left alone', () => {
  assert.deepEqual(uses(`/** import { gone } from '${CORE}' */\n// const { gone } = require('${CORE}');\nconst url = 'https://example.com'; // ${CORE}`), []);
  assert.deepEqual(uses(`import { gone } from '${CORE}-extras';\nimport { other } from 'react-native';\nimport { deep } from '${CORE}/build/internal';`), []);
  assert.deepEqual(uses(`import { LokalLogger } from '${CORE}';\nLokalLogger.name; LokalLogger.prototype.destroy; LokalLogger.create();`), ['core:LokalLogger', 'core:LokalLogger.create']);
});

test('a use is satisfied by an exported name, and a member only where the API lists members', () => {
  assert.ok(hasJs(api, { entry: 'core', name: 'bridgeJsonText' }));
  assert.ok(hasJs(api, { entry: 'core', name: 'Permission' }));
  assert.ok(hasJs(api, { entry: 'core', name: 'LokalCore', member: 'setLogger' }));
  assert.ok(hasJs(api, { entry: 'core', name: 'LokalLogger', member: 'create' }));
  // A function's own properties aren't listed, so nothing is claimed about them.
  assert.ok(hasJs(api, { entry: 'plugin', name: 'withLokalSdk', member: 'displayName' }));
  assert.ok(!hasJs(api, { entry: 'core', name: 'gone' }));
  assert.ok(!hasJs(api, { entry: 'plugin', name: 'bridgeJsonText' }));
  assert.ok(!hasJs(api, { entry: 'core', name: 'LokalCore', member: 'gone' }));
  assert.ok(!hasJs(api, { entry: 'core', name: 'LokalLogger', member: 'destroy' }));
});

/** An app with an SDK package built on Core, a package that isn't, and one that's listed but not installed. */
function app(t: TestContext, sdkJs: Record<string, string>) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'lokal-js-api-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const write = (file: string, text: string) => {
    fs.mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
    fs.writeFileSync(path.join(root, file), text);
  };
  write('package.json', JSON.stringify({ dependencies: { [CORE]: '1.0.0', '@lokal/notes': '2.0.0', lodash: '4.0.0', 'not-installed': '1.0.0' } }));
  write('node_modules/@lokal/notes/package.json', JSON.stringify({ name: '@lokal/notes', version: '2.0.0', peerDependencies: { [CORE]: '*' } }));
  write('node_modules/lodash/package.json', JSON.stringify({ name: 'lodash', version: '4.0.0' }));
  write('node_modules/lodash/index.js', `require('${CORE}').gone;`);
  for (const [file, text] of Object.entries(sdkJs)) write(`node_modules/@lokal/notes/${file}`, text);
  return root;
}

test("the app's SDK packages are its dependencies that name Core, and only their shipped JS is read", (t) => {
  const root = app(t, {
    'build/index.js': '',
    'plugin/build/withNotes.js': '',
    'app.plugin.js': '',
    'build/index.test.js': '',
    'src/index.js': '',
    'node_modules/dep/index.js': '',
    'ios/Pods/x.js': '',
    'build/index.d.ts': '',
  });
  const [sdk, ...others] = sdkPackages(root, CORE);
  assert.deepEqual(others, []);
  assert.deepEqual([sdk.name, sdk.version], ['@lokal/notes', '2.0.0']);
  assert.deepEqual(packageJsFiles(sdk.dir).map((file) => path.relative(sdk.dir, file)), ['app.plugin.js', 'build/index.js', 'plugin/build/withNotes.js']);
});

test('what an SDK package uses and Core lacks is reported by package, name and file', (t) => {
  const root = app(t, {
    'build/index.js': `import { bridgeJsonText, LokalCore, gone } from '${CORE}';\nLokalCore.setLogger(null); LokalCore.explain();`,
    'plugin/build/withNotes.js': `const build_1 = require("${CORE}/plugin/build");\n(0, build_1.withLokalSdk)(c, {}); (0, build_1.setLink)(m);`,
  });
  const missing = missingJs(root, api, CORE);
  assert.deepEqual(missing.map(({ file, use }) => `${file} ${use.entry}:${use.name}${use.member ? `.${use.member}` : ''}`), [
    'build/index.js core:gone', 'build/index.js core:LokalCore.explain', 'plugin/build/withNotes.js plugin:setLink',
  ]);
  assert.equal(
    missingJsMessage(missing, CORE, '1.0.0'),
    [
      "Lokal SDK packages in this app use JS that @lokal-dev/react-native-core 1.0.0 doesn't have:",
      '- @lokal/notes 2.0.0 uses',
      '    gone, from @lokal-dev/react-native-core   (in build/index.js)',
      '    LokalCore.explain, from @lokal-dev/react-native-core   (in build/index.js)',
      '    setLink, from @lokal-dev/react-native-core/plugin/build   (in plugin/build/withNotes.js)',
      'The app would fail when it runs that code. Use a @lokal-dev/react-native-core that has these, or releases of the SDK packages built for 1.0.0.',
    ].join('\n'),
  );
});

test("the check stops the prebuild by default, naming the dangerous workaround, and with it set warns under a skull", (t) => {
  const broken = app(t, { 'build/index.js': `import { goneFromCore } from '${CORE}';` });
  assert.throws(() => checkSdkPackagesJs(broken, 'fail'), (error: Error) => {
    assert.match(error.message, /goneFromCore, from @lokal-dev\/react-native-core   \(in build\/index\.js\)/);
    assert.match(error.message, /☠️  DANGEROUS WORKAROUND: "jsApiCheck": "warn" in @lokal-dev\/react-native-core's options in app\.json builds the app anyway/);
    return true;
  });
  const warnings: string[] = [];
  checkSdkPackagesJs(broken, 'warn', (message) => warnings.push(message));
  // Expo reads the config several times in one command: the same report is logged once.
  checkSdkPackagesJs(broken, 'warn', (message) => warnings.push(message));
  assert.equal(warnings.length, 1);
  assert.match(warnings[0], /^ {5}______\n {2}\.-" {6}"-\.\n/);
  assert.match(warnings[0], /THIS APP WILL CRASH\n.*"jsApiCheck": "warn" is a dangerous workaround/);
  assert.match(warnings[0], /goneFromCore/);
  assert.match(warnings[0], /Do not ship this build\./);
  checkSdkPackagesJs(broken, 'off', () => assert.fail('off must not check'));

  // What the real packages import today is all in this package's own API file.
  const fine = app(t, { 'build/index.js': `import { bridgeJsonText, JsObjectCache, LokalCore } from '${CORE}';\nLokalCore.answerQuestions('k', null);` });
  checkSdkPackagesJs(fine, 'fail', () => assert.fail('nothing is missing'));
});

test('the messages keep their shape', () => {
  assert.match(withWayOut('Something is missing.', CORE), /^Something is missing\.\n\n☠️  DANGEROUS WORKAROUND: /);
  assert.equal(dangerousWarning('Something is missing.').split('\n').length, 12 + 6);
});

test('jsApiCheck takes fail, warn or off, and is fail when unset', () => {
  assert.equal(readJsApiCheck(undefined), 'fail');
  assert.equal(readJsApiCheck('warn'), 'warn');
  assert.equal(readJsApiCheck('off'), 'off');
  assert.throws(() => readJsApiCheck('strict'), /jsApiCheck must be "fail", "warn" or "off"/);
  assert.equal(readApiCheck(undefined, 'nativeApiCheck'), 'fail');
  assert.equal(readApiCheck('warn', 'nativeApiCheck'), 'warn');
  assert.throws(() => readApiCheck(true, 'nativeApiCheck'), /nativeApiCheck must be "fail", "warn" or "off"/);
});
