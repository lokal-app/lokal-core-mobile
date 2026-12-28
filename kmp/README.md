# Lokal Core SDK

Shared foundations for Lokal SDKs: build integration and independent runtime libraries, published under `com.lokalapps.sdk.core`. Lokal's SDKs, such as Calling and Payment, depend on Core. Core has no dependency on any of them.

## Module structure

```text
kmp/
├── gradle-plugins/
│   ├── settings-spi/
│   ├── settings-plugin/
│   ├── usage-check/
│   ├── host-spi/
│   ├── host-plugin/
│   ├── host-android-spi/
│   ├── host-android-plugin/
│   ├── producer-tools/
│   └── producer-plugin/
├── features/logging/
│   ├── runtime/          # Publishes core-logging
│   └── compiler-plugin/  # Build-time attribution only (Log, SdkSettings, SdkSecrets and SdkFiles calls)
├── features/settings/
│   └── runtime/          # Publishes core-settings
├── features/images/
│   └── runtime/          # Publishes core-images
├── features/permissions/
│   ├── runtime/          # Publishes core-permissions
│   └── microphone/       # Publishes core-permissions-microphone (optional; not in core-runtime)
├── runtime/
│   ├── core/             # Publishes core-runtime (all runtime APIs)
│   ├── identity/         # Publishes core-identity
│   └── app/              # Publishes core-app
└── test-kit/             # Publishes core-test-kit (tests only; not in core-runtime)
```

| Module | Responsibility |
| --- | --- |
| `settings-spi` | Settings contributor contract; no project plugin dependency |
| `settings-plugin` | Unconditional ServiceLoader discovery and settings dispatch; the Core API check for every Android app module |
| `usage-check` | Finds Core API an SDK library uses that the app's Core doesn't have; used by both host plugins |
| `host-spi` | iOS configuration, generic contributions and lazy SDK registrations |
| `host-plugin` | iOS lifecycle, one umbrella, generation, staging and Xcode wiring |
| `host-android-spi` | Android contributor contract/registrations and declared-dependency traversal |
| `host-android-plugin` | Eager Android app listener and deferred dispatch for shipped modules |
| `producer-tools` | Safe vendor XCFramework downloads and installation |
| `producer-plugin` | Root producer convention, automatic runtime API dependencies and compiler wiring |
| `logging-compiler-plugin` | Compile-time SDK attribution for direct Core Log calls |
| `core-runtime` | Public bundle of every runtime module |
| `core-identity` | Reusable SDK identity metadata |
| `core-logging` | Shared Log object, its own printer, host logger contract, log listeners and lazy prefix formatting |
| `core-images` | `RemoteImages`: small images from https links, checked, scaled and kept in memory |
| `core-app` | `HostApp`: the app an SDK runs inside. The `Application`, the visible Activity and SDK startup hooks on Android; the top view controller on iOS. `DeviceLock`: whether the phone is locked, and the system's unlock screen |
| `core-permissions` | `Permissions`: checks and asks for permissions, for every SDK and the app, one prompt at a time |
| `core-permissions-microphone` | iOS's microphone for `Permissions`. Optional, never part of `core-runtime`: only an SDK that records audio brings it (see Permissions) |
| `core-test-kit` | Test helpers for SDK tests: `RecordingLogger`, `runSdkTest`, JSON fixtures. Never part of `core-runtime` |

Each Gradle plugin directory publishes an artifact with the same name. `features/logging/runtime` is Gradle project `:runtime:core-logging` and publishes `core-logging` plus Android and iOS target artifacts. Runtime logging has no Gradle, vendor or SDK dependencies. SPI artifacts contain contracts and have Gradle API as compile-only; they do not depend on plugin implementations. Each plugin depends only on its corresponding SPI, and on `usage-check`, which has Gradle API alone and so can sit on the settings classpath too. Settings, iOS/KMP and Android plugin jars remain independent: a settings plugin must not put a project plugin on the parent classpath, and an Android vendor plugin must not enter an iOS classpath.

The root project only owns the common group/version. Dependency and Kotlin versions stay in `gradle/libs.versions.toml`.

## Responsibility boundaries

SDKs keep their typed module selection, artifact coordinates/versions and vendor contributors. Shared tools receive generic requirements; they do not know gateway/provider enums, merchant IDs, vendor credentials or vendor repositories.

In the iOS plugin, `LokalSdkHostPlugin` handles the Gradle lifecycle, `IosHostIntegration` coordinates integration, `HostContributionCollector` aggregates requirements, and the existing writers/patchers handle their individual outputs. Configuration, contribution declarations and registration are separate SPI classes. KotlinDependencyIntegration owns lazy commonMain dependency wiring and Apple framework exports.

The host plugin source is grouped by responsibility under `com/lokalapps/sdk/core/buildtools`:

```text
LokalSdkHostPlugin.kt       # plugin entry point
IosHostIntegration.kt       # integration orchestration
contributions/             # collect selected module requirements
spm/                       # Swift manifest and its staged XCFramework
xcode/                     # Info.plist, project and shared scheme integration
record/                    # lokal-sdk-host.json: what was added to those files, and its cleanup
prebuild/                  # dispatcher and Compose resource steps
files/                     # write files only when content changes
```

Tests mirror these folders. Tooling classes use `com.lokalapps.sdk.core.buildtools`; runtime logging uses `com.lokalapps.sdk.core.logging`.

Settings contributions are unconditional because the dependency graph does not exist yet. Android setup waits until the app is evaluated, then walks the app's dependencies to call only contributors for shipped SDK modules (see [Which SDK modules get their Android setup](#which-sdk-modules-get-their-android-setup)). That traversal reads other projects and is therefore not compatible with the configuration cache.

## Plugin IDs

- `settings-plugin`: `com.lokalapps.sdk.core.settings`
- `host-plugin`: `com.lokalapps.sdk.core.host`
- `host-android-plugin`: `com.lokalapps.sdk.core.host-android`
- SDK root producer: `com.lokalapps.sdk.core.producer`
- Per-module logging integration (applied automatically): `com.lokalapps.sdk.core.logging`

An SDK settings adapter can use `SettingsContributorDispatcher` with its own contributor classloader. An SDK Android adapter discovers its contributors and registers the SDK Maven group and contributor list in `lokalSdkHostAndroid`. Vendor plugin dependencies stay on that SDK's Android adapter classpath.

## Host configuration

An SDK plugin applies the common host plugin automatically. Configure the host once, separately from each SDK's module selection:

```kotlin
lokalSdkHost {
    ios {
        xcFrameworkName = "AppShared"
        xcodeProject = "../iosApp/App.xcodeproj"
        infoPlist = "../iosApp/Info.plist"
    }
}
```

The app's iOS deployment target, which the Swift package can't exceed, is read from `xcodeProject`: the app target's own setting. Set `minimumVersion` only for a host with no Xcode project to read, or one Core can't read the target from (below). Core runs on iOS 15.1 and later, and the build fails for an app below that, saying where to raise it. `schemes` can list explicit shared scheme paths; unset discovers app schemes from `xcodeProject`, and an empty list opts out. Leave `xcodeProject` unset for XcodeGen/Tuist hosts and declare the generated local package in their project specification. The host app directory is derived from the configured Xcode project or defaults to `../iosApp`.

What Core reads is the app target's own setting, then the configuration file (`.xcconfig`) that configuration is based on, with the files it includes, then the project's setting. It doesn't work a project out as Xcode does:

- **It stops and asks for `minimumVersion`** when the setting isn't a plain version (`$(MIN_IOS)`), is written for some SDKs only (`IPHONEOS_DEPLOYMENT_TARGET[sdk=iphoneos*]`), or sits behind more than 100 configuration files.
- **It doesn't see** a configuration file kept in a folder that Xcode 16 keeps in step with the disk, or a setting given on the `xcodebuild` command line. It goes on to the next place, the project's setting, which may not be what the app builds for.

A number below the app's real target does no harm, as long as it's at least what the SDKs' vendor packages need. One above it makes Xcode refuse to build the app with the package. Either way, `minimumVersion` set to the app's target settles it; a React Native app sets it as the `ios.minimumVersion` option of Core's config plugin.

The plugin owns one `build/lokal/LokalSdkUmbrella/Package.swift`, one `LokalSdkUmbrella` product (the package Xcode shows; it only bundles the framework with its vendor packages, so code imports the framework), one set of staging tasks, and one prebuild dispatcher per KMP module. Run `lokalStageKotlinXCFrameworkDebug` once before Xcode's first package resolution. Xcode pre-actions select the Debug/Release framework on subsequent builds. Compose resource synchronization is included when the host applies Compose and exposes its existing iOS resource task.

