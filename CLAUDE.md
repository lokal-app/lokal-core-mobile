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

Core and its React Native package share one version, and are released in two steps from the repository root, with a clean git tree. Core first, on `main`:

```bash
scripts/release-core.sh <version>
```

It checks Core's public API against the last final release (`scripts/check-api-since-release.sh`): a removed or changed line in the `api/` dumps, Kotlin's under `kmp/` or the React Native package's JS (`lokal-core-expo-sdk/api/`, rewritten with `npm --workspace @lokal-app/react-native-core run api:update`), needs a version of the next major, and an added line needs at least the next minor (`1.1.0` after `1.0.x`, not `1.0.1`). A pre-release such as `1.0.0-rc.1` isn't compared with, so the API may change until `1.0.0`. A `-dev` version can't be released: `X.0.0-dev` is the placeholder a pull request that means to break the API sets, which is the only way the version changes outside a release (`scripts/check-version-change.sh`). CI runs both checks on every merge; `CONTRIBUTING.md` has the rules. It then sets the version (`scripts/set-version.sh`: `coreSdkVersion`, the package's `version` and `lokalCoreSdk.nativeVersion`, the test app's pin), runs the checks above, and opens a pull request for the version (`release/core-v<version>`) that it puts in `main`'s merge queue. Once that merges, it tags the merged commit `core-v<version>` and pushes the tag. The tag starts `.github/workflows/publish-core.yml`, which builds the release as a Maven repository of that one version (`./gradlew releaseArchive`), signs it with the repository's secrets and attaches it to a release on GitHub. The script waits for that, then starts the "Add a release" workflow of Lokal's Maven repository ([lokal-app/maven](https://github.com/lokal-app/maven), served at `https://lokal-app.github.io/maven`; `scripts/lokal-maven.sh` has both), which checks every file's signature before publishing, and waits until Core can be downloaded. Run by hand, `publish-core.yml` only builds the archive and keeps it with the run.

Then the package, once Core is published, with `gh` allowed to publish packages:

```bash
scripts/release-rn.sh <version>
```

It runs the same checks, tags `react-native-core-v<version>`, checks Core at that version is in Lokal's Maven repository (the package ships no Core artifacts; apps take them from there), publishes `@lokal-app/react-native-core` to GitHub Packages, and pushes.

Both take `--dry-run`, which stops before the commit. Run again after it stopped part-way, `release-core.sh` goes on from where the release is. Never reuse a version: a published version is never changed or removed, and the Maven repository refuses one it already has.
