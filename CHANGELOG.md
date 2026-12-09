# Changelog

What changed in each release of Core and its React Native package, `@lokal-dev/react-native-core`. The two share one version.

Versions follow [Semantic Versioning](https://semver.org). Within a major version Core's public API only grows.

## Unreleased

The first public release will be 1.0.0, in Lokal's Maven repository (`https://maven.getlokalapp.com`) under the group `com.lokalapps.sdk.core`.

- Logging, settings, permissions, remote images and SDK identity, for Android and iOS.
- Gradle plugins that build several Kotlin Multiplatform SDKs into one app.
- The Expo package Lokal SDKs' React Native packages build on.
- `Log`: every level takes an optional `tag`, and the exception is `throwable` on `e`, `nonFatal` and `unexpected`. A `LokalLogger` gets the tag on `d`, `i` and `w` as it did on `e`.
- The JS `LokalLogger` listens with `onDebug`, `onInfo`, `onWarn`, `onError` and `onNonFatal`, and each line carries its `tag`.
- `SdkSettings` is for SDKs only, with typed values (`boolean`, `int`, `long`, `double`), `keys()` and `clear()`. Each SDK's values are in a file of their own, `lokal.settings.<SDK ID>`, on both platforms.
- `SdkSecrets`, for an SDK's tokens: encrypted with an Android Keystore key, and in the Keychain on iOS. Kept on the device only, never in a backup.
- Settings saved by a `0.1.0-alpha` version aren't carried over: they were kept under other names, so they start empty once. An app that depends on a saved setting should set it again at launch.
- Core is published to Lokal's Maven repository, not to Maven Central: a build adds `https://maven.getlokalapp.com` to its plugin and library repositories, as the README shows. A React Native app gets it from the package's config plugin. `1.0.0-rc.1` alone is on Maven Central as well.
- The React Native package is `@lokal-dev/react-native-core`, on npm: `npm install` needs no token or `.npmrc`. An app on a `0.1.0-alpha` version, which had another name and came from GitHub Packages, changes the name in its `package.json`, its imports and `app.json`'s plugins. An SDK's Expo module on Android depends on `project(':lokal-dev-react-native-core')`: the Gradle project is named after the package.
- Full screen on a Xiaomi or vivo phone that doesn't have the maker's lock-screen switch, such as vivo's international builds: Core no longer offers a step for a switch that isn't there, or reports it. Where the switch exists and its page doesn't open, the user is asked once, not every time.
- iOS targets are `iosArm64` and `iosSimulatorArm64`. There is no `iosX64` target, so the simulator needs an Apple Silicon Mac.
