# @lokal-dev/react-native-core

The React Native (Expo) base for Lokal's Kotlin Multiplatform SDKs.

It does these things:

- **It holds the app's one Kotlin project.** Every Lokal SDK the app uses is built into it. On iOS that makes one framework with one copy of Core, so the SDKs share Core's state, such as the logger.
- **It sets the logger** that every Lokal SDK writes to, from TypeScript.
- **It checks and asks for permissions** (microphone, notifications, full screen), for the app and every Lokal SDK.
- **It says whether the phone is locked,** and asks the system to unlock it, for an app shown over Android's lock screen.
- **It passes Expo's new intents to Core** on Android, so an SDK's `HostApp.addIntentListener` hears every intent that opens or reaches a screen, including those Expo takes once React Native has loaded. An SDK's package needs no Expo hook of its own.

Each Lokal SDK's own React Native package (for example Calling's) builds on this one.

## Setup

It needs Expo SDK 54 or later, and on iOS a deployment target of 15.1 or later, which is Expo 54's and 55's own minimum. It has native code, so it runs in a build of the app, not in Expo Go.

Both minimums hold for the whole of a major version: only the next major can raise either.

The package is on npm:

```bash
npm install @lokal-dev/react-native-core
```

List it in `app.json`'s plugins **before** any Lokal SDK:

```json
{
  "expo": {
    "plugins": [
      ["@lokal-dev/react-native-core", { "useMavenLocal": false }]
    ]
  }
}
```

- `useMavenLocal` (default `false`): also look for Lokal's artifacts in Maven Local, for SDK builds published on this computer. Maven Local answers only for Lokal's own Maven groups (`com.lokalapps` and below), so nothing else in `~/.m2` can stand in for a real library.
- `permissions` (default none): permissions your app asks for itself whose iOS code is one of Core's optional modules, such as `["microphone"]`. An SDK that needs one adds it, so name one only for your own features. Core adds its Info.plist description (your own text in `ios.infoPlist` wins) and installs it at launch.
- `jsApiCheck` (default `"fail"`): what to do when a Lokal SDK package uses JS this package doesn't have. `"fail"` stops the prebuild and names what's missing. `"warn"` goes on, which is a dangerous workaround: the app fails when it runs that code, so use it only for a report you're sure is wrong. `"off"` doesn't check.
- `nativeApiCheck` (default `"fail"`): the same for Kotlin. Core's Gradle plugins check that each SDK's libraries find the Core API they use in the app's Core, on Android and iOS, and stop the build when one doesn't. `"warn"` builds anyway, and the app crashes when it reaches that code; `"off"` doesn't check. A React Native app sets it here: its Gradle properties are written at prebuild.
- `ios` (default none): `{ "minimumVersion": "16.0" }` tells Core the app's iOS deployment target. Leave it out: Core reads the target from the app's Xcode project, where `expo-build-properties` or Xcode set it. It's for an app whose project Core can't read it from (see Troubleshooting), and it's what `lokalSdkHost { ios { minimumVersion } }` is in a native app. It doesn't change the app's target, only what Core takes it to be, so keep it equal to the app's: above it, Xcode refuses to build the app with Core's package, and below it works only while it's still at least what every SDK's vendor packages need. It's the only setting `ios` takes, and it's optional: the Xcode project, the Info.plist, the framework's name and the schemes, which a native app gives in `lokalSdkHost { ios { } }`, aren't options here, since Core takes them from Expo's layout.

Then run `npx expo prebuild`. On iOS, the first prebuild builds the Kotlin framework, which takes a few minutes.

## The logger

```ts
import { LokalCore, LokalLogger } from '@lokal-dev/react-native-core';

const logger = LokalLogger.create();
logger.onDebug(({ message, forceLog }) => console.debug(message));
logger.onInfo(({ message }) => console.info(message));
logger.onWarn(({ message, tag }) => console.warn(tag, message));
logger.onError(({ message, error, tag }) => console.error(tag, message, error?.description));
logger.onNonFatal(({ message, error, extras }) => reportToCrashService(error, message, extras));

LokalCore.setLogger(logger); // Every Lokal SDK writes here now.
```

