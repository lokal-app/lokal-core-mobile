import {
  AndroidConfig,
  CodeGenerator,
  type ConfigPlugin,
  withAppBuildGradle,
  withDangerousMod,
  withGradleProperties,
  withProjectBuildGradle,
  withSettingsGradle,
} from 'expo/config-plugins';
import path from 'path';

import { hostDir, settingsPluginLines, writeKmpHost } from '../host';
import { API_CHECK_FROM_APP_JSON_PROPERTY, type ApiCheckMode, CORE_HOST_ANDROID_PLUGIN, CORE_SDK_VERSION, NATIVE_API_CHECK_PROPERTY } from '../options';
import { type LokalSdk, mavenRepositories, propertyValue, readSdks, sdkProperties } from '../sdks';

const { mergeContents, removeContents } = CodeGenerator;

type PropertiesItem = AndroidConfig.Properties.PropertiesItem;

/** The Gradle project name of the KMP host inside the app's build. */
export const HOST_PROJECT_NAME = 'lokal-kmp';

/**
 * On Android, the app's own Gradle build includes the KMP host as a project: the app's copy, with each SDK's code.
 * The app's Kotlin and Android plugins build it. The app's settings name Core's settings plugin and each SDK's, which
 * puts the SDKs' jars on the settings classpath, where Core's plugins find their hooks.
 */
export const withAndroidKmpHost: ConfigPlugin<{ useMavenLocal: boolean; permissions: string[]; nativeApiCheck?: ApiCheckMode }> = (config, { useMavenLocal, permissions, nativeApiCheck }) => {
  config = withDangerousMod(config, [
    'android',
    async (config) => {
      // Mods run after every plugin, so every SDK has added itself by now.
      writeKmpHost(config.modRequest.projectRoot, readSdks(config));
      return config;
    },
  ]);
  config = withSettingsGradle(config, (config) => {
    assertGroovy(config.modResults, 'android/settings.gradle');
    const sdks = readSdks(config);
    const hostPath = path
      .relative(config.modRequest.platformProjectRoot, hostDir(config.modRequest.projectRoot))
      .split(path.sep)
      .join('/');
    let contents = configureSettings(config.modResults.contents, hostPath);
    contents = configurePluginRepositories(contents, mavenRepositories(config.modRequest.projectRoot, sdks), useMavenLocal);
    contents = configureSettingsPlugins(contents, sdks);
    config.modResults.contents = configureRepositoryForwarding(contents);
    return config;
  });
  config = withProjectBuildGradle(config, (config) => {
    assertGroovy(config.modResults, 'android/build.gradle');
    const folders = mavenRepositories(config.modRequest.projectRoot, readSdks(config));
    const contents = configureProjectRepositories(config.modResults.contents, useMavenLocal, folders);
    config.modResults.contents = configureBuildscriptClasspath(contents, useMavenLocal, folders);
    return config;
  });
  config = withAppBuildGradle(config, (config) => {
    assertGroovy(config.modResults, 'android/app/build.gradle');
    config.modResults.contents = configureAppBuildGradle(config.modResults.contents);
    return config;
  });
  config = withGradleProperties(config, (config) => {
    const sdks = readSdks(config);
    config.modResults = configureGradleProperties(config.modResults, useMavenLocal, sdks, mavenRepositories(config.modRequest.projectRoot, sdks), permissions, nativeApiCheck);
    return config;
  });
  return config;
};

