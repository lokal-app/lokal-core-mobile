import { type ConfigPlugin, IOSConfig, withFinalizedMod, withXcodeProject, type XcodeProject } from 'expo/config-plugins';
import { execFileSync } from 'child_process';
import fs from 'fs';
import path from 'path';

import { STATE_DIR_NAME, writeKmpHost } from '../host';
import { API_CHECK_FROM_APP_JSON_PROPERTY, CORE_SDK_VERSION, IOS_MINIMUM_VERSION_PROPERTY, NATIVE_API_CHECK_PROPERTY, type ApiCheckMode } from '../options';
import { type LokalSdk, mavenRepositories, readSdks, sdkProperties } from '../sdks';

/**
 * On iOS, the KMP host builds on its own into one XCFramework. At prebuild this writes the app's copy of the host,
 * with each SDK's code, and the app's settings, and builds the framework once. Core's host plugin then adds the Swift package and the build pre-action to the
 * Xcode project, so later Xcode builds keep the framework up to date.
 *
 * It runs once every other change to the iOS project is written: Core's host plugin reads the app's deployment target
 * from the Xcode project, and checks it against what Core and the SDKs need, so a target another plugin raises
 * (expo-build-properties) has to be in the file by then.
 */
export const withIosKmpHost: ConfigPlugin<{
  useMavenLocal: boolean;
  permissions: string[];
  nativeApiCheck?: ApiCheckMode;
  iosMinimumVersion?: string;
}> = (config, { useMavenLocal, permissions, nativeApiCheck, iosMinimumVersion }) => {
  config = withXcodeProject(config, (config) => {
    excludeIntelSimulator(config.modResults, requireIosProjectName(config.modRequest.projectName));
    return config;
  });
  return withFinalizedMod(config, [
    'ios',
    async (config) => {
      const appRoot = config.modRequest.projectRoot;
      const iosName = requireIosProjectName(config.modRequest.projectName);
      // Mods run after every plugin, so every SDK has added itself by now.
      const sdks = readSdks(config);
      const host = writeKmpHost(appRoot, sdks);
      const settingsFile = path.join(appRoot, STATE_DIR_NAME, 'gradle.properties');
      fs.writeFileSync(
        settingsFile,
        renderIosSettings({
          appRoot,
          iosName,
          useMavenLocal,
          permissions,
          nativeApiCheck,
          iosMinimumVersion,
          sdks,
        }),
      );
      try {
        execFileSync('./gradlew', ['lokalStageKotlinXCFrameworkDebug', '--console=plain'], {
          cwd: host,
          env: { ...process.env, LOKAL_CONSUMER_CONFIG: settingsFile },
          stdio: 'inherit',
        });
      } catch (error) {
        throw new Error(`withLokalCore: building the Lokal iOS framework failed. ${(error as Error).message}`);
      }
      return config;
    },
  ]);
};

/** The app's settings for the iOS build, read by the KMP host's gradlew: the app, Core, the Maven folders, the app's Core permissions, and each SDK's properties. */
export function renderIosSettings(settings: {
  appRoot: string;
  iosName: string;
  useMavenLocal: boolean;
  permissions?: string[];
  nativeApiCheck?: ApiCheckMode;
  /** app.json's `ios.minimumVersion`. Left out, the line is too, and Core's host plugin reads the Xcode project. */
  iosMinimumVersion?: string;
  sdks: LokalSdk[];
}): string {
  return [
    `lokalConsumerRoot=${settings.appRoot}`,
    `lokalIosProjectName=${settings.iosName}`,
    `lokalCoreVersion=${CORE_SDK_VERSION}`,
    `lokalUseMavenLocal=${settings.useMavenLocal}`,
    `lokalMavenRepositories=${mavenRepositories(settings.appRoot, settings.sdks).join(',')}`,
    `lokalCorePermissions=${(settings.permissions ?? []).join(',')}`,
    `${NATIVE_API_CHECK_PROPERTY}=${settings.nativeApiCheck ?? 'fail'}`,
    `${API_CHECK_FROM_APP_JSON_PROPERTY}=true`,
    ...(settings.iosMinimumVersion ? [`${IOS_MINIMUM_VERSION_PROPERTY}=${settings.iosMinimumVersion}`] : []),
    ...sdkProperties(settings.sdks).map(([key, value]) => `${key}=${value}`),
    '',
  ].join('\n');
}

/** The framework has Apple Silicon simulator code only, so the app's simulator builds skip Intel. */
function excludeIntelSimulator(project: XcodeProject, iosName: string): void {
  const app = IOSConfig.XcodeUtils.getApplicationNativeTarget({ project, projectName: iosName });
  for (const [, configuration] of IOSConfig.XcodeUtils.getBuildConfigurationsForListId(
    project,
    app.target.buildConfigurationList,
  )) {
    (configuration.buildSettings as Record<string, string>)['"EXCLUDED_ARCHS[sdk=iphonesimulator*]"'] = 'x86_64';
  }
}

/** Expo names the Xcode project, its scheme and the app folder after this. */
function requireIosProjectName(projectName: string | undefined): string {
  if (!projectName) throw new Error('withLokalCore: Expo did not give the iOS project name.');
  return projectName;
}
