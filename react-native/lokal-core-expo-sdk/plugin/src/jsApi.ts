import fs from 'fs';
import path from 'path';

import { pkg } from './options';

// The JS side of Core's API check. An SDK package ships compiled JS, so a name it imports from this package that this
// package doesn't have isn't an error anywhere until the app runs that line. The Gradle checks don't see it: they read
// Kotlin libraries. So Core's config plugin reads each SDK package's JS for what it imports from this package, and
// looks each name up in this package's API (api/react-native-core.api, which scripts/js-api.js writes).

/** What `jsApiCheck` in the plugin's options does with a report: stop, go on with a warning, or not check. */
export type JsApiCheckMode = 'fail' | 'warn' | 'off';

/** This package's API file, shipped in the package. */
export const JS_API_FILE = path.resolve(__dirname, '..', '..', 'api', 'react-native-core.api');

/** The package's entry points, by the import an SDK package writes. */
const ENTRIES: Record<string, string> = {
  '': 'core',
  '/plugin/build': 'plugin',
  '/plugin/build/index': 'plugin',
  '/plugin/build/index.js': 'plugin',
};

/** Folders of an SDK package that hold no JS the app runs. */
const SKIPPED_FOLDERS = new Set(['node_modules', 'android', 'ios', 'maven', 'kmp', 'scripts', 'test', 'tests', '__tests__', 'test-build', 'src']);

/** Properties every function and class has, which `Name.x` may read without `x` being part of the API. */
const BUILT_IN_PROPERTIES = new Set(['name', 'length', 'prototype', 'bind', 'call', 'apply', 'toString', 'constructor']);

export type JsApi = {
  /** Everything exported, as `<entry>:<name>`. */
  names: Set<string>;
  /** What can be read off an exported object or class itself, as `<entry>:<Owner>.<member>`. */
  members: Set<string>;
  /** The exported objects and classes, as `<entry>:<name>`: only their members are checked. */
  owners: Set<string>;
};

/** A name an SDK package's JS takes from this package. [member] is set for `Name.member`. */
export type JsUse = { entry: string; name: string; member?: string };

/** A use this package can't satisfy. */
export type MissingJs = { sdk: string; version: string; file: string; use: JsUse };

/** Reads an API file: one `<entry> <kind> <name><signature>` per line. */
export function parseJsApi(text: string): JsApi {
  const api: JsApi = { names: new Set(), members: new Set(), owners: new Set() };
  // A class's instance members are reached through an instance, which a scan of the JS can't follow.
  const instanceOwners = new Set<string>();
  for (const line of text.split('\n')) {
    const match = /^(\w+) (\w+) ([\w$.]+)/.exec(line);
    if (!match) continue;
    const [, entry, kind, name] = match;
    // What a type holds, its fields and values, isn't a name JS can import, and neither is a name the package keeps
    // to itself for another's type: the release check reads those lines.
    if (kind === 'field' || kind === 'value' || kind === 'alias') continue;
    if (kind === 'member' || kind === 'static') {
      const owner = `${entry}:${name.slice(0, name.lastIndexOf('.'))}`;
      if (kind === 'static' || !instanceOwners.has(owner)) api.members.add(`${entry}:${name}`);
    } else if (kind !== 'constructor') {
      api.names.add(`${entry}:${name}`);
      if (kind === 'class') instanceOwners.add(`${entry}:${name}`);
      if (kind === 'class' || (kind === 'const' && line.trim() === `${entry} const ${name}`)) api.owners.add(`${entry}:${name}`);
    }
  }
  return api;
}

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** What [source], one compiled JS file, takes from this package: by `import`, by `export … from`, or by `require`. */
export function scanJsUses(source: string, packageName: string = pkg.name): JsUse[] {
  // Comments can hold example imports. A `//` after a colon is a URL, not a comment.
  const code = source.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[\s;{}(),])\/\/.*$/gm, '$1');
  const specifier = `['"]${escape(packageName)}((?:/[\\w./-]+)?)['"]`;
  const uses: JsUse[] = [];
  /** A name bound in this file: the export it stands for, or the whole entry for a namespace. */
  const bindings: { local: string; entry: string; name?: string }[] = [];

  const entryOf = (subpath: string): string | undefined => ENTRIES[subpath];
  const named = (entry: string, list: string, separator: RegExp) => {
    for (const item of list.split(',').map((part) => part.trim()).filter(Boolean)) {
      if (/^type\s/.test(item)) continue;
      const [name, local = name] = item.split(separator).map((part) => part.trim());
      if (name === 'default') continue;
      uses.push({ entry, name });
      bindings.push({ local, entry, name });
    }
  };

  for (const match of code.matchAll(new RegExp(`\\bimport\\s+([^'";]+?)\\s+from\\s*${specifier}`, 'g'))) {
    const entry = entryOf(match[2]);
    const clause = match[1].trim();
    if (!entry || /^type\s/.test(clause)) continue;
    const namespace = /\*\s+as\s+([\w$]+)/.exec(clause);
    if (namespace) bindings.push({ local: namespace[1], entry });
    const braces = /\{([^}]*)\}/.exec(clause);
    if (braces) named(entry, braces[1], /\s+as\s+/);
  }
  for (const match of code.matchAll(new RegExp(`\\bexport\\s*\\{([^}]*)\\}\\s*from\\s*${specifier}`, 'g'))) {
    const entry = entryOf(match[2]);
    if (entry) named(entry, match[1].split(',').map((item) => item.split(/\s+as\s+/)[0]).join(','), /\s+as\s+/);
  }
  const required = `(?:__importStar\\(|__importDefault\\()?\\s*require\\(\\s*${specifier}\\s*\\)`;
  for (const match of code.matchAll(new RegExp(`\\b(?:const|let|var)\\s+(\\{[^}]*\\}|[\\w$]+)\\s*=\\s*${required}`, 'g'))) {
    const entry = entryOf(match[2]);
    if (!entry) continue;
    if (match[1].startsWith('{')) named(entry, match[1].slice(1, -1), /\s*:\s*/);
    else bindings.push({ local: match[1], entry });
  }
  for (const match of code.matchAll(new RegExp(`require\\(\\s*${specifier}\\s*\\)\\.([\\w$]+)`, 'g'))) {
    const entry = entryOf(match[1]);
    if (entry) uses.push({ entry, name: match[2] });
  }

  for (const { local, entry, name } of bindings) {
    for (const match of code.matchAll(new RegExp(`(?<![\\w$.])${escape(local)}\\.([\\w$]+)`, 'g'))) {
      if (name === undefined) {
        if (match[1] !== 'default' && match[1] !== '__esModule') uses.push({ entry, name: match[1] });
      } else if (!BUILT_IN_PROPERTIES.has(match[1])) {
        uses.push({ entry, name, member: match[1] });
      }
    }
  }
  const seen = new Set<string>();
  return uses.filter((use) => {
    const key = `${use.entry}:${use.name}.${use.member ?? ''}`;
    return !seen.has(key) && seen.add(key);
  });
}

