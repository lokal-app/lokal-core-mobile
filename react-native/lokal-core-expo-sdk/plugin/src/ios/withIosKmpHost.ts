import { type ConfigPlugin, IOSConfig, withDangerousMod, withXcodeProject, type XcodeProject } from 'expo/config-plugins';
import { execFileSync } from 'child_process';
import fs from 'fs';
import path from 'path';

import { STATE_DIR_NAME, writeKmpHost } from '../host';
import { API_CHECK_FROM_APP_JSON_PROPERTY, type ApiCheckMode, CORE_SDK_VERSION, NATIVE_API_CHECK_PROPERTY } from '../options';
import { type LokalSdk, mavenRepositories, readSdks, sdkProperties } from '../sdks';

/**
 * On iOS, the KMP host builds on its own into one XCFramework. At prebuild this writes the app's copy of the host,
 * with each SDK's code, and the app's settings, and builds the framework once. Core's host plugin then adds the Swift package and the build pre-action to the
 * Xcode project, so later Xcode builds keep the framework up to date.
 */
export const withIosKmpHost: ConfigPlugin<{ useMavenLocal: boolean; permissions: string[]; nativeApiCheck?: ApiCheckMode }> = (config, { useMavenLocal, permissions, nativeApiCheck }) => {
  config = withXcodeProject(config, (config) => {
    excludeIntelSimulator(config.modResults, requireIosProjectName(config.modRequest.projectName));
    return config;
  });
  return withDangerousMod(config, [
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
          minimumVersion: readDeploymentTarget(path.join(config.modRequest.platformProjectRoot, `${iosName}.xcodeproj`, 'project.pbxproj')),
          useMavenLocal,
          permissions,
          nativeApiCheck,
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
  minimumVersion: string;
  useMavenLocal: boolean;
  permissions?: string[];
  nativeApiCheck?: ApiCheckMode;
  sdks: LokalSdk[];
}): string {
  return [
    `lokalConsumerRoot=${settings.appRoot}`,
    `lokalIosProjectName=${settings.iosName}`,
    `lokalIosMinimumVersion=${settings.minimumVersion}`,
    `lokalCoreVersion=${CORE_SDK_VERSION}`,
    `lokalUseMavenLocal=${settings.useMavenLocal}`,
    `lokalMavenRepositories=${mavenRepositories(settings.appRoot, settings.sdks).join(',')}`,
    `lokalCorePermissions=${(settings.permissions ?? []).join(',')}`,
    `${NATIVE_API_CHECK_PROPERTY}=${settings.nativeApiCheck ?? 'fail'}`,
    `${API_CHECK_FROM_APP_JSON_PROPERTY}=true`,
    ...sdkProperties(settings.sdks).map(([key, value]) => `${key}=${value}`),
    '',
  ].join('\n');
}

/** The app's iOS deployment target. The Swift package can't require more than the app supports. */
export function readDeploymentTarget(pbxprojPath: string): string {
  const targets = [...fs.readFileSync(pbxprojPath, 'utf8').matchAll(/IPHONEOS_DEPLOYMENT_TARGET = "?([0-9.]+)"?;/g)].map((m) => m[1]);
  if (targets.length === 0) {
    throw new Error(`withLokalCore: no IPHONEOS_DEPLOYMENT_TARGET in ${pbxprojPath}.`);
  }
  // The lowest one, so the package fits every target that links it.
  return targets.sort((a, b) => compareVersions(a, b))[0];
}

function compareVersions(a: string, b: string): number {
  const x = a.split('.').map(Number);
  const y = b.split('.').map(Number);
  for (let i = 0; i < Math.max(x.length, y.length); i++) {
    const difference = (x[i] ?? 0) - (y[i] ?? 0);
    if (difference !== 0) return difference;
  }
  return 0;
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
