import fs from 'fs';
import path from 'path';

import { CORE_SDK_VERSION, CORE_SETTINGS_PLUGIN, KMP_HOST_DIR } from './options';
import { type LokalSdk, sdkPackageDir } from './sdks';

/** Where the app keeps its copy of the KMP host, the iOS build's settings and its outputs. It ignores itself in git. */
export const STATE_DIR_NAME = '.lokal-kmp';

/** The app's copy of the KMP host, inside the state folder. */
export const HOST_DIR_NAME = 'host';

/** Where an SDK's npm package keeps its Kotlin for the KMP host's build script, if it has any. */
export const SDK_SCRIPT = path.join('kmp', 'lokal-sdk.gradle.kts');

// The templates' lines that the SDKs' code replaces. Each must be a whole line of its template.
const IMPORTS_MARKER = '// lokal: SDK imports';
const SETTINGS_MARKER = '// lokal: SDK settings';
const SETTINGS_PLUGINS_MARKER = '// lokal: SDK settings plugins';

const IMPORT_LINE = /^\s*import\s/;

/** An SDK, its package folder, and the text of its Kotlin file if it has one. */
export type HostSdk = { sdk: LokalSdk; packageDir: string; script?: string };

// Build output and caches stay out of the copy.
const SKIPPED = new Set(['build', '.gradle', '.kotlin', 'local.properties']);

export function hostDir(appRoot: string): string {
  return path.join(appRoot, STATE_DIR_NAME, HOST_DIR_NAME);
}

/** The text of the SDK's Kotlin file, found through the app's node_modules, or undefined when it has none. */
export function readSdkScript(appRoot: string, sdk: LokalSdk): string | undefined {
  const file = path.join(sdkPackageDir(appRoot, sdk), SDK_SCRIPT);
  return fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : undefined;
}

/**
 * The lines of a settings `plugins { }` block for these SDKs: Core's settings plugin first, then each SDK's, at the
 * versions their packages name. The same lines go into the app's android/settings.gradle and the KMP host's own
 * settings for the iOS build, so both builds have every SDK's jar on the settings classpath.
 */
export function settingsPluginLines(sdks: LokalSdk[]): string[] {
  return [
    `id("${CORE_SETTINGS_PLUGIN}") version "${CORE_SDK_VERSION}"`,
    ...sdks.map(({ gradlePlugin: { id, version } }) => `id("${id}") version "${version}"`),
  ];
}

/** The KMP host's settings script for these SDKs: the template with the settings plugins filled in. */
export function renderHostSettings(template: string, sdks: LokalSdk[]): string {
  return replaceMarker(template, SETTINGS_PLUGINS_MARKER, settingsPluginLines(sdks));
}

/**
 * The KMP host's build script for these SDKs. No SDK plugin is applied here: Core's host plugin finds each SDK's hook
 * from the settings classpath and nests the SDK's block into `lokalSdkHost`. Each SDK's Kotlin file configures that
 * block: the file's imports go to the top, and the rest into its own `run { }`, so two SDKs' names can't clash. The
 * block starts with `sdkPackageDir`, the SDK's package folder, for files the SDK ships next to its Kotlin.
 */
export function renderHostBuildScript(template: string, sdks: HostSdk[]): string {
  const files = sdks.map(({ script }) => (script ?? '').split('\n'));
  // An import the template has already (Core's host extension, say) is not repeated: Kotlin rejects the duplicate.
  const present = new Set(template.split('\n').filter((line) => IMPORT_LINE.test(line)).map((line) => line.trim()));
  const imports = [...new Set(files.flatMap((lines) => lines.filter((line) => IMPORT_LINE.test(line)).map((line) => line.trim())))].filter((line) => !present.has(line));
  const settings = sdks.flatMap(({ sdk, packageDir }, index) => {
    const body = files[index].filter((line) => !IMPORT_LINE.test(line)).join('\n').trim();
    return body ? [`// ${sdk.name}: ${SDK_SCRIPT}`, 'run {', `val sdkPackageDir = file("${kotlinString(packageDir)}")`, body, '}'] : [];
  });
  let text = template;
  text = replaceMarker(text, IMPORTS_MARKER, imports);
  return replaceMarker(text, SETTINGS_MARKER, settings);
}

/**
 * Copies the KMP host into the app, with its settings and build scripts rendered for these SDKs, and gives its folder.
 * A fresh copy each time, so nothing stale stays. Build output and Gradle's caches are kept outside it.
 */
export function writeKmpHost(appRoot: string, sdks: LokalSdk[]): string {
  const stateDir = path.join(appRoot, STATE_DIR_NAME);
  const dir = hostDir(appRoot);
  fs.mkdirSync(stateDir, { recursive: true });
  fs.writeFileSync(path.join(stateDir, '.gitignore'), '*\n');
  fs.rmSync(dir, { recursive: true, force: true });
  fs.cpSync(KMP_HOST_DIR, dir, { recursive: true, filter: (source) => !SKIPPED.has(path.basename(source)) });
  fs.chmodSync(path.join(dir, 'gradlew'), 0o755);
  const settings = path.join(dir, 'settings.gradle.kts');
  fs.writeFileSync(settings, renderHostSettings(fs.readFileSync(settings, 'utf8'), sdks));
  const script = path.join(dir, 'build.gradle.kts');
  const hostSdks = sdks.map((sdk) => ({ sdk, packageDir: sdkPackageDir(appRoot, sdk), script: readSdkScript(appRoot, sdk) }));
  fs.writeFileSync(script, renderHostBuildScript(fs.readFileSync(script, 'utf8'), hostSdks));
  return dir;
}

/** [text] inside a Kotlin string literal. */
function kotlinString(text: string): string {
  return text.replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/\$/g, '\\$');
}

function replaceMarker(text: string, marker: string, lines: string[]): string {
  const lineStart = text.split('\n').findIndex((line) => line.trim() === marker);
  if (lineStart < 0) throw new Error(`withLokalCore: the KMP host template has no "${marker}" line.`);
  const all = text.split('\n');
  const indent = all[lineStart].slice(0, all[lineStart].indexOf('//'));
  all.splice(lineStart, 1, ...lines.map((line) => (line ? indent + line : line)));
  return all.join('\n');
}