/** Whether this package has what [use] names. A member is checked only on an object or a class the API lists by member. */
export function hasJs(api: JsApi, use: JsUse): boolean {
  const key = `${use.entry}:${use.name}`;
  if (!api.names.has(key)) return false;
  return use.member === undefined || !api.owners.has(key) || api.members.has(`${key}.${use.member}`);
}

type PackageJson = { name?: string; version?: string; peerDependencies?: Record<string, string>; dependencies?: Record<string, string>; devDependencies?: Record<string, string>; optionalDependencies?: Record<string, string> };

/**
 * The app's packages built on this one: its dependencies that name this package as a peer or a dependency. They're
 * found from the app's package.json, not from the SDKs' own config plugins, so that an SDK package's plugin is checked
 * before it runs: a plugin that calls a function this package lost would otherwise stop the prebuild with a bare
 * TypeError.
 */
export function sdkPackages(appRoot: string, packageName: string = pkg.name): { name: string; version: string; dir: string }[] {
  const app = readJson(path.join(appRoot, 'package.json'));
  const names = Object.keys({ ...app?.dependencies, ...app?.devDependencies, ...app?.optionalDependencies });
  return names.flatMap((name) => {
    if (name === packageName) return [];
    let file: string;
    try {
      file = require.resolve(`${name}/package.json`, { paths: [appRoot] });
    } catch {
      return []; // not installed, or it doesn't let its package.json be read: not one of ours
    }
    const json = readJson(file);
    const usesCore = json?.peerDependencies?.[packageName] !== undefined || json?.dependencies?.[packageName] !== undefined;
    return usesCore ? [{ name, version: json?.version ?? '', dir: path.dirname(file) }] : [];
  });
}

function readJson(file: string): PackageJson | undefined {
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8')) as PackageJson;
  } catch {
    return undefined;
  }
}

/** The JS files of an SDK package that the app or its prebuild runs. */
export function packageJsFiles(dir: string): string[] {
  const files: string[] = [];
  const walk = (folder: string) => {
    for (const entry of fs.readdirSync(folder, { withFileTypes: true })) {
      const file = path.join(folder, entry.name);
      if (entry.isDirectory()) {
        if (!SKIPPED_FOLDERS.has(entry.name) && !entry.name.startsWith('.')) walk(file);
      } else if (/\.(js|mjs|cjs)$/.test(entry.name) && !/\.test\.(js|mjs|cjs)$/.test(entry.name)) {
        files.push(file);
      }
    }
  };
  walk(dir);
  return files.sort();
}

