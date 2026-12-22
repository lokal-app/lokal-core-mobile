# Changelog

What changed in each release of Core and its React Native package, `@lokal-dev/react-native-core`. The two share one version.

Versions follow [Semantic Versioning](https://semver.org). Within a major version Core's public API only grows.

## Unreleased

1.0.0 is the first public release, in Lokal's Maven repository (`https://maven.getlokalapp.com`) under the group `com.lokalapps.sdk.core`.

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
- The React Native package supports Expo SDK 54 and later, and Core runs on iOS 15.1 and later. The package's pod asked for iOS 16.4, so Expo left it out of an app with a lower target, without a word, and the app failed when it started. An app built without the native module now says so.
- The app's iOS deployment target is read from its Xcode project: `lokalSdkHost { ios { minimumVersion } }` is only for a host with no Xcode project to read, and no longer defaults to `16.0`. Core's host plugin fails the build when the target is below iOS 15.1, saying where to raise it. In a React Native app that happens at prebuild, and a target raised with `expo-build-properties` is read as raised. An SDK's pod reads Core's minimum from the package's `package.json` (`lokalCoreSdk.iosMinimum`).
- The React Native package's config plugin takes `ios: { "minimumVersion": "16.0" }`, for an app whose Xcode project Core can't read the iOS deployment target from: what `lokalSdkHost { ios { minimumVersion } }` is in a native app.
- What only Core's own modules use from each other isn't public API any more, and can change in any release: in permissions, what `@CoreModuleApi` marks (`Permissions.provide`, `nextStep` and `takeStep`, `PermissionModule`, `PermissionKind`, `SystemPermissionState`, `unavailablePermission`); in the Gradle plugins, `resolvePbxproj`, `LokalSdkHostExtension.contributions`, `AndroidHostRegistration`, `LokalSdkHostAndroidExtension.registrations`, `transitiveSdkModules`, `sdkModulesInProjects` and `SDK_PROJECTS_PROPERTY`, which an SDK's plugin now can't call without opting in.
- An SDK module's Android API file (`api/android/<module>.api`) follows the module's `abiValidation { filters { } }` block, as its klib file does. It listed everything, so API a module left out by annotation was still in it, and a change to that API read as a break. A module that already has filters runs `updateKotlinAbi` once after moving to this version, and commits an Android file with fewer lines.
- A React Native app's iOS framework is built with Gradle 9.6.1, as Core is, not 8.13, which Kotlin's Gradle plugin is ending support for. Gradle 9 needs Java 17 or later to run, as React Native's Android build does.
- An SDK's native code can ask JS an optional question, one an app may never set a function for: `JsQuestions(key, optional = true)` in Kotlin and `JsQuestions(key:optional:)` in Swift. Before JS runs, it hears whether JS had a function for the key the last time it set or removed one, which Core keeps across launches, and not true as a required question does. Every way of making a question that compiled before still does, and means a required one.
- iOS targets are `iosArm64` and `iosSimulatorArm64`. There is no `iosX64` target, so the simulator needs an Apple Silicon Mac.
- `DeviceLock`, for an app shown over Android's lock screen: `isLocked()` says whether the phone is locked, and `requestUnlock()` shows the system's unlock screen and says whether the user unlocked. In JS, `LokalCore.isDeviceLocked()` and `LokalCore.requestUnlock()`. On iOS, where an app is never shown over the lock screen, they answer false and true.
- Stopping a build while an SDK's vendor framework downloads stops the download at once on Java 17 too. There the download went on until the server sent more data or the read timed out.
- `FetchXcFramework`, which SDK builds download a vendor's framework with, waits 30 seconds in all before it gives up, not 3: `maxDownloadAttempts` is 5 and `retryDelayMillis` is 2,000 unless a build sets them. It also retries a connection dropped during the TLS handshake, and prints why each attempt failed.
- `SourceTarget` takes `packages`: the vendor packages its Swift source imports, each by its `VendorPackage`'s `packageName`. Its target in the generated Swift package then depends on those packages' products, so a contributed Swift file can `import` a vendor's module. Without it, as before, the target depends on nothing. An SDK's Gradle plugin built on an earlier release candidate has to be built again on this one.
- A `clean` and an iOS build in one Gradle command now work. The host plugin writes the generated Swift package while Gradle configures, and `clean` deleted it before Xcode read it. `clean` now ends by writing it back.
