import fs from 'fs';
import path from 'path';

/** Options from app.json. Checked at runtime, so typed as unknown. */
export type LokalCorePluginProps = {
  useMavenLocal?: unknown;
  /**
   * Permissions the app itself asks for whose iOS code is one of Core's optional modules, such as `["microphone"]`.
   * An SDK that needs one adds it itself. Core's host plugin checks the names.
   */
  permissions?: unknown;
  /**
   * What to do when an SDK package uses JS this package doesn't have: "fail" (the default) stops the prebuild, "warn"
   * goes on, which is a dangerous workaround since the app then fails when it runs that code, and "off" doesn't check.
   */
  jsApiCheck?: unknown;
  /**
   * The same for Kotlin: what Core's Gradle plugins do when an SDK's libraries use Core API the app's Core doesn't
   * have. It reaches both builds as `lokal.core.apiCheck`. "warn" is as dangerous here: the app crashes at that code.
   */
  nativeApiCheck?: unknown;
};

type PackageJson = { name: string; version: string; lokalCoreSdk?: { nativeVersion?: unknown } };

// Compiled to plugin/build, at the same depth as plugin/src.
export const pkg: PackageJson = JSON.parse(
  fs.readFileSync(path.join(__dirname, '..', '..', 'package.json'), 'utf8'),
);

/** The Core SDK version this package builds against: its runtime and its Gradle plugins. */
export const CORE_SDK_VERSION = requireCoreSdkVersion(pkg);

/** The app's one Kotlin project, shipped inside this package. */
export const KMP_HOST_DIR = path.resolve(__dirname, '..', '..', 'kmp-host');

export function requireCoreSdkVersion(packageJson: PackageJson | undefined): string {
  const version = packageJson?.lokalCoreSdk?.nativeVersion;
  if (typeof version !== 'string' || !version.trim()) {
    throw new Error('withLokalCore: package.json must declare lokalCoreSdk.nativeVersion.');
  }
  return version.trim();
}

export function readUseMavenLocal(value: unknown): boolean {
  if (value === undefined) return false;
  if (typeof value !== 'boolean') {
    throw new Error('withLokalCore: useMavenLocal must be true or false.');
  }
  return value;
}

export type ApiCheckMode = 'fail' | 'warn' | 'off';

/** `jsApiCheck` or `nativeApiCheck`, by its [name] in app.json. */
export function readApiCheck(value: unknown, name: string): ApiCheckMode {
  if (value === undefined) return 'fail';
  if (value !== 'fail' && value !== 'warn' && value !== 'off') {
    throw new Error(`withLokalCore: ${name} must be "fail", "warn" or "off".`);
  }
  return value;
}

export const readJsApiCheck = (value: unknown): ApiCheckMode => readApiCheck(value, 'jsApiCheck');

/** The Gradle property Core's host plugins read (usage-check's API_CHECK_PROPERTY). */
export const NATIVE_API_CHECK_PROPERTY = 'lokal.core.apiCheck';

/** Tells Core's Gradle plugins the setting above came from app.json, so their messages name it there. */
export const API_CHECK_FROM_APP_JSON_PROPERTY = 'lokalApiCheckFromAppJson';

/** app.json's `permissions`, by name in capitals and once each: the KMP host's `lokalCorePermissions`. */
export function readPermissions(value: unknown): string[] {
  if (value === undefined) return [];
  if (!Array.isArray(value) || value.some((name) => typeof name !== 'string' || !/^[A-Za-z_]+$/.test(name))) {
    throw new Error('withLokalCore: permissions must be a list of names, such as ["microphone"].');
  }
  return [...new Set(value.map((name: string) => name.toUpperCase()))];
}

/** Core's settings plugin: the first line of every host's settings `plugins { }` block. */
export const CORE_SETTINGS_PLUGIN = 'com.lokalapps.sdk.core.settings';

/** Core's Android host plugin, applied on the app module when an SDK has Android host contributors. */
export const CORE_HOST_ANDROID_PLUGIN = 'com.lokalapps.sdk.core.host-android';