/** What the app's SDK packages take from this package that [api] doesn't have. */
export function missingJs(appRoot: string, api: JsApi, packageName: string = pkg.name): MissingJs[] {
  return sdkPackages(appRoot, packageName).flatMap((sdk) =>
    packageJsFiles(sdk.dir).flatMap((file) =>
      scanJsUses(fs.readFileSync(file, 'utf8'), packageName)
        .filter((use) => !hasJs(api, use))
        .map((use) => ({ sdk: sdk.name, version: sdk.version, file: path.relative(sdk.dir, file), use })),
    ),
  );
}

const importOf = (entry: string, packageName: string) => (entry === 'plugin' ? `${packageName}/plugin/build` : packageName);

export function missingJsMessage(missing: MissingJs[], packageName: string = pkg.name, version: string = pkg.version): string {
  const bySdk = new Map<string, MissingJs[]>();
  for (const item of missing) bySdk.set(`${item.sdk} ${item.version}`.trim(), [...(bySdk.get(`${item.sdk} ${item.version}`.trim()) ?? []), item]);
  const lines = [`Lokal SDK packages in this app use JS that ${packageName} ${version} doesn't have:`];
  for (const [sdk, items] of bySdk) {
    lines.push(`- ${sdk} uses`);
    for (const { use, file } of items) {
      lines.push(`    ${use.member ? `${use.name}.${use.member}` : use.name}, from ${importOf(use.entry, packageName)}   (in ${file})`);
    }
  }
  lines.push(
    `The app would fail when it runs that code. Use a ${packageName} that has these, or releases of the SDK packages built for ${version}.`,
  );
  return lines.join('\n');
}

/** [message], a failure of this check, with how to go on anyway, named for what it is. */
export function withWayOut(message: string, packageName: string = pkg.name): string {
  return (
    `${message}\n\n☠️  DANGEROUS WORKAROUND: "jsApiCheck": "warn" in ${packageName}'s options in app.json builds the app anyway, and ` +
    `it WILL CRASH for users when it reaches the code above.\n    Only set it if you are sure this report is wrong, and tell the Lokal Core team.`
  );
}

// The Gradle check's warning (CoreUsageCheck.kt), in the same words and art.
const SKULL = [
  '     ______',
  '  .-"      "-.',
  ' /            \\',
  '|              |',
  '|,  .-.  .-.  ,|',
  '| )(__/  \\__)( |',
  '|/     /\\     \\|',
  '(_     ^^     _)',
  ' \\__|IIIIII|__/',
  '  | \\IIIIII/ |',
  '  \\          /',
  '   `--------`',
];
const DANGER_BANNER = [
  ' ____    _    _   _  ____ _____ ____',
  '|  _ \\  / \\  | \\ | |/ ___| ____|  _ \\',
  '| | | |/ _ \\ |  \\| | |  _|  _| | |_) |',
  '| |_| / ___ \\| |\\  | |_| | |___|  _ <',
  '|____/_/   \\_\\_| \\_|\\____|_____|_| \\_\\',
];

/** [message] as it's logged when the app has the workaround set and the prebuild goes on. */
export function dangerousWarning(message: string): string {
  const beside = ['', '', ...DANGER_BANNER, '', 'THIS APP WILL CRASH', '"jsApiCheck": "warn" is a dangerous workaround'];
  const art = SKULL.map((skull, line) => (skull.padEnd(20) + (beside[line] ?? '')).trimEnd());
  return (
    `${art.join('\n')}\n\n"jsApiCheck": "warn" is set, so the prebuild goes on with a known problem in it.\n\n${message}\n\n` +
    `Do not ship this build. Remove "jsApiCheck": "warn" from app.json once ${pkg.name} or the SDK package is fixed.`
  );
}

/**
 * Checks the app's SDK packages against this package's JS API, as [mode] says. Runs when Core's config plugin does,
 * which is before any SDK package's plugin.
 */
export function checkSdkPackagesJs(appRoot: string, mode: JsApiCheckMode, warn: (message: string) => void = console.warn): void {
  if (mode === 'off') return;
  if (!fs.existsSync(JS_API_FILE)) throw new Error(`withLokalCore: ${JS_API_FILE} is missing from ${pkg.name}. Reinstall the package.`);
  const missing = missingJs(appRoot, parseJsApi(fs.readFileSync(JS_API_FILE, 'utf8')));
  if (missing.length === 0) return;
  const message = missingJsMessage(missing);
  if (mode === 'fail') throw new Error(withWayOut(message));
  // One Expo command reads the config several times; the warning is long enough to show once.
  const shown = ((process as { lokalJsApiWarnings?: Set<string> }).lokalJsApiWarnings ??= new Set());
  if (shown.has(message)) return;
  shown.add(message);
  warn(dangerousWarning(message));
}
