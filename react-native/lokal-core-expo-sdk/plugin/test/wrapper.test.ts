import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { test, type TestContext } from 'node:test';

import { writeKmpHost } from '../build/host';
import { renderIosSettings } from '../build/ios/withIosKmpHost';
import { checkSdk } from '../build/sdks';

// Run the shipped wrapper copied by the real host generator; only Java is replaced.
function fixture(t: TestContext) {
  const appRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'lokal wrapper app '));
  t.after(() => fs.rmSync(appRoot, { recursive: true, force: true }));
  const host = writeKmpHost(appRoot, []);
  const javaHome = path.join(appRoot, 'fake jdk');
  fs.mkdirSync(path.join(javaHome, 'bin'), { recursive: true });
  fs.writeFileSync(path.join(javaHome, 'bin', 'java'), `#!${process.execPath}\nprocess.stdout.write(JSON.stringify(process.argv.slice(2)));\n`, { mode: 0o755 });
  const config = path.join(appRoot, '.lokal-kmp', 'gradle.properties');
  const run = (discovery: 'explicit' | 'xcode', args: string[] = []) => {
    const env: NodeJS.ProcessEnv = { ...process.env, JAVA_HOME: javaHome, JAVA_OPTS: '', GRADLE_OPTS: '' };
    delete env.LOKAL_CONSUMER_CONFIG;
    delete env.PROJECT_DIR;
    if (discovery === 'explicit') env.LOKAL_CONSUMER_CONFIG = config;
    else env.PROJECT_DIR = path.join(appRoot, 'ios') + '/';
    return spawnSync(path.join(host, 'gradlew'), args, { cwd: host, env, encoding: 'utf8', timeout: 10_000 });
  };
  return { appRoot, config, run };
}

function gradleArgs(result: ReturnType<ReturnType<typeof fixture>['run']>): string[] {
  assert.equal(result.status, 0, result.stderr || String(result.error));
  const javaArgs: string[] = JSON.parse(result.stdout);
  const main = javaArgs.indexOf('org.gradle.wrapper.GradleWrapperMain');
  assert.ok(main >= 0);
  return javaArgs.slice(main + 1);
}

for (const discovery of ['explicit', 'xcode'] as const) {
  test(`the generated wrapper preserves accepted keys and literal values via ${discovery} discovery`, (t) => {
    const { appRoot, config, run } = fixture(t);
    const properties = {
      'demo.sdk': 'enabled',
      'demo-mode': 'strict',
      demo_plain: ' two words ',
      empty: '',
      equals: 'a=b=c',
      literal: String.raw`back\slash "quote" 'single' $HOME $(touch never)` + '`echo never`',
    };
    const sdk = { name: '@example/sdk', gradlePlugin: { id: 'example.sdk', version: '1.0' }, properties };
    checkSdk(sdk, []);
    // The settings list the Maven folders, which Core looks for in each SDK's installed package.
    const packageDir = path.join(appRoot, 'node_modules', sdk.name);
    fs.mkdirSync(packageDir, { recursive: true });
    fs.writeFileSync(path.join(packageDir, 'package.json'), JSON.stringify({ name: sdk.name }));
    const text = renderIosSettings({ appRoot, iosName: 'Example App', minimumVersion: '16.4', useMavenLocal: false, sdks: [sdk] });
    // Comments, empty lines, and a final line without a newline are accepted.
    fs.writeFileSync(config, '# generated settings\n\nrepeat=first\nrepeat=last\nlokalBuildMode=fromfile\n' + text.trimEnd());
    const callerArgs = ['help', '-Pdemo.sdk=caller first', '--console=plain', '-Pdemo.sdk=caller last', '-PlokalBuildMode=caller'];
    const args = gradleArgs(run(discovery, callerArgs));
    for (const [key, value] of Object.entries(properties)) assert.ok(args.includes(`-P${key}=${value}`), key);
    assert.ok(args.includes(`-PlokalConsumerRoot=${appRoot}`));
    assert.ok(args.includes('-PlokalIosProjectName=Example App'));
    assert.ok(args.includes('-PlokalBuildMode=ios'));
    assert.deepEqual(args.filter((arg) => arg.startsWith('-Prepeat=')), ['-Prepeat=first', '-Prepeat=last']);
    assert.deepEqual(args.filter((arg) => arg.startsWith('-PlokalBuildMode=')), ['-PlokalBuildMode=fromfile', '-PlokalBuildMode=ios', '-PlokalBuildMode=caller']);
    assert.deepEqual(args.slice(-callerArgs.length), callerArgs, 'caller arguments remain last and retain override priority');
    assert.deepEqual(args.slice(0, 3), ['--project-cache-dir', path.join(appRoot, '.lokal-kmp', '.gradle'), `-Pkotlin.project.persistent.dir=${path.join(appRoot, '.lokal-kmp', '.kotlin')}`]);
    assert.equal(fs.existsSync(path.join(appRoot, '.lokal-kmp', 'host', 'never')), false);

    // Regeneration removes SDK settings instead of retaining an old value.
    fs.writeFileSync(config, renderIosSettings({ appRoot, iosName: 'Example App', minimumVersion: '16.4', useMavenLocal: false, sdks: [] }));
    assert.equal(gradleArgs(run(discovery)).some((arg) => arg.startsWith('-Pdemo.sdk=')), false);
  });
}

test('a missing explicit settings file fails before starting Java', (t) => {
  const { run } = fixture(t);
  const result = run('explicit');
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /settings file does not exist/);
  assert.equal(result.stdout, '');
});

for (const invalid of ['missing separator', 'bad key=value', '1invalid=value', 'demo$=value']) {
  test(`malformed settings fail visibly: ${invalid}`, (t) => {
    const { config, run } = fixture(t);
    fs.writeFileSync(config, invalid);
    const result = run('explicit');
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /Lokal:.*(invalid|malformed).*settings/i);
    assert.equal(result.stdout, '');
  });
}
