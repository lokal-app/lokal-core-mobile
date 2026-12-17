# Contributing

Core is the shared base of Lokal's mobile SDKs, so a change here reaches every SDK and every app that uses one. Bug reports and fixes are welcome. For a new feature or a change to the public API, please open an issue first, so we can agree on the shape before you write it.

## Build and test

You need JDK 17 or newer, Android SDK 36, Xcode and Node. The [README](README.md#build-locally) has the commands. In short:

```sh
cd kmp
./gradlew test checkKotlinAbi
```

```sh
cd react-native
npm install
npm --workspace @lokal-dev/react-native-core test
```

`test` runs the Gradle plugins' tests and every module's common, Android and iOS simulator tests. Without a Mac, the iOS tests and the iOS half of the API check can't run (use `checkAndroidAbi` for the Android half); CI runs all of it when a pull request is merged.

The React Native package has two more checks, which CI runs too. From `react-native/lokal-core-expo-sdk`, on a Mac:

```sh
swift test
scripts/check-expo-sdks.sh
```

`swift test` runs the bridge's Swift unit tests. The script installs the package in a new app on each Expo SDK it supports and runs `expo prebuild` there; it takes a few minutes. CI runs it for the lowest and for the newest SDK (`--lowest`, `--newest`), and a release runs it for them all. The Kotlin the package puts in an app is built and tested with Core, by `./gradlew test` (the `react-native-host-tests` module).

## The public API

Core's public API is written to the `api/` folders, and the checks fail when the code and those files disagree. SDKs are compiled against a released Core and run on a later one, so within a major version the API only grows: a line may be added, never removed or changed.

After a deliberate change to the API, update the files and commit them with the change:

```sh
cd kmp && ./gradlew updateKotlinAbi
```

```sh
cd react-native && npm --workspace @lokal-dev/react-native-core run api:update
```

Read the diff. An added line is fine. A removed or changed line can only go into the next major version.

The React Native package's file writes out what each type holds, since that is still there when the app runs. A plain object gets a `field` line for each field, and a list of values a `value` line for each, so a renamed field is a removed line and a new one an added line. Any other type (a function type, a conditional one, an interface that extends another package's) is written whole on one line, and any edit to it is a changed line. `api:update` fails when the API names a type of the package that isn't exported, since a change inside it would be in no line: export it. One thing the lines can't say is which way a type goes: a new required field on a type Core takes from its caller, such as the config plugin's `LokalSdk`, is an added line that breaks that caller. Make such a field optional.

CI holds a change to that. It compares the files with those of the last final release, and stops a change that removed or changed a line, with what to do about it. Until 1.0.0 is released there's no final release to compare with, and the API may still change: a release candidate is there to show what's wrong.

### What only Core uses

Core is several modules, and some of what one module needs from another has to be public for that. It carries a marker, `@CoreModuleApi` in the permissions module, `@CoreHostApi` and `@CoreAndroidHostApi` in the Gradle plugins' modules, and isn't part of the public API: it isn't in the `api/` files, and can change in any release. An SDK or an app that uses it gets a compile error. That's safe because Core's modules are always used together at one version: the host plugins put the app's Core version on every Core module.

Mark something only when nothing outside Core needs it. Marking what a release already had in its `api/` files removes those lines, which is a break like any other.

### Data classes don't gain fields

A new field changes a data class's constructor, `copy` and `componentN`, so it's a changed line, not an added one. The types an SDK's plugin describes its build with (`VendorPackage`, `SourceTarget`, `CommonMainDependency` and the rest of `HostContribution`, and `ModuleContribution`) are data classes: within a major version none gains a field. Add a new type beside it, and have Core's plugin handle both. A parameter with a default value is no way round it: it changes the compiled constructor too.

### Replacing something

Keep the old thing working, marked as deprecated, and add the new one beside it: `@Deprecated` in Kotlin, a `/** @deprecated */` comment in the React Native package's TypeScript. Nothing was removed, so the change goes into the next minor version.

### Breaking the API on purpose

Before the first final release, 1.0.0, there's nothing to do: the API may change, and CI refuses a placeholder, which would only get in the way of releasing 1.0.0.

After it, that's a maintainer's decision. The change says so by setting Core's version to the next major's placeholder, in the same pull request. With `main` at any 1.x version, that's:

```sh
scripts/set-version.sh 2.0.0-dev
```

Once 2.0.0 is out it's `3.0.0-dev`, and so on: CI's message has the one that applies. Between a placeholder and that major's final release (at `2.0.0-rc.1`, say) it's as before 1.0.0: the API may change, and CI refuses a placeholder. A `-dev` version only means "the next release is a major one, and the API may break". It's never released: the release sets a real version of that major over it.

### What Core runs on

What an app has to have to use Core is part of what it depends on, like the API, and the same check holds it (`scripts/check-api-since-release.sh`): a change that raises either of these fails in CI, unless it sets the next major's placeholder.

- **iOS.** Core runs on iOS 15.1 and later, for the whole of a major version. The number is `CORE_IOS_MINIMUM`, in the host plugin's `IosHostConfiguration.kt`; the React Native package's `package.json` has a copy for its pod, and a test holds the two together. Raising it would stop an app on the earlier iOS from building, so it can only go into the next major version, set with the placeholder like any break. Lowering it breaks nobody, and can go into any release.
- **Expo.** The React Native package supports Expo SDK 54 and later, for the whole of a major version. The number is the `expo` range in the package's `peerDependencies`. Raising it would stop an app on the earlier Expo from installing the package, so, like the iOS minimum, it can only go into the next major version.

### The version

Outside a release, the placeholder is the only way the version changes. A release sets the version, in a pull request that changes nothing else, which `scripts/release-core.sh` opens. It's always later than the one `main` has. What it may be follows from what merged since the last final release:

| Since the last final release | The next release is | After 1.0.0 |
|---|---|---|
| The API is as it was | a patch | 1.0.1 |
| The API gained something | a minor | 1.1.0 |
| The API lost or changed something | a major | 2.0.0 |

## Pull requests

- Branch from `main`, and keep a pull request to one change.
- Add or update tests for what you change.
- CI must pass: the Kotlin and React Native checks run when a maintainer sends the pull request to the merge queue, on `main` with the change applied. It's merged only if they pass, so run the checks above yourself first.
- Add a line to [CHANGELOG.md](CHANGELOG.md) under **Unreleased** when the change is one a user of Core would notice. A final release puts its heading below **Unreleased**, so those lines become its own.

## Licence

Core is under the [Apache License 2.0](LICENSE). By contributing, you agree your contribution is under the same licence.
