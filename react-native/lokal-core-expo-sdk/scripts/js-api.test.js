const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');

const { dump } = require('./js-api');

test('the dump lists each exported value with its members, hides what is private or internal, and records each type exactly or whole', (t) => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'js-api-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const write = (file, text) => {
    fs.mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
    fs.writeFileSync(path.join(root, file), text);
  };
  write('build/index.d.ts', `
    export type Level = 'debug' | 'info';
    export type Only<T = string> = 'one';
    export declare enum Colour { Red = "RED", Blue = "BLUE" }
    export type Line = {
        /** A comment isn't API. */
        tag: string | null;
        level: Level;
        note?: string;
        stop(): void;
    };
    export type ErrorLine = Line & { error: { message: string } | null };
    export interface Listener { remove(): void }
    export type Answerer<P extends object = object> = (payload: P) => Promise<Record<string, unknown> | null>;
    export type Step<P extends Level> = P extends 'debug'
        ? { level: P }
        : never;
    export type Names = string[];
    export type Spaced = (text: 'a  b') => void;
    export type Box<T = string> = { value: T };
    export interface Callable<T> { (payload: T): void; [key: string]: unknown }
    export interface Handler extends Callable<string> {}
    export interface Failure extends Error { code: number }
    export type Fixed = { readonly id: string; name: string; send: { (): void; retries: number }; stop?(): void };
    export type Frozen = Readonly<{ id: string }>;
    export interface Getter { get only(): string }
    export interface Options {}
    export type Copy<T> = { [K in keyof T]: T[K] };
    export type MaybeLevel = Level | null;
    export type Extras = Record<string, string>;
    export declare const Mode: { readonly fast: 'fast' };
    export type Mode = 'fast' | 'slow';
    export type Traced = {
        /** @internal */
        trace: string;
        tag: string;
    };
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
    // Kept to the file by the "export {}" below, as tsc writes it: only another name for Error.
    type Problem = Error;
    export declare function report(problem: Problem): void;
    export {};
  `);
  write('plugin/build/index.d.ts', `
    export { type Sdk, withSdk } from './sdks';
  `);
  write('plugin/build/sdks.d.ts', `
    export type Sdk = { name: string };
    export declare const withSdk: (config: object, sdk: Sdk) => object;
  `);
  assert.deepEqual(dump(root).split('\n').filter((line) => line && !line.startsWith('//')), [
    'core alias Problem = Error',
    'core class Cache<T>',
    'core class Logger',
    'core const Core',
    'core const Mode',
    'core constructor Cache<T>()',
    'core field Box.value: T',
    'core field ErrorLine.error: { message: string; } | null',
    'core field ErrorLine.level: Level',
    'core field ErrorLine.note?: string',
    'core field ErrorLine.stop(): void',
    'core field ErrorLine.tag: string | null',
    'core field Fixed.name: string',
    'core field Fixed.send: { (): void; retries: number; }',
    'core field Fixed.stop?(): void',
    'core field Line.level: Level',
    'core field Line.note?: string',
    'core field Line.stop(): void',
    'core field Line.tag: string | null',
    'core field Listener.remove(): void',
    'core field Traced.tag: string',
    'core field readonly Fixed.id: string',
    'core function report(problem: Problem): void',
    'core function toText(value: unknown): string',
    'core member Cache.get(id: string): T | undefined',
    'core member Core.setLogger(logger: Logger | null): void',
    'core member Logger.log(level: Level, message: string): void',
    'core member Mode.fast: "fast"',
    'core static Logger.create(): Logger',
    'core type Answerer<P extends object = object> = (payload: P) => Promise<Record<string, unknown> | null>',
    'core type Box<T = string>',
    'core type Callable<T> = interface { (payload: T): void; [key: string]: unknown; }',
    'core type Colour',
    'core type Copy<T> = { [K in keyof T]: T[K]; }',
    'core type ErrorLine',
    'core type Extras = Record<string, string>',
    'core type Failure = interface extends Error { code: number; }',
    'core type Fixed',
    'core type Frozen = Readonly<{ id: string; }>',
    'core type Getter = interface { get only(): string; }',
    'core type Handler = interface extends Callable<string> {}',
    'core type Level',
    'core type Line',
    'core type Listener',
    'core type MaybeLevel',
    'core type Mode',
    'core type Names = string[]',
    'core type Only<T = string>',
    'core type Options',
    "core type Spaced = (text: 'a  b') => void",
    "core type Step<P extends Level> = P extends 'debug' ? { level: P; } : never",
    'core type Traced',
    'core value Colour Blue = "BLUE"',
    'core value Colour Red = "RED"',
    'core value Level "debug"',
    'core value Level "info"',
    'core value MaybeLevel "debug"',
    'core value MaybeLevel "info"',
    'core value MaybeLevel null',
    'core value Mode "fast"',
    'core value Mode "slow"',
    'core value Only "one"',
    'plugin const withSdk(config: object, sdk: Sdk): object',
    'plugin field Sdk.name: string',
    'plugin type Sdk',
  ]);
});

test('the dump refuses a type the API names and the package keeps to itself', (t) => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'js-api-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  const write = (file, text) => {
    fs.mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
    fs.writeFileSync(path.join(root, file), text);
  };
  // A change inside Detail would be in no line: Event's field only names it.
  write('build/index.d.ts', `
    type Detail = { code: number };
    export type Event = { detail: Detail };
    export {};
  `);
  write('plugin/build/index.d.ts', 'export {};');
  assert.throws(() => dump(root), /core: Event uses Detail\n[^]*Export each from its entry point/);
});