- **One logger for every SDK.** `LokalCore.setLogger(null)` stops logging for all of them.
- **Each listener returns a subscription.** Call `remove()` on it to stop.
- **`logger.destroy()`** frees the native logger. If it's the one set, logging stops.
- **Lines can come from any thread** on the native side; JS gets them as events, in order.
- **A JS reload drops the old runtime's loggers.** Make and set a new one, as the app does at startup.
- **`forceLog`** is true when the SDK asks for a line to be kept even if your app filters its level.
- **`tag`** is the SDK's own label for a line, such as the part of it the line is from, or null when it gave none. Every level but the non-fatal has one.
- **Errors** carry `type`, `message`, `description` and `stack`. The type is Java's name on Android (`java.lang.IllegalStateException`) and Kotlin's on iOS (`kotlin.Throwable`).
- **Setting a destroyed logger** throws `ERR_UNKNOWN_LOKAL_LOGGER`.
- **`LokalCore.setAppLinesPrinted(false)`** keeps the lines your app's own native code logs through Core's `Log` off the logger, errors too. Log listeners still get them, and non-fatals are still reported. SDK lines are unchanged.

## Permissions

Core's permissions, for the app and every Lokal SDK. A `PermissionState` is `GRANTED`, `DENIED` (not granted, and the user can turn it on) or `UNAVAILABLE` (the app isn't set up for it, so nothing can grant it: fix the app's build, below).

A permission can need the OS dialog, a settings page and a phone maker's own switch. At any moment exactly one of those is next, and a request takes that one and nothing more:

```ts
import { LokalCore } from '@lokal-dev/react-native-core';

const state = await LokalCore.requestPermission('MICROPHONE');   // the dialog, or the settings page when the OS won't ask
```

To explain the step first, pass a callback. Core calls it once with the step it's about to take, and takes it only on `true`:

```ts
const state = await LokalCore.requestPermission('FULL_SCREEN', async (step) => {
  if (step.action === 'SHOW_DIALOG') return true;   // full screen has no dialog
  // Your own screen says what to turn on; resolve with the user's answer: true = go ahead, false = not now.
  switch (step.setting) {
    case 'ANDROID_FULL_SCREEN_INTENTS': return showEducation('Allow full screen notifications.');
    case 'XIAOMI_SHOW_ON_LOCK_SCREEN': return showEducation('Make sure "Show on Lock screen" is on.');
    case 'VIVO_LOCK_SCREEN_DISPLAY': return showEducation('Make sure "Lock screen display" is on.');
  }
});
```

