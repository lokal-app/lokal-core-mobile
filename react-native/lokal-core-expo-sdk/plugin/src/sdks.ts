import type { ExpoConfig } from 'expo/config';
import type { ConfigPlugin } from 'expo/config-plugins';
import fs from 'fs';
import path from 'path';

import { pkg } from './options';

/** A Lokal SDK added to the app's one Kotlin project. Its own Expo config plugin passes this to `withLokalSdk`. */
export type LokalSdk = {
  /**
   * The SDK's npm package name. Core finds the package from the app by this name: it reads the package's
   * `kmp/lokal-sdk.gradle.kts` if it has one (Kotlin that sets the SDK's block in the KMP host's build script), and
   * adds the package's `maven/` folder, if it ships one, to the builds' repositories.
   */
  name: string;
  /**
   * The SDK's Gradle Settings plugin: the one line a host names for the SDK. Core writes it, at this version, into
   * the app's `android/settings.gradle` and into the KMP host's settings for the iOS build. Naming it puts the SDK's
   * jar on the settings classpath, where Core's Gradle plugins find the SDK's hooks through `ServiceLoader`. It is
   * never applied to a project.
   */
  gradlePlugin: { id: string; version: string };
  /**
   * Gradle properties for the SDK's Kotlin file to read: values from app.json, such as
   * `{ lokalCallingProviders: 'acme' }`. One line each. Core writes them for both platforms' builds.
   */
  properties?: Record<string, string>;
};

/** The Gradle properties Core writes itself. An SDK can't set them. */
export const CORE_PROPERTIES = [
  'lokalCoreVersion',
  'lokalUseMavenLocal',
  'lokalMavenRepositories',
  'lokalBuildMode',
  'lokalConsumerRoot',
  'lokalIosProjectName',
  'lokalIosMinimumVersion',
  'lokalCorePermissions',
  'lokal.core.apiCheck',
  'lokalApiCheckFromAppJson',
];

/** The folder inside an SDK's npm package that holds its Maven artifacts, when it ships them. */
export const SDK_MAVEN_DIR = 'maven';

const PLUGIN_ID = /^[A-Za-z][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+)+$/;
const VERSION = /^[A-Za-z0-9._+-]+$/;
const PROPERTY_KEY = /^[A-Za-z][A-Za-z0-9_.-]*$/;

type LokalInternal = { lokalSdks?: LokalSdk[]; pluginHistory?: Record<string, unknown> };

/**
 * Adds an SDK to the app's one Kotlin project. An SDK's config plugin calls this.
 * `@lokal-app/react-native-core` must come before the SDK in app.json's plugins.
 */
export const withLokalSdk: ConfigPlugin<LokalSdk> = (config, sdk) => {
  const internal = (config._internal ?? {}) as LokalInternal;
  if (!internal.pluginHistory?.[pkg.name]) {
    throw new Error(`${sdk.name}: add "${pkg.name}" before "${sdk.name}" in app.json's plugins.`);
  }
  const sdks = internal.lokalSdks ?? [];
  checkSdk(sdk, sdks);
  config._internal = { ...config._internal, lokalSdks: [...sdks, sdk] };
  return config;
};

/** The SDKs added so far, in the order their plugins ran. */
export function readSdks(config: Pick<ExpoConfig, '_internal'>): LokalSdk[] {
  return ((config._internal ?? {}) as LokalInternal).lokalSdks ?? [];
}

/** The folder of the SDK's npm package, found through the app's node_modules. */
export function sdkPackageDir(appRoot: string, sdk: LokalSdk): string {
  let packageJson: string;
  try {
    packageJson = require.resolve(`${sdk.name}/package.json`, { paths: [appRoot] });
  } catch {
    throw new Error(`withLokalCore: can't find the package ${sdk.name} from ${appRoot}.`);
  }
  return path.dirname(packageJson);
}

/**
 * Every Maven folder the app's Kotlin builds read: each SDK package's `maven/` where it ships one, in the order their
 * plugins ran. Core ships none: it comes from Lokal's Maven repository. They reach Gradle as one comma-separated property, so a
 * path can't hold a comma.
 */
export function mavenRepositories(appRoot: string, sdks: LokalSdk[]): string[] {
  const folders = sdks.flatMap((sdk) => {
    const folder = path.join(sdkPackageDir(appRoot, sdk), SDK_MAVEN_DIR);
    return fs.existsSync(folder) ? [folder] : [];
  });
  for (const folder of folders) {
    if (/[\r\n,]/.test(folder)) throw new Error(`withLokalCore: the Maven folder ${folder} must not hold a comma or a line break.`);
  }
  return folders;
}

/** Every SDK's Gradle properties, in one list. */
export function sdkProperties(sdks: LokalSdk[]): [string, string][] {
  return sdks.flatMap((sdk) => Object.entries(sdk.properties ?? {}));
}

/**
 * [value] as a value in android/gradle.properties, which Gradle reads back as [value]. Java's properties format treats
 * a backslash as an escape, drops leading spaces, and may be read as ISO-8859-1, so those and every non-ASCII character
 * are escaped. Not for the iOS settings file: Core's gradlew passes its lines on literally.
 */
export function propertyValue(value: string): string {
  return value
    .replace(/\\/g, '\\\\')
    .replace(/^[ \t\f]/, (space) => `\\${space}`)
    .replace(/[^\x20-\x7e]/g, (char) => `\\u${char.charCodeAt(0).toString(16).padStart(4, '0')}`);
}

export function checkSdk(sdk: LokalSdk, added: LokalSdk[]): void {
  const fail = (why: string) => {
    throw new Error(`withLokalSdk (${sdk.name || 'unnamed SDK'}): ${why}`);
  };
  if (!sdk.name?.trim()) fail('name is empty.');
  if (!PLUGIN_ID.test(sdk.gradlePlugin?.id ?? '')) fail(`"${sdk.gradlePlugin?.id}" is not a Gradle plugin ID.`);
  if (!VERSION.test(sdk.gradlePlugin?.version ?? '')) fail(`"${sdk.gradlePlugin?.version}" is not a version.`);
  if (added.some((other) => other.name === sdk.name)) fail('it was added twice.');
  if (added.some((other) => other.gradlePlugin.id === sdk.gradlePlugin.id)) {
    fail(`another SDK already adds the Gradle plugin ${sdk.gradlePlugin.id}.`);
  }
  const taken = new Set(sdkProperties(added).map(([key]) => key));
  for (const [key, value] of Object.entries(sdk.properties ?? {})) {
    if (!PROPERTY_KEY.test(key)) fail(`properties: "${key}" is not a Gradle property name.`);
    if (CORE_PROPERTIES.includes(key)) fail(`properties: "${key}" belongs to ${pkg.name}.`);
    if (taken.has(key)) fail(`properties: another SDK already sets "${key}".`);
    if (typeof value !== 'string' || /[\r\n]/.test(value)) fail(`properties: "${key}" must be one line of text.`);
  }
}
