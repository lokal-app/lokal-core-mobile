import { type ConfigPlugin, createRunOncePlugin } from 'expo/config-plugins';

import { withAndroidKmpHost } from './android/withAndroidKmpHost';
import { withIosKmpHost } from './ios/withIosKmpHost';
import { checkSdkPackagesJs } from './jsApi';
import { type LokalCorePluginProps, pkg, readApiCheck, readIosMinimumVersion, readJsApiCheck, readPermissions, readUseMavenLocal } from './options';

/** Adds the app's one Kotlin project, which holds Core and every Lokal SDK the app uses. */
const withLokalCore: ConfigPlugin<LokalCorePluginProps | void> = (config, props) => {
  const useMavenLocal = readUseMavenLocal((props ?? {}).useMavenLocal);
  const permissions = readPermissions((props ?? {}).permissions);
  // Core's plugin is the first of Lokal's to run, so an SDK package that asks this package for JS it doesn't have is
  // reported here, before that SDK's own plugin runs into it.
  const appRoot = (config._internal as { projectRoot?: string } | undefined)?.projectRoot;
  if (appRoot) checkSdkPackagesJs(appRoot, readJsApiCheck((props ?? {}).jsApiCheck));
  const nativeApiCheck = readApiCheck((props ?? {}).nativeApiCheck, 'nativeApiCheck');
  config = withAndroidKmpHost(config, { useMavenLocal, permissions, nativeApiCheck });
  const iosMinimumVersion = readIosMinimumVersion((props ?? {}).ios);
  return withIosKmpHost(config, { useMavenLocal, permissions, nativeApiCheck, iosMinimumVersion });
};

export = createRunOncePlugin(withLokalCore, pkg.name, pkg.version);