- **`requestPermission(permission, onStep?)`** takes at most one step and gives the state afterwards: `GRANTED` when everything's on, `DENIED` when something's still off (the next request offers what's left), or `UNAVAILABLE`. With nothing to do, it gives the state at once and the callback isn't called. Call it after the user chose to, such as with a tap, since the step can be a settings page.
- **More than one step:** a refused dialog leaves the settings page, and full screen on a Xiaomi or vivo phone can need Android's setting and then the maker's. Each request takes one, so the user's next tap takes the next.
- **A step** is one of two shapes, told apart by `action`, so TypeScript knows which fields exist:
  - `{ permission, action: 'SHOW_DIALOG' }`: Core shows the OS dialog.
  - `{ permission, action: 'OPEN_SETTINGS', setting }`: Core opens the page of `setting`, for the user to turn it on.
- **`setting`** is typed by the permission you asked for, so a step never carries another permission's setting. For `'MICROPHONE'` and `'NOTIFICATIONS'` it's always `'APP_SETTINGS'` (the OS's own page for the app), so there's nothing to choose between. For `'FULL_SCREEN'` it's a `FullScreenSetting`: `'ANDROID_FULL_SCREEN_INTENTS'` ("Allow full screen intents"), `'XIAOMI_SHOW_ON_LOCK_SCREEN'` ("Show on Lock screen") or `'VIVO_LOCK_SCREEN_DISPLAY'` ("Lock screen display"). On some Xiaomi and vivo ROM versions Core can't read the maker's switch, and offers its page once without knowing whether it's off: say "make sure it's on", not "it's off".
- **Types:** the callback's step is `PermissionStep<'FULL_SCREEN'>` and so on, worked out from the permission you pass. A plain `PermissionStep` is a step of any permission; check `step.permission` to narrow its `setting`.
- **`permissionState(permission)`** reads the state without asking.
- **One dialog or page at a time,** for every Lokal SDK and the app. A request waiting on the step that's showing gets its answer instead of a second dialog.
- **Permissions:** `MICROPHONE`; `NOTIFICATIONS` (a dialog on Android 13 and newer; before, only the settings page); `FULL_SCREEN` (no dialog: Android 14's setting, then Xiaomi's or vivo's own page, whichever is off; always granted on iOS). An unknown name rejects the promise.
- **Your app's setup:** Android's manifest must list the permission (`RECORD_AUDIO`, `POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT`); an SDK that needs one usually lists it. On iOS, asking for the microphone needs `NSMicrophoneUsageDescription` in Info.plist, or iOS ends the app. Without these, the permission is `UNAVAILABLE` and Core reports it.
- **The microphone on iOS** comes from Core's optional `core-permissions-microphone` module, which only an SDK that records audio (Calling) brings. App Store Connect asks every app containing the microphone's API for `NSMicrophoneUsageDescription`, so an app without such an SDK doesn't contain it. When an SDK brings it, Core's host plugin adds a default description to Info.plist (your own text wins) and Core installs the module at launch, before any JS runs. Without it, `MICROPHONE` is `UNAVAILABLE` on iOS (`app.json`'s `permissions` adds it for your own features).

## The phone's lock

An Android app can be shown over the lock screen. Before it shows something private there, it asks whether the phone is locked, and asks the user to unlock it:

```ts
import { LokalCore } from '@lokal-dev/react-native-core';

if (LokalCore.isDeviceLocked()) {
  const unlocked = await LokalCore.requestUnlock();
  if (!unlocked) return;
}
navigation.navigate('Wallet');
```

- **`isDeviceLocked()`** says whether the phone is locked now. A phone with no screen lock is never locked.
- **`requestUnlock()`** asks the system to unlock the phone and gives true once it's unlocked. Android shows its own unlock screen over the app. With a lock that needs no PIN, pattern or password, such as swipe, it unlocks at once. When the phone isn't locked it gives true at once, with nothing shown.
- **False** means the user backed out, or the system couldn't unlock. It's also false, with nothing shown, when the app has no screen to show the unlock screen over, and on Android 7, which can't be asked.
- **iOS:** an app is never shown over the lock screen, so `isDeviceLocked()` is always false and `requestUnlock()` gives true at once.

## How it builds

**The app's copy of the Kotlin project.** This package ships the project as a template (`kmp-host/`). Every prebuild copies it into the app, at `.lokal-kmp/host/`, and writes each SDK's Gradle plugin and Kotlin file into the copy's `build.gradle.kts`. Both platforms build that copy.

An app that depends on this package as a `file:` dependency gets a copy under `node_modules`, and `npm install` doesn't refresh that copy when the package changes: after changing this package, re-copy it (or reinstall it) in the app before `npx expo prebuild`.

**Android.** Prebuild adds the copy (`:lokal-kmp`) to the app's Gradle build and writes Core's settings and the SDKs' properties to `android/gradle.properties`: the Core version, Maven Local, the SDKs' Maven folders, `permissions`, `nativeApiCheck`, and `lokalSdkProjects=:lokal-kmp`. That last one tells Core's Android host plugin that every SDK's modules are declared in `:lokal-kmp`, so it configures no other project early: a React Native library whose build script waits for `:app`, as `@notifee/react-native`'s does, would make that circular. The app's Gradle build builds the copy, with the app's Kotlin version. Its outputs go to `android/build/lokal-kmp/`.

**Java version on Android.** The package's Android module sets no JVM target. It uses Expo's module DSL (`ModuleDefinition`, `OnCreate`, ...), which Kotlin inlines from `expo-modules-core`, so it can't target a lower Java version than Expo's module, and Expo's module sets none either. React Native's Gradle plugin sets Java 17 for both, unless the app changes it; whatever the app does then applies to both alike. Don't pin the `lokal-app-*` modules to a version of their own. The `:lokal-kmp` project targets Java 17, which a module at 17 or later can use.

**iOS.** The Kotlin project builds on its own, with Kotlin 2.4.10 (the SDKs' producer Kotlin: a Kotlin/Native compiler can't read klibs from a newer one), into one static XCFramework, `LokalSdkKmp`. It applies SKIE (0.10.16), which makes Kotlin's Flows, suspend functions and sealed classes usable from Swift. The framework exports Core's runtime and kotlinx-serialization-json, so Swift sees `JsonElement` and the like by their own names.

1. Prebuild writes the app's settings and the SDKs' properties to `.lokal-kmp/gradle.properties` and builds the framework once, from the copy.
2. Core's Gradle host plugin then adds a Swift package to the Xcode project, which links the framework, and a pre-action to the app's scheme.
3. Every Xcode build runs that pre-action, which rebuilds the framework when Kotlin changed: Debug for Debug builds, Release otherwise.
4. The Swift side of each Lokal package sees the framework to compile; the app links it once, through the Swift package.

Simulators: Apple Silicon only. Prebuild removes Intel (`x86_64`) from the app target's simulator builds.

**Generated files.** These are outputs, not source:

| Location | What |
|---|---|
| `android/`, `ios/` | Expo's native projects, with the Lokal wiring added |
| `.lokal-kmp/` | The app's copy of the Kotlin project (`host/`), the iOS build's settings, Gradle caches, the XCFramework and the Swift package. It ignores itself in git. |

## For Lokal SDK packages

What an SDK package imports from this package, from `@lokal-dev/react-native-core` or `@lokal-dev/react-native-core/plugin/build`, is this package's JS API. An SDK package ships compiled JS, so a name it imports that this package doesn't have isn't an error until the app runs that line. Two checks cover it:

- **At release**, the API is written to `api/react-native-core.api`, one line per declaration, and Core's release refuses a removed or changed line within a release line (`0.2.0` after `0.1.x`). A type is written out too, a line for each field of an object and each value a string can be: types are gone from compiled JS, but a renamed field still reads as `undefined` in an SDK package that's already built.
- **At prebuild**, Core's config plugin reads the JS of each of the app's packages that names this package as a peer, and looks up each name it imports, and each member it reads off `LokalCore` or a class, in the API file. It runs before any SDK package's own plugin. It checks that a name exists, not that its arguments still fit. `jsApiCheck` in the plugin's options sets what happens.

Name this package in `peerDependencies`, at any version (`"*"`): that's how the app gets one copy of it, and how the prebuild check finds the SDK package. The version is left out on purpose. An SDK package's JS, Swift and Kotlin are built on one Core, so an app whose Core is older than that, or on another line, is stopped by Core's Gradle plugins, which name both versions; an exact npm pin would also refuse the newer Cores of the line, which work.

An SDK's config plugin adds the SDK to the app's Kotlin project with `withLokalSdk`, passing app.json's values as Gradle properties:

```ts
import { withLokalSdk } from '@lokal-dev/react-native-core/plugin/build';

const withLokalCalling: ConfigPlugin<{ providers: string[] }> = (config, props) =>
  withLokalSdk(config, {
    name: '@lokal-app/react-native-calling',
    gradlePlugin: { id: 'com.lokalapps.callingsdk.lokal-calling', version: '0.26.0' },
    properties: { lokalCallingProviders: props.providers.join(',') },
  });
```

The SDK's package then has a Kotlin file, `kmp/lokal-sdk.gradle.kts`, that reads those properties and sets the SDK's block inside Core's `lokalSdkHost`:

```kotlin
import com.lokalapps.callingsdk.host.LokalCallingProvider
import com.lokalapps.callingsdk.host.calling
import com.lokalapps.sdk.core.buildtools.LokalSdkHostExtension

val codes = providers.gradleProperty("lokalCallingProviders").orNull.orEmpty()
the<LokalSdkHostExtension>().calling {
    providers = codes.split(',').filter(String::isNotBlank).map { LokalCallingProvider.valueOf(it.trim().uppercase()) }
}
```

- **`name`** is the SDK's npm package name. Core finds the package from the app by it: it reads the package's `kmp/lokal-sdk.gradle.kts` if there is one, and adds the package's `maven/` folder, if it ships one, to the builds' repositories. List both in the package's `files`.
- **`gradlePlugin`** is the SDK's Gradle Settings plugin, the one line a host names for the SDK. Core writes it, at this version, into the app's `android/settings.gradle` and into the Kotlin project's own settings for the iOS build, after Core's `com.lokalapps.sdk.core.settings`. That puts the SDK's jar on the settings classpath, where Core's host plugin finds the SDK's hook (a `LokalSdkHostAdapter` service) and nests the SDK's block into `lokalSdkHost`. The plugin is never applied to a project, and nothing else about the SDK is written into the app's Gradle files.
- **`properties`** are Gradle properties, one line each, written to `android/gradle.properties` and `.lokal-kmp/gradle.properties`. They carry app.json's values to the Kotlin file, because Gradle can't read app.json. Core's own (`lokalCoreVersion` and the like) are taken, and two SDKs can't set the same one. A key starts with a letter and may hold letters, digits, `_`, `.` and `-`. An empty value is kept. A property an SDK stops setting is removed on the next prebuild. A property the app's own `android/gradle.properties` already sets fails the prebuild, rather than being overwritten.
- **`maven/`** is the Maven folder an SDK's npm package may ship: its libraries and Gradle plugins at its version, copied in at pack time. Core ships none, since its own come from Lokal's Maven repository (`https://maven.getlokalapp.com`), which the config plugin adds to the Android plugin and library repositories and the iOS build has. Core lists each SDK's folder in the same places, before Maven Local and that repository. They reach the Kotlin project as the `lokalMavenRepositories` property, comma-separated, so the app's path can't hold a comma. An SDK that comes only from Maven Local ships none.
- **Android host.** Core puts its `com.lokalapps.sdk.core.host-android` on the app module: a `classpath` line in a `buildscript { }` block of its own in `android/build.gradle`, and an `apply plugin` line in `android/app/build.gradle`, which works wherever another config plugin has put its own lines. It finds every SDK's Android hook (a `LokalSdkHostAndroidAdapter` service) on the settings classpath and runs the contributors of the SDKs the app ships; an SDK without Android contributors costs nothing, and asks for nothing.
- **The Kotlin file** goes into the build script after Core's host plugin is applied: its imports at the top, the rest inside its own `run { }`, which starts with `val sdkPackageDir`, the SDK package's folder, for files the SDK ships next to its Kotlin (Payment's optional bridges). So the SDK's options come only from its block, and the file is plain Kotlin that an IDE can check. Core's host plugin is applied by ID from the buildscript classpath, so Gradle makes no `lokalSdkHost { calling { } }` shortcut there; reach the block through `the<LokalSdkHostExtension>()` and the SDK's own `calling { }` function, as above. The function lives in the SDK's host SPI jar, on the settings classpath, so the import resolves.
- **Why it's pasted into the build script:** a separately applied script (`apply(from = …)`) can't see the SDK's classes.
- **Order.** `@lokal-dev/react-native-core` must come first in `app.json`'s plugins; `withLokalSdk` fails clearly otherwise.
- **The lowest iOS.** Core runs on iOS 15.1 and later, and keeps that number once, as `lokalCoreSdk.iosMinimum` in its `package.json`. An SDK's pod reads it there, so it never asks for less than Core, or for another number:

  ```ruby
  require 'json'
  core = Dir.chdir(__dir__) { JSON.parse(File.read(`node --print "require.resolve('@lokal-dev/react-native-core/package.json')"`.strip)) }

  Pod::Spec.new do |s|
    s.platforms = { :ios => core['lokalCoreSdk']['iosMinimum'] }
    # ...
  end
  ```

  Core's host plugin reads the app's deployment target from its Xcode project at prebuild, and fails it for an app below Core's minimum. An SDK whose pod asked for more than the app has would be left out of the app by Expo, without a word, so an SDK's pod asks for Core's minimum and no more.
- **Native code.** On Android, the SDK's Expo module depends on `project(':lokal-dev-react-native-core')`, which brings the Kotlin project and the JSON and JS helpers. On iOS, its podspec depends on the `LokalReactNativeCore` pod and adds the framework's search paths, like this package's `ios/LokalReactNativeCore.podspec`. Its Swift imports `LokalSdkKmp` and `LokalReactNativeCore`.
- **Exports.** The iOS framework exports only Kotlin classes that an SDK's API uses. For example, `KotlinIllegalStateException` isn't there unless an API uses it; `KotlinThrowable` always is.

### Native objects in JS

An SDK that hands JS long-lived native objects, such as Calling's calls, gives JS an ID for each and keeps one JS object per ID:

- **Native, `JsObjects<T>`** (Kotlin and Swift) gives each object one ID, by identity, and finds it again by that ID. `id(value, onNew)` runs `onNew` the first time, for example to start sending the object's changes. `release(id)` forgets it, when the SDK decides; the SDK then tells JS with its own event.
- **TS, `JsObjectCache<T>`** keeps one JS object per ID: `getOrCreate(id, create)`, `get(id)`, and `release(id)` on the SDK's event.

When to release, and which changes to send, stay the SDK's. Calling's `CallRegistry` releases a call once it has ended and is no longer the current call.

### Deep links

An SDK that opens the app through a deep link, such as Calling's `callUrl`, uses two helpers from `@lokal-dev/react-native-core/plugin/build` in its config plugin:

- **`readDeepLink(value, label)`** checks app.json's value: lowercase `scheme://host[/path]`, with no query, since the SDK adds its own. It returns the parts, or undefined when the option isn't set, and throws naming `label`.
- **`setDeepLink(manifest, key, link)`** (Android, inside `withAndroidManifest`) writes the link to the application's meta-data `key`, where the SDK reads it with Core's `HostApp.manifestValue(key)`, and adds a VIEW filter for it to the main activity. Without `link`, both go. A prebuild without `--clean` keeps the last manifest, so the filter for the link recorded under `key` is removed first; filters the app added itself stay.

### JSON helpers

Backend JSON crosses the bridge as plain JS objects. The SDK packages convert it with these:

| Where | Helper | What |
|---|---|---|
| Android (Kotlin) | `Map<String, Any?>.toJsonObject()`, `Any?.toJsonElement()` | A JS object or value as Kotlin JSON. JS sends every number as a double; whole numbers in JS's safe range go back to integers, so the backend gets `42`, not `42.0`. |
| Android (Kotlin) | `JsonObject.toBridgeMap()`, `JsonElement.toBridgeValue()` | Kotlin JSON as a JS object or value. |
| iOS (Swift) | `BridgeJson.text(from:)` | A JS value as JSON text, for an SDK's `fromJson(text)`. |
| iOS (Swift) | `BridgeJson.property(_:of:)`, `BridgeJson.value(fromKotlin:)` | A Kotlin object's JSON property (such as `metadata`), or a Kotlin JSON value held as `Any`, as a JS value. |
| Kotlin, for Swift | `LokalBridgeJson.parse(text)`, `LokalBridgeJson.toText(json)` | JSON text to and from a Kotlin JSON value, typed `Any`. |

**On iOS, never take a Kotlin JSON value under its type.** A `JsonObject` is also a `Map`, so Swift sees it as `[String: JsonElement]` and converts it at once. A nested object inside it arrives as a dictionary, not a `JsonElement`, and the app aborts (`swift_dynamicCastFailure`). So:

- **To Kotlin,** pass JSON as text, to APIs that take text.
- **From Kotlin,** read JSON properties with `BridgeJson.property(_:of:)`, which uses key-value coding and skips Swift's conversion.
- **A Kotlin API that takes or returns `JsonObject`** can't be used from Swift with nested JSON. It needs a text form in Kotlin.

### Asking JS

An SDK's native code sometimes needs the app's JS, for example to fetch connect data or tokens from the app's backend. It may need it before JS runs (a push started the app) or while JS reloads. Core carries these questions, so the SDK's own module needs no events or functions for them:

- **Native, `JsQuestions(key)`** (Kotlin and Swift), one per kind of question, made at app start, once: a second one for a key fails at once, as its asks would only time out. `key` names it to JS, such as `calling.connectRequest`. `ask(payload)` starts React Native without a screen if it isn't running (Android; on iOS a push launches it with the app), waits for JS to answer this key, sends JS the question, and waits for the answer, up to 30 s each time. The payload is a map for the SDK's TS; records are fine on Android, and on iOS use `toDictionary()`. Kotlin's `ask` suspends and returns JS's data, or null; Swift's takes a `finish` callback. Anything that isn't an answer fails with `JsAnswerException` (Kotlin) or `JsAnswerError` (Swift), never a cancellation, so the SDK treats it as a failed backend. A cancellation or timeout the SDK sets around `ask` stays its own.
- **`onJsFunction`**, the constructor's callback, hears whether JS can answer: false when the app removed its function; true when it set one, and while JS may still set it: when the questions are made, before JS runs, and when JS went away. So the SDK sets its stand-in providers there, and making its questions at app start is all its setup.
- **Optional questions,** `JsQuestions(key, optional = true)` in Kotlin and `JsQuestions(key:optional:)` in Swift, are for a function an app may never set, such as a handler JS can add. Before JS runs, native can't know whether this app has one: waiting would make every app without one wait out the time, and not waiting would skip the one that has it. So an optional question hears what JS did last: when it's made and when JS goes away, `onJsFunction` gets whether JS had a function for the key when it last called `answerQuestions` for it. Core keeps that across launches, in a file of its own on Android and its own defaults suite on iOS. Nothing kept yet means false. An app that set the function once, and whose next version never calls `answerQuestions` for that key, keeps the last answer, true, until it calls it with null.
- **App start.** Make the questions in the package's launch hook, before any JS runs, so a push that wakes the app finds the stand-ins. On Android that's a subclass of Core's `SdkInitializer` with `start` and `dependencies()`, declared in the package's manifest as App Startup meta-data; no Expo `Package` and no lint setting are needed. On iOS, subclass `LokalSdkAppDelegateSubscriber`, override `appDidLaunch`, and list the subclass under `appDelegateSubscribers` in `expo-module.config.json`. Calling's hooks are one line each: they touch `JsProviders`.
- **TS, `LokalCore.answerQuestions(key, answerer)`** answers the key: the answerer gets the payload and returns JS's data, or null. Throwing tells native it failed. Null stops answering. It returns false when no native code asks the key.
- **When JS goes away,** Core's module fails every question JS was asked, and new ones wait for the next JS. A late or second answer is ignored.

Calling is the example: `JsProviders` asks `calling.connectRequest` and `calling.credentials`, and `Calling.ts` answers them with the app's functions.

## Troubleshooting

- **`pod install` fails with "Unicode Normalization not appropriate for ASCII-8BIT".** CocoaPods on Ruby 3.4 needs a UTF-8 locale. Run `export LANG=en_US.UTF-8`, then prebuild again (or `cd ios && pod install`).
- **iOS prebuild fails with "The app's iOS deployment target is …, and … needs iOS … or later".** Core runs on iOS 15.1 and later. Raise the app's target with the `expo-build-properties` plugin (`{ "ios": { "deploymentTarget": "15.1" } }`), then run prebuild again.
- **iOS prebuild fails with "Can't read the app's iOS deployment target".** The app target's `IPHONEOS_DEPLOYMENT_TARGET` isn't a plain version: it's a variable such as `$(MIN_IOS)`, or written for some SDKs only. The project Expo's prebuild generates always has a plain one, so this is a project edited by hand. In Xcode, on the app target's Build Settings, give iOS Deployment Target one plain version, and remove any line of it written for one SDK: `expo-build-properties` changes the plain setting only, and leaves such a line where it is. Or tell Core the target with the plugin's `ios.minimumVersion` option, and leave the project as it is.
- **The app fails at start with "its native module … isn't in this build of the app".** The app was built before the package was installed, or is running in Expo Go. Run `npx expo prebuild` and build the app again. On iOS, check that `pod install` lists `LokalReactNativeCore`.
- **Android: `Cannot inline bytecode built with JVM target 21 into bytecode that is being built with JVM target 17`, in a `lokal-dev-*` module.** Something in the build gives Expo's modules one Java version and the Lokal modules another. With this version, the Lokal modules take theirs from the build; look for a rule in the app's Gradle files, or a config plugin, that sets a JVM target or toolchain for some modules only, and apply it to all or none.
- **Android: `Circular referencing during evaluation for project ':app'`.** Prebuild again: `android/gradle.properties` needs `lokalSdkProjects=:lokal-kmp`, which this package writes. Without it, Core's Android host plugin configures every project the app depends on, and a library that waits for `:app` makes that circular.
- **Android: `Lokal SDKs: :app ships ..., but Core didn't add its Android setup`.** An SDK module is in the app, but neither `:app` nor `:lokal-kmp` declares it: another project in the build does, or it comes in only through another library. Core didn't set it up, and the app would fail at runtime. The message names who declares it. Add the SDK through its own package in `app.json`, which declares it in `:lokal-kmp`, and prebuild again.

## Developing this package

The package lives in `react-native/`, beside `kmp/` in the `lokal-core-mobile` repo. It takes Core from Maven, by version, so it doesn't need Core's sources. From the project's root:

```bash
npm install
```

```bash
npm --workspace @lokal-dev/react-native-core test
```

The tests check the config plugin's edits, and that `api/react-native-core.api` matches the built declarations. After a deliberate change to what the package exports, write it again and commit it:

```bash
npm --workspace @lokal-dev/react-native-core run api:update
```

The test app in `expo-consumer/` sets a logger and has a button for each level; a test-only module (`modules/core-log-probe`) writes to Core's log the way an SDK does.

```bash
cd expo-consumer && npx expo prebuild && npx expo run:android
```

The package is released with Core, at the same version: `scripts/release-core.sh <version>` from the repo's root. Once Core at that version is in Lokal's Maven repository (the package ships no Core artifacts; an app's build takes them from there), the last job of `.github/workflows/publish-core.yml` publishes the package to npm from GitHub.