### What the plugin adds to the app's iOS files

The plugin changes three files the app owns and commits: the Info.plist, the Xcode project and its shared schemes. Everything it adds to them is written to `lokal-sdk-host.json`, beside the `.xcodeproj` (beside the Info.plist when `xcodeProject` is unset). Commit it with the project: without it the plugin can't tell its own additions from the app's.

- **What it lists:** one entry per change, grouped by the file it changed (`infoPlists`, `xcodeProjects`, `schemes`, each a list): each Info.plist key with its `type` (`array` or `string` today), each local package wired into an Xcode project target (by its object ids), each pre-action added to a scheme (by its title and script), and each bundled resource (with its entries in each Xcode project and target, when the plugin added them). Cleanup takes out what was recorded, so a later version that names things differently can still find what an older one added. Only what the plugin added and is still there; a value the app already had is never listed.
- **Per entry:** `from` is the module that asks for it now (`calling/core`, or `core` for the package and pre-action the plugin adds itself), and `addedBy` is the Core plugin version that first added it. `writtenBy` is the version that last changed the file.
- **On every sync:** an entry that is listed and no longer asked for is removed from the app's file, and logged. So an app that drops an SDK loses that SDK's `UIBackgroundModes` values and query schemes, and its bundled resources are taken out of the Xcode project and deleted.
- **Bundled resources belong to their module:** the module that lists a `BundledResource` writes the file, and the plugin deletes it once no module lists it. This holds without `xcodeProject` too, for hosts that list the files in their own project spec. Never list a file the app's developer wrote.
- **The app wins:** a string the app has changed since is the app's, and stays. A file reference something else in the project uses stays too.
- **Formats:** `platform` is `ios`; a record for another platform's files, should one ever exist, lives beside those files instead, and the iOS plugin refuses to read it. A newer plugin reads older records. A record from a newer format stops the build, before any file changes, and asks for that Core plugin version.
- **One owner:** `host` is the Gradle module that owns the record. A second module pointed at the same files fails the build.

Before removing the plugin, or both `xcodeProject` and `infoPlist`, run `./gradlew :<host module>:lokalCleanIosHost`. It takes out everything the record lists and deletes the record; the next sync with the plugin still in place adds it all back. Removing only one of the two settings needs nothing: the next sync cleans the file that setting pointed at.

Two limits. An app set up by a plugin older than the record has no record, so what that plugin added counts as the app's own and is removed by hand once. And the Xcode project's `objectVersion`, raised to 56 for a project older than Xcode 15, is not lowered again.

### SDKs built on different versions of a shared module

Two SDKs in one host may be built on different versions of a module they share, such as Core (one on `alpha.3`, another on `alpha.4`). Gradle picks the highest for the compile classpath, on Android and iOS alike. An Apple framework's export list, though, resolves apart from that classpath, so it would keep the version the exporting SDK asked for, and the link fails ("exported … are not specified as API-dependencies"). The plugin makes each framework's export list, and the API list Kotlin checks it against, resolve consistently with the framework's compile classpath, so a module is exported at the version Gradle selected.

So iOS behaves as Android does: the highest requested version wins, and an SDK built on an older Core needs no republish. This relies on Core only adding API within a release line (`checkKotlinAbi` tracks it); a breaking change starts a new line, and SDKs republish on it.

The app's Core version is the version of Core's host plugins it applies (`com.lokalapps.sdk.core.host`, and `com.lokalapps.sdk.core.host-android` for an Android app). Each SDK asks for Core's runtime at the version it was built on, and the plugins check that request before anything resolves:

- **An SDK built on an older Core of the same line** runs as it is: the app gets the host plugin's version of Core.
- **An SDK built on a newer Core** stops the build, naming the SDK and the Core it needs. Raise the app's Core plugins to that version.
- **An SDK built on another line** (`0.1` and `0.2`, or `1` and `2`) stops the build too: Core's API changes between lines, so the SDK needs a release built on the app's line.

Core's settings plugin (`com.lokalapps.sdk.core.settings`, in `settings.gradle.kts`) must be at that same version: both host plugins stop the build when it isn't, naming both versions. A build without the settings plugin isn't checked.

The settings plugin is also what gives Core's host plugins their own version of `host-spi` and `host-android-spi`, the modules SDKs' Gradle plugins are compiled against. An SDK's settings plugin brings them to the settings classpath at the version of the Core it was built on, and the host plugins are given that classpath's copies. Core's settings plugin asks for both at its own version, and Gradle takes the higher. In a build without it, beside an SDK built on an older Core, the host plugins get the older copies and can fail with a `NoSuchMethodError`.

The KMP host plugin checks at sync, from what each SDK's plugin declares, and sets every request for Core's runtime to its own version. The Android host plugin raises Core's runtime to its own version with a constraint and checks each runtime classpath once it resolves, from the SDK libraries' dependencies. Versions that aren't semantic versions are not compared.

### What each SDK uses of Core

Version numbers say what an SDK was built on, not what it calls. So the host plugins also check the calls themselves: every Core class, function and property an SDK library uses has to exist in the Core the app ships. Nothing is needed from the SDK: no plugin, and no file published with it. A library is checked when it depends on Core, directly or through another library.

The check is set up by whichever Core plugin a module applies: the KMP host plugin, the Android host plugin, and Core's settings plugin for every Android app module, with or without a Core plugin of its own. The app module's classpath is the whole app, so a library only that module adds is checked too.

| | How | When |
| --- | --- | --- |
| **Android** | `lokalCheckCoreApi<Variant>` reads each library's compiled classes, collects what they name under `com.lokalapps.sdk.core`, and looks each one up in the classes on the app's runtime classpath, through superclasses and interfaces as the JVM does | Before the variant builds (`pre<Variant>Build`); skipped while the libraries and Core are unchanged |
| **iOS** | `lokalCheckCoreApi<Target>` asks Kotlin's own `klib` tool, from the Kotlin/Native distribution the build uses, what each library uses and what Core's libraries declare, in Kotlin's signatures, and looks each use up, through Core's supertypes for an inherited member | Before the target compiles; skipped while the libraries and Core are unchanged |

`lokal.core.apiCheck` in `gradle.properties` sets what happens. A React Native app sets it as `nativeApiCheck` in `@lokal-dev/react-native-core`'s options in `app.json`, which Core's config plugin writes into both builds' properties at prebuild; the check's messages then name that option:

| Value | Android | iOS |
| --- | --- | --- |
| `fail` (default) | Stops the build | Stops the build, and makes Kotlin stop a release link on anything it can't find (`-Xpartial-linkage-loglevel=ERROR`) |
| `warn` | A dangerous workaround: logs what's missing on every build and goes on | The same |
| `off` | Checks nothing | Checks nothing |

A failure stops every build until it's fixed. Its message ends by naming `lokal.core.apiCheck=warn` as a dangerous workaround: it builds the app anyway, for a report that turns out to be wrong, and with a real report the app crashes for users. With `warn` set the check runs on every build and logs the report under a skull and DANGER in block letters, so a build with a known crash in it can't go by unnoticed.

An Android failure reads:

```text
Lokal SDKs in this app use Lokal Core API that the app's Core, 0.1.0-alpha.4, doesn't have:
- com.lokalapps.callingsdk:core-android:0.1.0-alpha.4 uses
    com.lokalapps.sdk.core.permissions.Permissions.state(Permission, Continuation): Object   (in com.lokalapps.callingsdk.internal.microphone.CoreMicrophone and 1 more)
```

The names are the compiled ones, so a suspend function shows its `Continuation` and a property its getter. `build/lokal/core-api-check/<variant>.txt` lists the libraries checked.

On iOS the names are Kotlin's: `com.lokalapps.sdk.core.permissions.Permissions.state(Permission)`, without the class that uses it, which a Kotlin library doesn't record.

Why iOS needs its own check: left alone, Kotlin/Native reports nothing. A release link finds a missing function only when told to fail on it, and a debug framework, linked from each library's compiled cache, gets code that throws where the call was, at any log level. The tool is looked for in `kotlin.native.home` when the build sets it, otherwise where Kotlin downloads the distribution (`~/.konan`, or `konan.data.dir`). When it isn't there the build stops, naming the folder, because going on would leave iOS unchecked; with `warn` it says so and goes on.