export function configureSettings(contents: string, hostPath: string): string {
  return mergeContents({
    tag: 'lokal-kmp-project',
    src: contents,
    newSrc: [
      `include ':${HOST_PROJECT_NAME}'`,
      `project(':${HOST_PROJECT_NAME}').projectDir = file('${hostPath}')`,
    ].join('\n'),
    anchor: /include\s+['"]:app['"]/,
    offset: 1,
    comment: '//',
  }).contents;
}

/**
 * Maven Local, for SDK builds published on this computer, answering only for Lokal's own groups. A bare mavenLocal()
 * would let anything else in ~/.m2, left there by any project, stand in for the real library. Groovy, as Expo's
 * template is.
 */
export const MAVEN_LOCAL = "mavenLocal { content { includeGroupByRegex 'com\\\\.lokalapps(\\\\..*)?' } }";

/**
 * Lokal's Maven repository, where Core and the Lokal SDKs are published. It comes after the Maven folders and Maven
 * Local, so a build of an SDK on this computer is used before the published one. Groovy, as Expo's template is.
 */
export const LOKAL_MAVEN =
  "maven { url = uri('https://maven.getlokalapp.com') }";

/**
 * The app's plugin repositories: the Lokal SDKs' Maven folders, Maven Local when asked, Lokal's Maven repository, and
 * the usual public ones. Expo's template leaves pluginManagement with Gradle's default (the plugin portal only), and
 * the settings plugins Core names come from Lokal's repository and need their Kotlin dependencies from Maven Central.
 */
export function configurePluginRepositories(contents: string, folders: string[], useMavenLocal: boolean): string {
  const lines = [
    ...folders.map((folder) => `    ${mavenFolder(folder)}`),
    ...(useMavenLocal ? [`    ${MAVEN_LOCAL}`] : []),
    `    ${LOKAL_MAVEN}`,
    '    gradlePluginPortal()',
    '    google()',
    '    mavenCentral()',
  ];
  const withoutOld = removeContents({ src: contents, tag: 'lokal-kmp-plugin-repositories' }).contents;
  return mergeContents({
    tag: 'lokal-kmp-plugin-repositories',
    src: withoutOld,
    newSrc: ['  repositories {', ...lines, '  }'].join('\n'),
    anchor: /^pluginManagement\s*\{/m,
    offset: 1,
    comment: '//',
  }).contents;
}

/**
 * Core's settings plugin and each SDK's, at the top of the settings `plugins { }` block. That block is where a host
 * names the Lokal SDKs it uses: it puts their jars on the settings classpath, and nothing else about them is written
 * into the app's Gradle files.
 */
export function configureSettingsPlugins(contents: string, sdks: LokalSdk[]): string {
  const withoutOld = removeContents({ src: contents, tag: 'lokal-kmp-settings-plugins' }).contents;
  if (!/^plugins\s*\{/m.test(withoutOld)) {
    throw new Error('withLokalCore: android/settings.gradle has no plugins { } block to name the Lokal SDKs in.');
  }
  return mergeContents({
    tag: 'lokal-kmp-settings-plugins',
    src: withoutOld,
    newSrc: settingsPluginLines(sdks).map((line) => `  ${line}`).join('\n'),
    anchor: /^plugins\s*\{/m,
    offset: 1,
    comment: '//',
  }).contents;
}

/**
 * React Native's template declares repositories per project, which makes Gradle ignore the ones a settings plugin
 * adds to dependencyResolutionManagement. This forwards them to every project, so a repository an SDK's settings
 * contributor adds (a payment gateway's, for Payment) reaches the app module without this package knowing which one it is.
 */
export function configureRepositoryForwarding(contents: string): string {
  return mergeContents({
    tag: 'lokal-kmp-repository-forwarding',
    src: contents,
    newSrc: [
      'dependencyResolutionManagement.repositories',
      '  .withType(org.gradle.api.artifacts.repositories.MavenArtifactRepository)',
      '  .all { sdkRepository ->',
      '    gradle.beforeProject { targetProject ->',
      '      targetProject.repositories.maven { url = sdkRepository.url }',
      '    }',
      '  }',
    ].join('\n'),
    anchor: /^extensions\.configure\(com\.facebook\.react\.ReactSettingsExtension\)/m,
    offset: 0,
    comment: '//',
  }).contents;
}

/**
 * Adds to every project's repositories the Lokal SDKs' Maven folders, then Maven Local when asked, for SDK builds
 * published on this computer, then Lokal's Maven repository, where Core is published.
 */
export function configureProjectRepositories(contents: string, useMavenLocal: boolean, folders: string[]): string {
  // Earlier versions wrote Maven Local alone, under its own tag.
  const withoutOld = removeContents({ src: contents, tag: 'lokal-kmp-maven-local' }).contents;
  const withoutBlock = removeContents({ src: withoutOld, tag: 'lokal-kmp-repositories' }).contents;
  const lines = [
    ...folders.map((folder) => `    ${mavenFolder(folder)}`),
    ...(useMavenLocal ? [`    ${MAVEN_LOCAL}`] : []),
    `    ${LOKAL_MAVEN}`,
  ];

  return mergeContents({
    tag: 'lokal-kmp-repositories',
    src: withoutBlock,
    newSrc: lines.join('\n'),
    anchor: /^allprojects\s*\{$/m,
    offset: 2,
    comment: '//',
  }).contents;
}

/**
 * Core's Android host plugin on the root project's buildscript classpath, at the Core version, with the repositories
 * it comes from: where the app module's `apply plugin` line finds it. It's a `buildscript { }` block of its own, ahead
 * of the template's, so it doesn't depend on what that block holds; Gradle reads every such block as one. Maven
 * Central is for the plugin's own dependencies: the template's block has it too, and a root file's own block may not.
 */
export function configureBuildscriptClasspath(contents: string, useMavenLocal: boolean, folders: string[]): string {
  const withoutOld = removeContents({ src: contents, tag: 'lokal-kmp-buildscript' }).contents;
  const hasBuildscript = BUILDSCRIPT.test(withoutOld);
  const repositories = [
    ...folders.map(mavenFolder),
    ...(useMavenLocal ? [MAVEN_LOCAL] : []),
    LOKAL_MAVEN,
    'mavenCentral()',
  ];
  return mergeContents({
    tag: 'lokal-kmp-buildscript',
    src: withoutOld,
    newSrc: [
      'buildscript {',
      '  repositories {',
      ...repositories.map((line) => `    ${line}`),
      '  }',
      '  dependencies {',
      `    classpath("${CORE_HOST_ANDROID_PLUGIN}:${CORE_HOST_ANDROID_PLUGIN}.gradle.plugin:${CORE_SDK_VERSION}")`,
      '  }',
      '}',
    ].join('\n'),
    // With no block to go ahead of, the top of the file: a buildscript block is allowed before anything.
    anchor: hasBuildscript ? BUILDSCRIPT : /^/,
    offset: 0,
    comment: '//',
  }).contents;
}

// The line that starts the block, whether its `{` is on it or on the next one: the anchor is looked for a line at a time.
const BUILDSCRIPT = /^buildscript\b/m;

/**
 * Core's Android host plugin on the app module. It finds every SDK's Android hook on the settings classpath and runs
 * the contributors of the SDKs the app ships; an SDK without Android contributors costs nothing. It's an
 * `apply plugin` line, ahead of the template's `apply plugin: "com.android.application"`, and not a `plugins { }`
 * block: Groovy takes that block only before every other statement, and another config plugin may have put one at the
 * top of the file (expo-datadog's `datadog { }`). The plugin comes from the root project's buildscript classpath.
 */
export function configureAppBuildGradle(contents: string): string {
  const withoutOld = removeContents({ src: contents, tag: 'lokal-kmp-android-host' }).contents;
  return mergeContents({
    tag: 'lokal-kmp-android-host',
    src: withoutOld,
    newSrc: `apply plugin: "${CORE_HOST_ANDROID_PLUGIN}"`,
    anchor: /apply plugin:\s*["']com\.android\.application["']/,
    offset: 0,
    comment: '//',
  }).contents;
}

/** A Groovy repository for a Maven folder on this computer. */
function mavenFolder(folder: string): string {
  return `maven { url = new File('${folder.replace(/\\/g, '\\\\').replace(/'/g, "\\'")}').toURI() }`;
}

/**
 * Lists the SDK properties the plugin wrote last time. A prebuild without `--clean` keeps the old file, so the ones
 * an SDK no longer sets are removed. Properties the app wrote itself aren't listed, and stay.
 */
export const SDK_PROPERTY_KEYS = 'lokalSdkPropertyKeys';

/** The projects that declare the app's SDK modules. Core's Android host plugin reads it under this name. */
export const SDK_PROJECTS_PROPERTY = 'lokalSdkProjects';

/**
 * What the KMP host reads: the Core version, Maven Local, the Maven folders, the app's Core permissions, the projects that declare SDK modules, app.json's `nativeApiCheck`, and each SDK's properties from app.json. An SDK's property
 * that the file holds already, and the plugin didn't write, is the app's: it fails rather than being overwritten now
 * and removed later.
 */
export function configureGradleProperties(
  properties: PropertiesItem[],
  useMavenLocal: boolean,
  sdks: LokalSdk[],
  folders: string[],
  permissions: string[] = [],
  nativeApiCheck: ApiCheckMode = 'fail',
): PropertiesItem[] {
  const fromSdks = sdkProperties(sdks);
  const keys = fromSdks.map(([key]) => key);
  const recorded = properties.find((entry) => entry.type === 'property' && entry.key === SDK_PROPERTY_KEYS);
  const written = (recorded?.type === 'property' ? recorded.value : '').split(',').filter(Boolean);
  for (const sdk of sdks) {
    for (const key of Object.keys(sdk.properties ?? {})) {
      if (written.includes(key) || !properties.some((entry) => entry.type === 'property' && entry.key === key)) continue;
      throw new Error(
        `withLokalCore: android/gradle.properties sets "${key}", which ${sdk.name} sets from app.json. Remove it from the file, or prebuild with --clean.`,
      );
    }
  }
  const dropped = written.filter((key) => !keys.includes(key));
  const result = properties.filter((entry) => entry.type !== 'property' || !dropped.includes(entry.key));
  const values: [string, string][] = [
    ['lokalCoreVersion', CORE_SDK_VERSION],
    ['lokalUseMavenLocal', String(useMavenLocal)],
    ['lokalMavenRepositories', folders.join(',')],
    ['lokalCorePermissions', permissions.join(',')],
    // Every SDK's modules are declared in the KMP host, so Core's Android host plugin searches only it. Searching every
    // project the app depends on evaluates each one from the app's evaluation, and a library that waits for :app (as
    // @notifee/react-native does) makes that circular.
    [SDK_PROJECTS_PROPERTY, `:${HOST_PROJECT_NAME}`],
    [NATIVE_API_CHECK_PROPERTY, nativeApiCheck],
    [API_CHECK_FROM_APP_JSON_PROPERTY, 'true'],
    ...fromSdks,
    [SDK_PROPERTY_KEYS, keys.join(',')],
  ];
  for (const [key, value] of values) {
    const item: PropertiesItem = { type: 'property', key, value: propertyValue(value) };
    const index = result.findIndex((entry) => entry.type === 'property' && entry.key === key);
    if (index < 0) result.push(item);
    else result[index] = item;
  }
  return result;
}

function assertGroovy(modResults: { language: string }, file: string): void {
  if (modResults.language !== 'groovy') {
    throw new Error(`withLokalCore: expected a Groovy ${file}.`);
  }
}
