const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');

const { dump } = require('./js-api');

test('the dump lists each exported value with its members, hides what is private or internal, and names types only', (t) => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'js-api-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const write = (file, text) => {
    fs.mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
    fs.writeFileSync(path.join(root, file), text);
  };
  write('build/index.d.ts', `
    export type Level = 'debug' | 'info';
    export declare class Logger {
        /** @internal */
        readonly handle: string;
        private constructor();
        static create(): Logger;
        log(level: Level, message: string): void;
        private secret;
    }
    export declare class Cache<T> {
        get(id: string): T | undefined;
    }
    export declare function toText(value: unknown): string;
    export declare const Core: {
        setLogger(logger: Logger | null): void;
    };
  `);
  write('plugin/build/index.d.ts', `
    export { type Sdk, withSdk } from './sdks';
  `);
  write('plugin/build/sdks.d.ts', `
    export type Sdk = { name: string };
    export declare const withSdk: (config: object, sdk: Sdk) => object;
  `);
  assert.deepEqual(dump(root).split('\n').filter((line) => line && !line.startsWith('//')), [
    'core class Cache<T>',
    'core class Logger',
    'core const Core',
    'core constructor Cache<T>()',
    'core function toText(value: unknown): string',
    'core member Cache.get(id: string): T | undefined',
    'core member Core.setLogger(logger: Logger | null): void',
    'core member Logger.log(level: Level, message: string): void',
    'core static Logger.create(): Logger',
    'core type Level',
    'plugin const withSdk(config: object, sdk: Sdk): object',
    'plugin type Sdk',
  ]);
});