What neither platform covers: a function that is still there and behaves differently; a member inherited from a class outside the app's libraries (one of Android's own, or Kotlin's `Enum`), which is taken to exist; SDK modules built from source in the app's own build, which compile against the app's Core anyway.

### Which SDK modules get their Android setup

Some SDK modules need setup in the Android app module itself, such as a vendor's Gradle plugin applied there. The SDK registers that setup with the Android host plugin (`lokalSdkHostAndroid`), and Core runs it only for the modules the app ships. It has to decide while the app module is being configured, before any dependency is resolved, so it reads what the projects declare:

| `lokalSdkProjects` in `gradle.properties` | Where Core looks for SDK modules |
| --- | --- |
| Not set (the default) | The app module's dependencies, and every project it depends on, all the way down. Each of those projects is configured first, so its dependencies can be read. |
| Comma-separated project paths, such as `:composeApp,:shared` | The app module's own dependencies, and those of the listed projects. No other project is configured early. |

Most apps never set it. Set it when the build stops with `Lokal SDKs: ... waits for :androidApp to be evaluated first`: a project the app depends on waits for the app module in its own build script (`evaluationDependsOn(':androidApp')`), so configuring it from the app module's configuration is circular. List every project that declares a Lokal SDK module. Core's React Native package sets it to `:lokal-kmp`, where every SDK's modules are declared, because React Native libraries are projects in the app's build and some wait for the app.

A module Core didn't look for still ends up in the app, and without its setup it fails at runtime. So once each of the app module's runtime classpaths resolves (`<variant>RuntimeClasspath`, not test ones), Core checks that every SDK module with Android setup on it was set up, and stops the build if one wasn't, naming who declares it:

```text
Lokal SDKs: :androidApp ships com.example.sdk:gateway (debugRuntimeClasspath), but Core didn't add its Android setup, so the app would fail when it runs that code.
- gateway is declared by :shared.
gradle.properties sets lokalSdkProjects=:composeApp. Add :shared to it: Core looks for SDK modules only in the projects it lists.
```

The same check catches a module that comes in only through another library, with or without `lokalSdkProjects`: declare it yourself in a project Core reads. An app that shipped such a module before this check built and failed at runtime; it now fails to build. The check does nothing when every module with Android setup was set up.

## SDK/module contributions

SDK adapters register lazy contributions during plugin application:

```kotlin
project.pluginManager.apply(LokalSdkHostPlugin::class.java)
project.extensions.getByType(LokalSdkHostExtension::class.java).register("feature") {
    listOf(ModuleContribution("feature/module", listOf(
        CommonMainDependency("com.example:feature:1.0.0", DependencyVisibility.API, exportToApple = true),
        VendorPackage("https://example.org/vendor.git", "1.0.0", "vendor", "VendorProduct"),
    )))
}
```

Contributors return declarative requirements for selected modules. SDK adapters own selection, Maven coordinates and vendor versions. Shared tools lazily add commonMain dependencies and apply requested Apple framework exports. Contributions are available on Android-only hosts too; SPM and Xcode integration only run for Apple hosts. Runtime initialization remains in runtime SDK code.

