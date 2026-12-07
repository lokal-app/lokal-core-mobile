# Lokal Core mobile

Shared foundations for Lokal's mobile SDKs, on Android and iOS: logging, settings, permissions, remote images, SDK identity, and the Gradle plugins that build several Kotlin Multiplatform SDKs into one app.

An app doesn't add Core itself. It comes with each Lokal SDK the app uses, and the SDKs share one copy of it.

- [`kmp/`](kmp/README.md): the Core SDK, in Kotlin Multiplatform, and its Gradle plugins. Published under the Maven group `com.lokalapps.sdk.core`.
- [`react-native/`](react-native/lokal-core-expo-sdk/README.md): the Expo package `@lokal-app/react-native-core` (`lokal-core-expo-sdk/`), which Lokal SDKs' React Native packages build on, and its test app (`expo-consumer/`).

## Status

Core is before 1.0. Its version is `coreSdkVersion` in [`kmp/gradle.properties`](kmp/gradle.properties), and the React Native package has the same one.

Core is published to Lokal's Maven repository, `https://lokal-app.github.io/maven` ([how it's kept](https://github.com/lokal-app/maven)). A Gradle project adds it in `settings.gradle.kts`, for plugins and for libraries, ahead of the public repositories:

```kotlin
pluginManagement {
    repositories {
        maven("https://lokal-app.github.io/maven") { content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        maven("https://lokal-app.github.io/maven") { content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }
        google()
        mavenCentral()
    }
}
```

The filter asks that repository for Lokal's libraries only. A React Native app adds nothing: the package's config plugin writes these lines. `1.0.0-rc.1` is on Maven Central too, where it was first published; no other version is.

Within a line of versions (`0.<minor>` before 1.0, the major version after), Core's public API only grows. The API is kept in the `api/` folders, and a release that removes or changes a line of it must start a new line.

## Requirements

| | |
|---|---|
| Android | `minSdk` 24, compiled with SDK 36 |
| iOS | 16.0 or newer; 16.4 with the React Native package. Devices, and the simulator on Apple Silicon Macs: there is no build for the Intel simulator. |
| Kotlin | An SDK built on Core: exactly the Kotlin version Core is built with (`kotlin` in [`kmp/gradle/libs.versions.toml`](kmp/gradle/libs.versions.toml)). An Android app: Kotlin 2.1 or newer. |
| To build this repository | JDK 17 or newer, Android SDK 36, Xcode, Node |

## Build locally

Core's tests and API check. `test` covers the Gradle plugins and every module's common, Android and iOS simulator tests:

```sh
cd kmp
./gradlew test checkKotlinAbi
```

The React Native package's tests:

```sh
cd react-native
npm install
npm --workspace @lokal-app/react-native-core test
```

The test app. It takes Core from Maven by version, not from `kmp/`'s sources, so it needs that version of Core: from Lokal's Maven repository once released, or built into Maven Local (the app sets `useMavenLocal`):

```sh
cd kmp && ./gradlew publishToMavenLocal
```

```sh
cd react-native/expo-consumer
npx expo prebuild && npx expo run:android
```

## Contributing

[CONTRIBUTING.md](CONTRIBUTING.md) says how to build, test and send a change, and [CHANGELOG.md](CHANGELOG.md) lists what each release changed. To report a security problem, see [SECURITY.md](SECURITY.md).

## Licence

[Apache License 2.0](LICENSE).
