# Lokal Core mobile

Shared foundations for Lokal SDKs (Kotlin Multiplatform, Android and iOS), and Core's React Native package.

- `kmp/`: the Core SDK. `gradle-plugins/` (settings, host and producer plugins), `features/` (logging, settings, images, permissions), `runtime/` (core, identity, app), `test-kit/`, `integration-tests/`.
- `react-native/`: the React Native (Expo) package, `@lokal-app/react-native-core` (`lokal-core-expo-sdk/`), and its test app (`expo-consumer/`). It takes Core from Maven by version.

## Checks

From `kmp/`:

```bash
./gradlew test checkKotlinAbi
```

`test` runs every Core test: the Gradle and compiler plugins' JVM tests, and each Multiplatform module's common, Android host and iOS simulator tests (the root `build.gradle.kts` gives those modules their `test` task). The iOS simulator tests need Xcode.

From `react-native/`:

```bash
npm --workspace @lokal-app/react-native-core test
```

## Release

Core and its React Native package share one version, and are released in two steps from the repository root, with a clean git tree. Core first:

```bash
scripts/release-core.sh <version>
```

It checks Core's public API only grew since the last release (`scripts/check-api-since-release.sh`): a removed or changed line in the `api/` dumps, Kotlin's under `kmp/` or the React Native package's JS (`lokal-core-expo-sdk/api/`, rewritten with `npm --workspace @lokal-app/react-native-core run api:update`), needs a version on a new line (`0.2.0` after `0.1.x`). It then sets the version (`scripts/set-version.sh`: `coreSdkVersion`, the package's `version` and `lokalCoreSdk.nativeVersion`, the test app's pin), runs the checks above, commits, tags `core-v<version>` and pushes. The tag starts `.github/workflows/publish-core.yml`, which signs Core with the repository's secrets and publishes it to Maven Central. Run by hand, that workflow only uploads, for Central to check.

Then the package, once Core is on Maven Central, with `gh` allowed to publish packages:

```bash
scripts/release-rn.sh <version>
```

It runs the same checks, tags `react-native-core-v<version>`, checks Core at that version is on Maven Central (the package ships no Core artifacts; apps take them from there), publishes `@lokal-app/react-native-core` to GitHub Packages, and pushes.

Both take `--dry-run`, which stops before the commit. Never reuse a version: a release on Maven Central can't be changed or removed.