CommonMainDependency declares visibility and optional Apple export; exported dependencies must use API visibility. The five native contribution types are `VendorPackage`, `SourceTarget`, `InfoPlistEntries`, `PrebuildStep`, and `BundledResource`. A `SourceTarget` whose Swift imports vendor packages names each `VendorPackage` it uses by `packageName` (`packages`), and the generated target lists those products. A `BundledResource` is owned by the module that lists it: the plugin deletes the file once no module lists it. The collector buckets requirements; the Swift writer owns vendor package/Swift target deduplication and conflict checks, and the dispatcher owns duplicate prebuild-name checks. Info.plist merging is generic. `InfoPlistEntries` adds values to string arrays, such as `UIBackgroundModes` or `LSApplicationQueriesSchemes`, and sets strings only when the app has no value for the key. It never changes or removes what the app already has; what the plugin added itself is removed once nothing asks for it (see "What the plugin adds to the app's iOS files"). Two modules setting the same string to different values fail the build. An optional Core module's usage description (`OptionalCoreModules`) is the one exception, because the app's own text settles it: when SDKs word it differently, the Info.plist sync stops the build only if the app has no text of its own for the key, and names each SDK with its wording. Text the plugin added earlier doesn't count as the app's. Without a managed Info.plist (`ios { infoPlist }` unset) it's a warning. When no SDK words a description, Core's default is used, and the build notes when it adds one: App Store review wants the text to say why the app needs it, so replace it with your own in the Info.plist (app.json's `ios.infoPlist` for Expo). `InfoPlistEntries(queriesSchemes)` remains as shorthand for the query-schemes array. Prebuild snippets retain contributor-supplied names and execute in filename order; duplicate names fail. There is no dependency graph for snippets, and no automatic minimum-iOS-version negotiation.

The shared-host adaptations are the registration API, one common umbrella owner, migration of an existing local-package product binding, and removal of generated source folders belonging to removed targets. Generated files are cleaned inside the package directory; supplied host configuration/resource files are preserved.

## Local development

```sh
./gradlew test checkKotlinAbi
```

Publish these tools before publishing an SDK adapter. SDK catalogs pin the tooling version; consumers receive it transitively through the SDK plugin. The library targets JVM 11 and Kotlin language/API 2.1. Kotlin Gradle Plugin is compile-only because the KMP host supplies it.

## Logging feature ownership

`features/logging/runtime` and `features/logging/compiler-plugin` belong to the same logging feature. They publish separate artifacts: `core-logging` is shipped with the consumer runtime; `logging-compiler-plugin` runs only in SDK producer builds. The logical Gradle project paths retain their runtime/tooling categories so automatic runtime bundling never includes the compiler. Shared producer conventions remain under `gradle-plugins/producer-plugin` because they configure the entire Core runtime and SDK metadata as well as logging.

## Settings (`core-settings`)

`SdkSettings` keeps small values an SDK needs across app restarts, such as a setting the user picked. A call that wakes a closed app, for example, can read them before any app code runs. Any thread. It's for small options: a secret, such as a token, goes in `SdkSecrets` below, and a small text file, such as a report that waits to be uploaded, goes in `SdkFiles` below that. Anything large is the SDK's own to store.

```kotlin
SdkSettings.setString("ringtone", uri)            // null removes it
val ringtone = SdkSettings.string("ringtone")
SdkSettings.setBoolean("start_on_speaker", true)
val onSpeaker = SdkSettings.boolean("start_on_speaker") ?: false

SdkSettings.keys()    // the keys the SDK has a value under
SdkSettings.clear()   // removes everything the SDK saved
```

- **Types:** `string`, `boolean`, `int`, `long` and `double`, each with its setter. A getter gives null when nothing is saved under the key, so the SDK chooses its default and can tell "never set" from "set to false". Every type is saved as text: a value saved as the text `"true"` reads back with `boolean`, and a getter gives null for text that isn't its type. A key is any text but the empty one.
- **For SDKs only, one store each.** As for `Log`, the compiler plugin turns these calls in an SDK's code into `SdkSettings.stringFromSdk(sdkId, key)` and its siblings, with the SDK's ID; all of an SDK's modules share the store, and `clear()` and `keys()` only ever touch the SDK's own. Settings always get the real ID, even when `lokalLogging.identifierEnabled` hides the logging prefix, so two SDKs never share a store. A function reference such as `SdkSettings::string` can't be attributed and fails the build. Code the plugin doesn't build, such as an app, has no store: a call from it throws, and it keeps its own settings in the platform's storage. A tool or a test opens a store by its name with `SdkSettings.named("…")`, after opting in to `SettingsToolingApi`.
- **Where:** one file per store, named `lokal.settings.<SDK ID>` on both platforms: a SharedPreferences file on Android, a UserDefaults suite on iOS. Both are in the device's backups unless the app's rules leave them out, so a value should make sense on a new phone without anything else the SDK had.
- **The SDK's ID is its Maven group, so changing the group loses what the SDK saved.** A published group doesn't change; if one ever must, its users start from the SDK's defaults again.
- **A store's name** is 1 to 100 letters, digits, `.`, `-` or `_`, since it's part of a file's name. A Maven group always fits.
- **On Android, before Core's startup hook has run** (a unit test, or an app that turned App Startup off without starting Core itself), values are kept in memory for that run only. Core reports that once, as its `storage_not_started` non-fatal with the store's name: in an app it means saved settings are being lost.

## Secrets (`core-settings`)

`SdkSecrets` keeps what an SDK mustn't leave readable on the phone, such as a sign-in or pairing token. It's in the same module as `SdkSettings`, and for SDKs only in the same way: the compiler plugin gives each call the SDK's ID, an SDK reaches only its own secrets, and a call from code the plugin didn't build throws.

```kotlin
when (val token = SdkSecrets.string("auth_token")) {
    is Secret.Found -> connect(token.value)
    Secret.NotStored -> signIn()             // never saved, removed, or lost by the phone
    Secret.Unavailable -> tryAgainLater()    // still saved; don't sign the user out
}
val saved: Boolean = SdkSecrets.setString("auth_token", token)   // null removes it
SdkSecrets.clear()                                               // on sign-out
```

Every function suspends: a phone's keystore can take a while, and Core never makes the caller's thread wait for it.

- **Store only what the SDK can get again**, by signing in or pairing again. A phone's keystore can lose its key, after some system updates for one, and the secret is then gone: the read gives `NotStored`. There's no weaker copy to fall back on.
- **`Unavailable` is not `NotStored`.** It means storage can't be read right now: the phone hasn't been unlocked since it restarted, or its keystore didn't answer in three tries. The secret is still there and a later read may give it. `setString` and `clear` answer false in the same cases, and nothing was changed.
- **Where, on Android:** a file per SDK, `lokal.secrets.<SDK ID>`, under `lokal/secrets/` in the app's no-backup directory. Each value is encrypted with AES-GCM under a key the Android Keystore makes and keeps. The key may be hardware-backed: that depends on the phone and on whether its secure hardware supports this kind of key, and Core doesn't check, so a phone whose Keystore keeps the key in software is supported too. The key isn't tied to the lock screen or to biometrics, and isn't in StrongBox.
- **Where, on iOS:** the Keychain, one item per secret under the service `lokal.secrets.<SDK ID>`, readable once the phone has been unlocked after a restart and for this device only.
- **Never in a backup, never on another phone,** and gone when the app is deleted, on both platforms. The Keychain keeps an app's items when the app is deleted, so Core removes its own the first time it's used after an install.
- **A secret's key is saved as it is**, so `keys()` and `clear()` work when nothing can be decrypted. Don't put anything secret in a key.
- **Checking the real storage.** `./gradlew test` runs on the computer, which has neither an Android Keystore nor a Keychain, so it checks Core's logic and the file format with a key of its own. Two more checks use the real thing, and are worth running after a change to this code and before a release:
  - Android, with a phone or an emulator connected, from `kmp/`: `./gradlew :runtime:core-settings:connectedAndroidDeviceTest`
  - iOS, with a simulator booted, from the repository's root: `scripts/test-keychain.sh`, which runs the Keychain tests inside a bare app, since the simulator gives a test program no Keychain. The script works from any directory.
- **Tests** have no keystore. `runSdkTest` in `core-test-kit` keeps secrets in memory, empty at the start of each test; `SdkSecrets.keepInMemory()` does the same by hand, after opting in to `SettingsToolingApi`.

Core reports each kind of trouble as a non-fatal of its own, once per app run, so its frequency shows in the app's crash reporter. None carries a secret's value.

| Event | When | Details |
|---|---|---|
| `storage_not_started` | Android: used before Core's startup hook ran. Settings are then kept in memory; secrets and files are `Unavailable` | `store` |
| `secrets_locked` | The phone hasn't been unlocked since it restarted. Expected, and the largest group | `store` |
| `secrets_retried` | The keystore was busy and answered on a later try. The SDK got its answer | `store`, `tries`, `error` |
| `secrets_unavailable` | The keystore didn't answer in three tries | `store`, `tries`, `error` |
| `secrets_lost` | A secret couldn't be decrypted any more and was removed | `store`, `key`, `error` |
| `secrets_key_replaced` | Android: the Keystore's key couldn't be used any more and Core made a new one. Every SDK's saved secrets on that phone are lost; each read of one then reports `secrets_lost`. Reported each time it happens | `error` |
| `files_unavailable` | The file system refused a read or a write of `SdkFiles`. No file's text is carried | `store`, `error` |

## Files (`core-settings`)

`SdkFiles` keeps small text files an SDK needs across app restarts, such as a report that waits to be uploaded. It's in the same module as `SdkSettings`, and for SDKs only in the same way: the compiler plugin gives each call the SDK's ID, an SDK reaches only its own files, and a call from code the plugin didn't build throws.

```kotlin
val saved: Boolean = SdkFiles.write("reports", "report-1.json", json)   // replaces the file
for (name in SdkFiles.names("reports")) {
    when (val report = SdkFiles.read("reports", name)) {
        is SdkFile.Found -> if (upload(report.text)) SdkFiles.delete("reports", name)
        SdkFile.NotStored -> Unit            // deleted since it was listed
        SdkFile.Unavailable -> Unit          // it may still be there; try again later
    }
}
```

`clear` removes every file in a folder, uploaded or not. It's for when the SDK no longer wants any of them, such as at sign-out:

```kotlin
SdkFiles.clear("reports")
```

Every function suspends: Core never makes the caller's thread wait for the file system.

- **Small text files, written and read whole.** Keep a file under about a megabyte. There are no streams and no way to read or change a part of a file. Anything larger is the SDK's own to store.
- **Not encrypted.** A secret goes in `SdkSecrets`.
- **Folders.** A file is in a folder, and `names` and `clear` work on one folder. A folder is there once a file is written to it. A folder's name and a file's name are each 1 to 100 letters, digits, `.`, `-` or `_`, and not `.` or `..`; any other name throws `IllegalArgumentException`.
- **No limits of Core's.** Core doesn't count a folder's files or remove old ones. The SDK lists a folder and deletes what it no longer needs.
- **A write replaces the file in one step.** The text goes to a temporary file that is then renamed into place, so a crash midway leaves the old file. The temporary file is never in `names`.
- **What the answers mean.** `write` answers false when the file wasn't saved, and the old file stays. `clear` answers false when not every file could be removed. `delete` answers true when the file is gone, also when it was never there. `names` is empty when storage can't be read. `SdkFile.Unavailable` is not `NotStored`: the file may still be there, and a later read may give it.
- **Where:** `lokal/files/<SDK ID>/<folder>/<name>` on both platforms, under the app's no-backup directory on Android and under Application Support on iOS.
- **Never in a backup, never on another phone,** and gone when the app is deleted, on both platforms. On iOS, files can be read and written once the phone has been unlocked after a restart, also while it's locked again.
- **Tests.** `runSdkTest` in `core-test-kit` keeps files in memory, with none at the start of each test; `SdkFiles.keepInMemory()` does the same by hand, after opting in to `SettingsToolingApi`.

Core reports trouble as a non-fatal, once per app run for each kind, in the table above: `files_unavailable` when the file system refuses, and `storage_not_started` when Core's startup hook hasn't run on Android. Neither carries a file's text.

## Images (`core-images`)

`RemoteImages.load(url, maxSize)` loads a small image from the web, such as a caller's photo or a payment app's logo, for an SDK to show natively. It returns a `PlatformImage`: `android.graphics.Bitmap` on Android, `UIImage` on iOS. On any failure it returns null and logs why. It suspends and works from any thread.

```kotlin
val photo = RemoteImages.load(url, maxSize = 256) ?: return
```

- **Links:** https only, and only hosts whose every address is public. Local and private addresses fail (`10.x`, `127.x`, `169.254.x`, `172.16–31.x`, `192.168.x`, `::1`, `fc00::/7`, `fe80::/10`, and IPv4 inside IPv6). The download connects to the addresses it checked, so a second lookup can't send it elsewhere, and TLS still checks the link's host name. Redirects aren't followed.
- **Limits:** `maxBytes` (1 MB by default) and `timeout` (5 s by default, for the whole download, lookup included). A cancel or the timeout closes the socket, which ends a blocked read at once.
- **Scaling:** decoded at a scale halved until the image's larger side fits `maxSize`: `BitmapFactory` with `inSampleSize` on Android, ImageIO's thumbnail on iOS, decoded off the main thread. Android doesn't apply EXIF rotation; iOS does.
- **Memory cache:** 8 MB, shared by every SDK, keyed by link and size. An image over 1 MB isn't kept. Android empties it when a backgrounded app runs low on memory; iOS's `NSCache` does so itself. `RemoteImages.cached(url, maxSize)` reads it without downloading. There's no disk cache.
- **Shared loads:** loads of the same image at once share one download, under the first one's limits. It stops when no load waits for it any more.

On Android, `core-images` uses only `BitmapFactory`, `LruCache` and sockets. On iOS, it uses ImageIO, CFNetwork streams and POSIX sockets. There's no image or HTTP library.

## SDK producer integration and runtime

Apply the producer plugin once in an SDK root build, with the Kotlin Multiplatform plugin available on its classpath:

```kotlin
plugins {
    kotlin("multiplatform") version "2.4.10" apply false
    id("com.lokalapps.sdk.core.producer") version "<Core version>"
}
```

Every KMP project in this SDK build, including modules added later, automatically receives `api("com.lokalapps.sdk.core:core-runtime:<Core version>")`, logging compiler instrumentation and generated SDK metadata. Keep consumer applications and build tooling in separate builds; the producer convention treats KMP projects in its build as SDK runtime modules. It does not affect Kotlin/JVM Gradle tooling modules. No manual Core dependency or per-module logging plugin declaration is required.

The convention also gives every KMP module what its tests need, so a module can host a test without declaring the plumbing:

- `commonTest` gets `kotlin("test")` at the SDK's Kotlin and `core-test-kit` at the same Core version, which brings `kotlinx-coroutines-test`, `RecordingLogger` and `runSdkTest`. An SDK's own test-kit project stays the SDK's business.
- Every test task prints a failed test's assertion message and stack trace on the console, not only in the HTML report.
- `validateLokalProducer` fails when a runtime module has no `@Test` under any `src/*Test/kotlin`, so a green `allTests` can't hide a module whose tests report `NO-SOURCE`. A module without tests on purpose says so in its build script: `lokalSdk { allowNoTests("why") }`.
- `lokalSdk { skipIosTestBinaries("why") }` leaves a module's tests to Android host tests only. For a module whose vendor framework can be bound (cinterop needs its headers) but not linked into an iOS test executable.
- The generated `SdkInfo` carries `version`, the build's project version, so `LokalPaymentSdk.VERSION` or `CALLING_SDK_VERSION` can read it instead of generating their own constant.
- Every module's public ABI is recorded in `api/` and checked: the producer turns Kotlin's ABI validation on, and `checkKotlinAbi` (part of `check`) fails when a dump changes. SDKs and apps are compiled against the published binary, so a removed or changed entry point breaks them at runtime, not at their compile time. On first adoption, run `updateKotlinAbi` once and commit the dumps; after a deliberate change, run it again and review the diff. The Android dump (`api/android/<module>.api`) comes from the producer plugin itself, because Kotlin's validation doesn't see the target the KMP Android library plugin creates. It follows the module's `abiValidation { filters { } }` block, as Kotlin's own dump does: what a module leaves out there, by name or by annotation, is in neither file, so one block says what the module's API is. A module that already had filters when it moves to this version runs `updateKotlinAbi` once: its Android file loses the lines the filters leave out, which a check that compares it with the last release reads, that one time, as removed API. A module nothing outside the SDK links to can say `lokalSdk { uncheckedAbi("why") }`.
- **Some lists grow.** Within a release line Core only adds API, and that includes new entries in its closed lists: a new `Permission` or `PermissionState`, a new `FullScreenSetting`, a new `LogLevel`. An SDK compiled against an older Core then meets a value it has never heard of. So a `when` over one of them needs an `else` branch that does something safe, such as treating an unknown permission state as not granted; without one, the SDK throws at that value on a newer Core.
- **The Gradle side is recorded too.** The modules an SDK's own Gradle plugin is compiled against (`host-spi`, `host-android-spi`, `settings-spi`, `producer-tools`) and the producer plugin's `lokalSdk { }` and `lokalLogging { }` blocks keep their API in `api/` in the same way. What a build writes as text isn't in those files, so tests named `PublishedNamesTest` hold it: the plugins' IDs, the build-script blocks' names, the `sdkNickname` and `lokal.core.apiCheck` properties, and the `validateLokalProducer` task.

`core-runtime` exposes every project under `:runtime` as API. Add future public runtime projects there once; the bundle and build-generated Apple export manifest discover them centrally. Gradle/compiler plugins are separate artifacts and never become runtime dependencies. The host plugin expands a `core-runtime` contribution into explicit API dependencies/Apple exports for all bundled runtime modules, avoiding blanket transitive export of unrelated third-party libraries.

The runtime version follows the producer release. Published runtime APIs retain Kotlin language/API 2.1 and JVM 11; producer instrumentation currently requires **Kotlin 2.4.10 exactly**, failing clearly on unsupported producer compilers. Consumer apps do not need the compiler plugin. Core runtime upgrades must preserve the binary entry points used by already compiled SDKs. Each runtime module keeps its public API in `api/`, and `checkKotlinAbi` (also part of `check`) fails when the API changes. After a deliberate change, run `updateKotlinAbi` and review the diff: a removed or changed line breaks SDKs compiled against the old version. Within a line Core only adds API, and the release enforces it: `scripts/check-api-since-release.sh`, which `scripts/release-core.sh` runs first, compares the `api/` dumps with the last release's tag and refuses a removed or changed line unless the version starts a new line (`0.2.0` after `0.1.x`, `2.0.0` after `1.x`). A changed line counts as removed, so even a compatible change to an existing line, such as a class gaining a supertype, needs a new line. What only Core's own modules use from each other is marked (`@CoreModuleApi`, and `@CoreHostApi` and `@CoreAndroidHostApi` in the Gradle plugins' modules), left out of `api/`, and can change in any release: SDKs and apps can't call it without opting in, and shouldn't. Kotlin's own validation covers the iOS klibs (`api/<module>.klib.api`); it doesn't see the Android target the KMP Android library plugin creates, so the root build dumps and checks `api/android/<module>.api` itself with Kotlin's `abi-tools` engine (`checkAndroidAbi`, `updateAndroidAbi`, wired into the two commands above).

| | Core producer | Published runtime |
| --- | --- | --- |
| Kotlin | 2.4.10 (`kotlin` in `gradle/libs.versions.toml`) | language/API 2.1 (`published-kotlin-baseline` 2.1.20) |
| Gradle | 9.6.1 | — |
| Android | AGP 9.2.1, `com.android.kotlin.multiplatform.library` with `withHostTest {}` | JVM 11, minSdk 24, compileSdk 36 |

Android unit tests of a KMP module live in `src/androidHostTest` and run with `testAndroidHostTest`; there is no `androidUnitTest` source set under the KMP Android library plugin.

The published baseline protects Android consumers only: an Expo/React Native app's Android build uses its own Kotlin (2.1.20) against the published AARs, whose classes carry metadata 2.1. The iOS side is different: Core's React Native package builds a Kotlin host (`lokal-core-expo-sdk/kmp-host` in `react-native`) that compiles the SDK klibs itself, and a klib carries the ABI version of the compiler that made it (2.4.0 here), which only Kotlin 2.4 or newer can read. That host, and any Compose Multiplatform demo, must therefore use the producer's Kotlin, 2.4.10 (with SKIE 0.10.16).

SDK identity defaults to each module's Maven group. The default nickname takes its last segment and removes a trailing `sdk`, ignoring case: `com.lokalapps.callingsdk` becomes `calling`. Modules of one SDK should share that SDK group; vendor build contributor groups are unrelated tooling. To choose a nickname for the whole SDK, add this optional project property:

```properties
sdkNickname=calling
```

A nonblank custom nickname is used exactly. Blank values do not disable identification. Prefixes default to enabled; explicitly disable them in the root or a particular module:

```kotlin
lokalLogging {
    identifierEnabled.set(false)
}
```

For modules where Gradle cannot generate a type-safe accessor for the automatically applied plugin, use `configure<com.lokalapps.sdk.core.producer.LokalLoggingExtension> { identifierEnabled.set(false) }`. A module's explicit value overrides its inherited root default.

Generated reusable metadata is independent of the prefix switch. For Calling's `:core`, import `com.lokalapps.callingsdk.metadata.m_core.SdkInfo`; it exposes `identity`, `id`, `nickname`, and `module`. Each module has a distinct generated package and a stable Swift object name, such as `CallingCoreSdkInfo` or `CallingProvidersAcmeSdkInfo`. Kotlin also receives the shorthand typealias `SdkInfo`. Every generated declaration says `public`, so SDKs that use Kotlin's explicit API mode compile. Prefixes disabled means no added SDK metadata in log output, while `SdkInfo` remains accessible.

SDK code imports the same Core object everywhere:

```kotlin
import com.lokalapps.sdk.core.logging.Log
Log.i { "Connected" }
Log.w(tag = "audio") { "Route changed twice" }
Log.e(throwable = failure, tag = "audio") { "Couldn't start the microphone" }
```

For something that shouldn't happen, `Log.unexpected(event, keys, throwable) { message }` reports a non-fatal to the app's crash reporter: `event` is a stable snake_case name for grouping (it lands in the `event` extra), `keys` the details, and `throwable` the exception; without one, an `UnexpectedState` with the message stands in. Expected trouble, such as a network drop, stays an ordinary log line. The compiler attributes it to the SDK like the other calls.

The compiler transforms resolved calls to Core's binary entry points with constant identity arguments. Those compiler-only entry points are opt-in protected in Kotlin and hidden from the public Swift/Objective-C API. No stack inspection, reflection or SDK-specific logger facade is used. Attribution refers to the module containing the log statement, not the original initiator of a call chain. Direct function references such as `Log::w` fail compilation while identification is enabled; use a lambda containing a direct Log call instead, so attribution cannot disappear silently. An uninstrumented consumer's own Core Log calls have no SDK prefix.

The consumer needs no setup, and can use the same `Log` for its own lines. Until it installs a logger, Core's own (`Log.defaultLogger`) is installed: Logcat on Android, the unified log on iOS (subsystem: the bundle id; category: the tag), under the tag `Lokal` unless an error call gives one. It prints every line in a debug build and only `forceLog` lines otherwise, with a throwable's full stack trace, and cuts a long entry into several (by UTF-8 bytes, at line ends where it can) rather than losing its end. On iOS it writes through a small C wrapper, the `oslog` cinterop, because `os_log` needs its format as a constant in the binary; a format passed from Kotlin shows as `<compose failure>`. Core knows a debug build itself: its startup hook reads the app's debuggable flag on Android (lines logged before the hook runs count as release), and iOS reads the Kotlin binary. `Log.setDebugBuild` overrides that. Runtime logging still has no dependencies: there is no logging library behind it.

Non-fatals go to the app's crash reporter with one line; without it they are only printed in a debug build:

```kotlin
Log.setNonFatalReporter { throwable, extras, message -> crashReporter.record(throwable, extras, message) }
```

A consumer that wants to own all output implements `LokalLogger` and registers it once, which replaces Core's logger and its non-fatal reporter:

```kotlin
Log.setLogger(hostLokalLogger)
```

An app that logs its own lines through `Log` for a tool to collect, and doesn't want them in Logcat or the unified log, turns their printing off. They then go to the listeners only, errors too, and are dropped unbuilt when there is none; a non-fatal still reaches the reporter (or the host's logger). SDK lines print as before, those of an SDK built with its identifier disabled too.

```kotlin
Log.setAppLinesPrinted(false)
```

A tool that collects logs adds a listener, while it is collecting. A listener gets every line in every build, whichever logger is installed and whether or not it prints the line; with a listener the message is built once and shared with the logger.

```kotlin
Log.addListener(listener) // LogListener { level, tag, message, throwable -> … }
Log.removeListener(listener)
```

Core adds `[calling] ` lazily to messages; disabled identifiers add no prefix. Existing error tags, throwables and force flags are preserved. Non-fatals optionally carry full `sdk`, `sdkNickname` and `sdkModule` extras. When logging is disabled and there is no listener, Core returns immediately without evaluating messages. Host filtering can also leave messages unevaluated. Host loggers must support SDK calling threads. Ordinary callback exceptions are contained, a listener's included, no messages are buffered, and `Log.setLogger(null)` disables all SDKs sharing Core; `Log.currentLogger` is nullable and returns null while disabled; already running callbacks may finish. `Log.setLogger(Log.defaultLogger)` goes back to Core's logger.

On iOS, use one umbrella framework containing all SDKs to share Core's singleton state. Separate prebuilt Kotlin frameworks can duplicate dependencies and state. The existing Core host integration exports all runtime APIs from the umbrella automatically.

SDKs use Core Log directly. Registering a logger through `Log.setLogger` affects every SDK using Core Log.

### Verification and publication

Run `validateLokalProducer` explicitly in an SDK's publishing pipeline, then publish. The convention also attaches validation to `check` and publishing tasks. An independent pipeline invocation matters: if someone removes the entire producer plugin, the explicit task invocation fails rather than silently skipping checks.

The standalone published-artifact fixture checks two automatically configured modules, aliases/default/named arguments, all log levels, reusable identity APIs, lambda adapters, lazy filtering, settings, secrets and files shared by an SDK's modules (also with the identifier hidden) and native compilation. `-PtestUnsupportedReference=true` must fail the build, naming the `Log`, `SdkSettings` and `SdkFiles` function references, `-PtestNoOptOut=true` must fail `validateLokalProducer` because the fixture's `:core` then has no test and no `allowNoTests` reason, and `-PtestUncheckedAbi=true` must skip `:core:checkKotlinAbi`. Its `:provider` leaves a marked function out of both API files with one `abiValidation` filter, which `checkKotlinAbi` checks:

```sh
./gradlew -p integration-tests/producer validateLokalProducer checkKotlinAbi :provider:testAndroidHostTest :provider:compileKotlinIosSimulatorArm64
./gradlew -p integration-tests/producer :provider:testAndroidHostTest -PsdkNickname=custom
./gradlew -p integration-tests/producer :provider:testAndroidHostTest -PtestDisableIdentifier=true
```

Publish Core locally before running these fixtures. The fixture's tests run as Android host tests, so set `ANDROID_HOME` (or give the fixture a `local.properties` with `sdk.dir`).

## The host app (`core-app`)

`HostApp` is the app an SDK runs inside. Core keeps it up to date from app start, so SDKs never ask the app for it. It holds only what an SDK uses today; add more when an SDK needs it.

- **Android:** `application`, and `currentActivity`: a screen the user can see right now, or `null` when the app is in the background. It's set when an Activity starts or resumes and cleared when it stops, and held weakly.
- **Android, the app's manifest:** `HostApp.manifestValue(key)` reads a `<meta-data>` text value under `<application>`, such as an SDK's deep link; null when it's missing. Read it once: a manifest can't change while the app runs.
- **Android, the app's Activities:** `HostApp.addActivityListener(listener)` tells an SDK about every Activity's created, started, resumed, paused, stopped and destroyed events, through Core's one `registerActivityLifecycleCallbacks`. `ActivityListener`'s methods do nothing by default, so an SDK overrides only what it needs. `removeActivityListener` stops it.
- **Android, a screen to work with:** `HostApp.whenActivityVisible { activity -> … }` runs the action as soon as the app has a visible Activity: now when `currentActivity` is set, otherwise once, when the next one starts. Actions queue in call order and each runs at most once. A queued action waits as long as it takes, through any time in the background: it's a queue, not a timeout. Main thread, like the callbacks that run it.
- **Android, intents that open the app's screens:** `HostApp.addIntentListener(listener)` tells an SDK about each intent that opens or reaches a screen, once each: a new screen's intent and each new intent a screen gets, for example a deep link from the SDK's notification. A screen recreated from saved state or opened from recents brings its old intent, so that one isn't passed on again. Register in the SDK's `SdkInitializer` to hear the intent that started the app. The SDK decides which intents are its own, and should trust nothing in them: any app can open a deep link. Frameworks that take new intents before AndroidX's new-intent listener (Expo, once React Native has loaded) pass them to `HostApp.newIntent(intent)`; Core's React Native package does this, so an SDK never does. `removeIntentListener` stops it.
- **Android Settings:** `SettingsLauncher.open(activity, intent) { ... }` opens a consumer-supplied Settings intent. Recheck the setting in the callback; the Settings activity result does not carry its value. It uses AndroidX Activity Result for ordinary/multi-window returns and Core lifecycle events for return to the launching task across Activity recreation, including hosts that discard saved state. It does not compare Activity classes. Use and close its returned `AutoCloseable` on the main thread; cancellation/return removes its listeners. The callback is once per request and does not survive process death. Activities without an ActivityResultRegistryOwner and intents with FLAG_ACTIVITY_NEW_TASK use pause/resume observation; NEW_TASK cannot return an activity result. On that path, if the activity hasn't left within 5 seconds (Settings opened beside it, in split screen or a pop-up window), the callback runs then.
- **Android startup:** `HostAppInitializer` is Core's one AndroidX App Startup hook and runs before `Application.onCreate`. An SDK module's own hook extends `SdkInitializer<T>` and is declared as a `<meta-data>` of the same `InitializationProvider`. It implements `start(context)`, where `HostApp` is ready: `SdkInitializer` installs it first if Core's hook hasn't run yet, whatever order App Startup picks. It also declares `dependencies()`, usually `emptyList()`. AndroidX Startup's lint check `EnsureInitializerMetadata` reads it from the hook's own class and crashes when the class doesn't declare it.

  ```kotlin
  internal class CallingCoreInitializer : SdkInitializer<Unit>() {
      override fun start(context: Context) { /* the SDK's startup */ }
      override fun dependencies() = emptyList<Class<out Initializer<*>>>()
  }
  ```
- **iOS:** `topViewController()`: the view controller the user sees, following anything presented on top. Looked up fresh each time; `null` when there's no key window. Main thread only.
- **iOS, control coming back:** `HostApp.onReturnAfterLeaving(leaveTimeout) { left -> … }` tells the SDK when the user is back after the app opened something outside itself (Settings, another app's URL scheme). The app has to leave first, then become active again: a system alert just dismissed also makes the app active without it ever leaving, so that alone doesn't count. If the app hasn't left within `leaveTimeout`, the open resolved without a real switch and the callback fires then with `left = false`. Fires at most once, on the main queue; the returned `ReturnWatch` can be `cancel()`led to stop waiting without being told. Main thread only.

`DeviceLock`, in the same module and callable from common code, is the phone's screen lock. An Android app can be shown over the lock screen, so before it shows something private it asks:

```kotlin
if (DeviceLock.isLocked() && !DeviceLock.requestUnlock()) return
```

- **`isLocked()`** says whether the phone is locked now. A phone with no screen lock is never locked.
- **`requestUnlock()`** suspends while Android shows its own unlock screen over `HostApp.currentActivity`, and gives true once the phone is unlocked. With a lock that needs no PIN, pattern or password, such as swipe, it unlocks at once. When the phone isn't locked it gives true at once, with nothing shown.
- **False** means the user backed out, or the system couldn't unlock. It's also false, with nothing shown and a warning in Core's log, when the app has no visible Activity, and on Android 7 (API 24 and 25), which can't be asked. Cancelling the caller's coroutine ends the wait; the unlock screen stays until the user is done with it.
- **iOS:** an app is never shown over the lock screen, so `isLocked()` is always false and `requestUnlock()` gives true at once.

`core-app` depends only on the Kotlin standard library, kotlinx-coroutines and Core logging and, on Android, AndroidX App Startup and AndroidX Activity for Settings result delivery. Hosts that use AndroidX need `android.useAndroidX=true`, as usual.

## Permissions (`core-permissions`)

In `com.lokalapps.sdk.core.permissions`, for `Permission.Microphone`, `Permission.Notifications` and `Permission.FullScreen`. Every function suspends and runs on the main thread itself.

- **`Permissions.state(permission)`** returns a `PermissionState`: `GRANTED`, `DENIED` (not granted, and the user can turn it on: `request` offers the OS dialog or a settings page, whichever applies) or `UNAVAILABLE` (the app isn't set up for it, so nothing can grant it: a fix in the app's build).
- **`Permissions.request(permission)`** is the only way to ask. It takes the one step the permission needs next, the OS dialog or a settings page, and returns the state afterwards. With a lambda, `request(permission) { step -> … }`, it asks the app before taking that step (below).

Core reports `UNAVAILABLE` as one non-fatal, `permission_unavailable`, with `permission`, `reason` and what's missing: `not_in_manifest` with `android_permission`, `not_in_info_plist` with `key`, or `module_missing` with `module`. It's reported once per permission and reason in a run, then only logged, since apps check states often.

### Asking: one step per request

A permission can need the OS dialog, a settings page, and a phone maker's own switch. At any moment exactly one of those is next, and `request` takes that one and nothing more:

```kotlin
val state = Permissions.request(Permission.Microphone)   // the dialog, or the settings page when the OS won't ask
```

Call it after the user chose to, such as with a tap, since the step can be a settings page. To explain the step first, pass a lambda. Core calls it once with the `PermissionStep` it's about to take, and takes it only on `true`:

```kotlin
val state = Permissions.request(Permission.FullScreen) { step ->
    showEducation(step)   // the app's own UI; returns the user's answer: true = go ahead, false = not now
}
```

`request` returns `GRANTED`, `DENIED` (something's still off: the next `request` offers what's left) or `UNAVAILABLE`. With nothing to do, it returns at once and the lambda isn't called. It never takes a step that changed while the app explained it.

A step is one of two shapes, so a field that doesn't apply doesn't exist:

| The step | What Core does on "go ahead" | What the app tells the user |
|---|---|---|
| `PermissionStep.ShowDialog` | Shows the OS dialog. | Why the app needs it. |
| `PermissionStep.OpenSettings` | Opens the page of `step.setting`, where the user turns it on. | "Make sure … is on". |

`step.setting` is typed by the permission you asked for, so a step never carries another permission's setting:

| Permission | `step.setting` | The page |
|---|---|---|
| `Permission.Microphone`, `Permission.Notifications` | `AppSettings` | The OS's own page for the app, which lists its permissions together. There's only one, so there's nothing to choose between. |
| `Permission.FullScreen` | `FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS` | "Allow full screen intents" (Android 14 and newer). |
| | `FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN` | "Show on Lock screen", in "Other permissions" (Xiaomi, Redmi, POCO). |
| | `FullScreenSetting.VIVO_LOCK_SCREEN_DISPLAY` | "Lock screen display", in i Manager (vivo, iQOO). |

A `when` over a permission's settings needs no `else`, and a setting Core adds later for one permission only touches code that asks for that permission. `Permission.entries` lists every permission, and `permission.name` is its name (`"MICROPHONE"`), for logs.

Both shapes have `step.permission`.

- **A maker's switch can be unreadable** on some Xiaomi and vivo ROM versions. Core then offers its page once without knowing whether it's off, so word that education as "make sure it's on", not "it's off".
- **Not every Xiaomi or vivo phone has the switch.** It's kept by an app of the maker's (MIUI's Security, vivo's permission manager or i Manager). A phone without that app, such as vivo's international builds, has no switch and no page for it: Core offers no step there, and Android's own setting decides.
- **More than one step:** a refused dialog leaves the settings page, and full screen on a Xiaomi or vivo phone can need Android's setting and then the maker's. Each `request` takes one, so the user's next tap takes the next. An app that wants one tap to carry on calls `request` again itself while it returns `DENIED` and the user agrees.
- **A step left as it was** is offered again by the next `request`: the app decides whether to ask again, and how often.
- **Leaving:** cancel the coroutine (a closed screen). A dialog or page already showing stays until the user answers it.
- **Swift** can't pass a suspending function: it passes a `PermissionGuide`, whose `onStep(step, decision)` answers through `decision.proceed()` or `decision.stop()` (the first answer counts). It tells the two shapes apart with `step as? PermissionStep.OpenSettings`, and Swift doesn't carry the setting's type through the guide, so it casts `setting` to `FullScreenSetting` itself.
- **Several requests:** one dialog or page shows at a time, for every SDK and the app. A request waiting on the step that's showing gets its answer instead of a second dialog.
- **Education text** is the app's, in its own words and languages, written where the app asks for each permission. For example:

```kotlin
// The microphone: the settings page is always the app's own, so there's nothing to choose between.
Permissions.request(Permission.Microphone) { step ->
    showEducation(when (step) {
        is PermissionStep.ShowDialog -> "Calls need the microphone so the other person can hear you."
        is PermissionStep.OpenSettings -> "The microphone is off. Open Settings and turn it on."
    })
}

// Full screen: no dialog exists, so each step names one of its own settings.
Permissions.request(Permission.FullScreen) { step ->
    showEducation(when (step) {
        is PermissionStep.ShowDialog -> "Allow calls to show when the phone is locked."
        is PermissionStep.OpenSettings -> when (step.setting) {
            FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS -> "Allow full screen notifications so calls show when the phone is locked."
            FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN -> "Make sure 'Show on Lock screen' is on, so calls show when the phone is locked."
            FullScreenSetting.VIVO_LOCK_SCREEN_DISPLAY -> "Make sure 'Lock screen display' is on, so calls show when the phone is locked."
        }
    })
}
```

- **Android:** the microphone and notifications (Android 13 and newer) are asked over the app's current screen by a see-through screen of Core's, so the app needn't pass permission results to Core; nothing is asked when no screen is in front. Android has no blocked state to read, so Core tells "refused for good" from the dialog and keeps it in a no-backup file per permission: a `ShowDialog` step can end without a dialog showing, and the next step is then `OpenSettings`. Notifications are granted when the app's notifications are on; before Android 13 there's no dialog, so the step is `OpenSettings`. Full screen has no dialog: on Android 14 and newer the user can turn it off, and before, the manifest decides. Xiaomi (with Redmi and POCO) and vivo (with iQOO) add their own "show on lock screen" switch, which Core reads too. Each step opens one page: Android 14's full-screen setting when it's off, or else the maker's permission page (MIUI's "Other permissions", vivo's i Manager), falling back to the app's info page. With both off, one request opens Android's and the next opens the maker's. Neither maker documents its switch, so a read can fail on some ROM versions. An unreadable switch doesn't block (the state stays `GRANTED`, though it may be off), but `request` still offers its page, as an `OpenSettings` step, until the user has been to it on this ROM build (Core keeps that in a no-backup file, and asks again after a ROM update). It's also reported once per run as `full_screen_vendor_unreadable`, with `vendor`, `switch`, `why` (`no_app_ops`, `method_blocked`, `no_provider`, `no_column`, `no_row`, `refused` or `failed`), and the phone's `manufacturer`, `model`, `rom_build`, `rom_incremental` and `sdk`. The app's manifest must list the permission (`RECORD_AUDIO`, `POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT`), or Android refuses without a prompt: it's `UNAVAILABLE` (`reason` `not_in_manifest`). Notifications are only unavailable on Android 13 and newer, when they're off.
- **iOS:** each prompt shows once, so after a refusal the step is `OpenSettings`. Asking for the microphone needs `NSMicrophoneUsageDescription` in the app's Info.plist, or iOS ends the app: without it, a microphone not asked for yet is `UNAVAILABLE` (`reason` `not_in_info_plist`). Notifications ask for alerts, sounds and badges. A settings step opens the app's page in Settings, and continues once the app has left for Settings and come back (iOS often restarts an app whose permission changed there; the next `request` picks up from then). Full screen is always granted.
- **iOS, permissions from optional modules:** App Store Connect asks every app whose binary calls a privacy-protected API for its Info.plist purpose string, even when the code never runs. So a permission whose iOS API needs one isn't answered by `core-permissions` but by an optional module beside it, which only an SDK that needs it brings: `core-permissions-microphone` for `MICROPHONE` (Calling brings it). Each module is listed in the host plugin's catalogue (`OptionalCoreModules`): when an SDK's contribution lists the module, the plugin adds its purpose string to Info.plist (an SDK's or the app's own text wins), pins it to the app's Core version, and writes `LokalCoreModules.install()` into the host's commonMain, which installs every listed module. Core's React Native package calls it at launch (`LokalCoreAppDelegateSubscriber`); a Compose Multiplatform app calls it at startup. An app that needs one for its own features names it: `lokalSdkHost { corePermissions(CorePermission.MICROPHONE) }` (each call adds to the last; app.json's `permissions` in React Native), which Core lists as the module `core-permissions/app`. A module in the app that nothing listed, say one an SDK depends on without listing it, has no description: the iOS Core check (`lokalCheckCoreApi<Target>`) names it and what brought it, as a failure, or a warning with `lokal.core.apiCheck=warn` (nothing with `off`). A module's `install()` (`MicrophonePermission.install()`) hands its code to `Permissions` through `Permissions.provide`, Core's `@CoreModuleApi`, hidden from Swift; an SDK may call it too, for apps without the host plugin. Until a module is installed, or in an app without it, its permission is `UNAVAILABLE` (`reason` `module_missing`). On Android, `install()` does nothing: Google Play reads permissions from the manifest, so `core-permissions` has every Android permission itself. Adding one: the `Permission` entry and its `iosModule` line, its Android code, the module under `features/permissions/`, and its catalogue entry.

### Which permissions get a module

A module is only worth it where having the code in an app can get the app rejected. Each one adds an artifact, a catalogue entry and an install step, and a missing module turns a working permission into `UNAVAILABLE`.

- **iOS:** a permission gets its own module when its iOS API needs an `NS…UsageDescription` purpose string. Apple's upload check (ITMS-90683) looks for those APIs in the binary, whether or not they run. So the microphone has one, and so would the camera, photos, location, contacts, Bluetooth or motion. A permission whose API needs no Info.plist key stays in `core-permissions`: notifications (`UNUserNotificationCenter` needs none) and full screen (there's no iOS API; it's always granted).
- **Android:** Google Play reads permissions from the manifest, not the code, so every permission's Android code stays in `core-permissions`. Core's manifests never declare a `<uses-permission>`. The SDK or app that needs one declares it (Calling declares `RECORD_AUDIO` and `USE_FULL_SCREEN_INTENT`). This matters most for `USE_FULL_SCREEN_INTENT`, which Play allows only for calling and alarm apps: declared by Core, it would be in every app.

## Test kit (`core-test-kit`)

Add it to an SDK's `commonTest` only. It is never part of `core-runtime`.

- `runSdkTest { logger -> }` runs a coroutine test with a fresh `RecordingLogger` installed and `Dispatchers.Main` on the test's scheduler, and puts both back afterwards.
- `RecordingLogger` records every log call, with its level, message, error, tag and extras.
- `jsonObjectOf`, `jsonOf` and `assertWireKeys` build JSON test data and check exact key sets.

## SDK producer utilities

`gradle-plugins/producer-tools` publishes `com.lokalapps.sdk.core:producer-tools`. It contains the `com.lokalapps.sdk.core.buildtools.producer.FetchXcFramework` task and has no host-plugin or Kotlin Gradle Plugin dependency. SDK builds add this library to their buildscript classpath, then register tasks with vendor-owned URLs, framework names, versions, output directories and, optionally, SHA-256 checksums. The archive is a zip. `frameworkName` is the directory to install: a name such as `Foo.xcframework`, found at any depth and required to be unique, or a path inside the archive such as `vendor-1.2.0/Pod` for a directory holding several frameworks. The task always logs the SHA-256 it computed, so a build log records what a published klib was compiled against; a pinned `checksum` is verified before anything is installed and buys reproducibility, not security, since the archive only feeds cinterop headers and the host's SwiftPM verifies the vendor framework an app links. It rejects unsafe paths and links and installs that directory for native binding generation. Gradle up-to-date checks avoid repeated downloads; build-cache storage is disabled because Gradle 8.13 restores symbolic links as ordinary files or directories.

Archive extraction and installation preserve framework symlinks and permissions on regular files. Symlink targets must stay within the installed framework. The archive must contain exactly one directory matching the configured framework name; macOS ZIP metadata under `__MACOSX` is ignored when selecting it. Missing or ambiguous matches fail before replacing the existing output.

The download accepts HTTP(S) and local `file:` URLs. These optional task properties all have defaults, so existing registrations continue to work:

| Property | Default | Purpose |
| --- | --- | --- |
| `connectTimeoutMillis` | `30_000` (30 seconds) | Maximum wait to connect |
| `readTimeoutMillis` | `120_000` (2 minutes) | Maximum wait for a response or the next body data |
| `downloadTimeoutMillis` | `900_000` (15 minutes) | Total download budget, including all attempts and backoff |
| `maxDownloadAttempts` | `5` | Maximum attempts, including the first request (1–10) |
| `retryDelayMillis` | `2_000` (2 seconds) | Initial retry delay, doubled after each failure: 30 seconds in all by default |

Timeouts must be positive; retry delay may be zero. Transient network failures, a connection dropped during the TLS handshake included, and HTTP 408, 429, 500, 502, 503 and 504 are retried within the total budget. HTTP `Retry-After` headers can increase the wait, but cannot extend that budget. Permanent HTTP errors, TLS validation failures, checksum mismatches and disk write failures stop immediately. Each attempt replaces any partial download. The task logs fetch and retry progress, with the cause of each failed attempt, without printing the download URL. The error it ends with names the last cause.

```kotlin
tasks.register<FetchXcFramework>("fetchVendorFramework") {
    // Configure downloadUrl, checksum, frameworkName, vendorVersion and outputDirectory.
    downloadTimeoutMillis.set(1_800_000) // Allow 30 minutes on slower networks.
    maxDownloadAttempts.set(2)
}
```

Installation first copies the complete framework into a temporary directory beside the destination. It then backs up the previous output and promotes the prepared replacement using filesystem moves. A copy failure leaves the previous output untouched; a promotion failure triggers rollback. If the filesystem also prevents rollback, the previous output is retained in a backup directory whose path appears in the error. This preserves existing output during ordinary I/O failures; an abrupt process exit during the swap can leave that backup requiring recovery.
