pluginManagement { repositories { google(); gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "LokalCoreSDK"

// Keep settings, KMP/iOS host and Android host classpaths independent.
include(":gradle-plugins:settings-spi")
include(":gradle-plugins:settings-plugin")
// What both host plugins check in an app: Gradle API only, no Kotlin or Android plugin types.
include(":gradle-plugins:usage-check")
include(":gradle-plugins:host-spi")
include(":gradle-plugins:host-plugin")
include(":gradle-plugins:host-android-spi")
include(":gradle-plugins:host-android-plugin")

// SDK producer utilities have no host-plugin or Kotlin Gradle Plugin dependency.
include(":gradle-plugins:producer-tools")

// Shared runtime modules publish independently of Gradle tooling.
include(":runtime:core-logging")
project(":runtime:core-logging").projectDir = file("features/logging/runtime")
include(":runtime:core-settings")
project(":runtime:core-settings").projectDir = file("features/settings/runtime")
include(":runtime:core-images")
project(":runtime:core-images").projectDir = file("features/images/runtime")
include(":runtime:core-permissions")
project(":runtime:core-permissions").projectDir = file("features/permissions/runtime")

include(":runtime:core-identity", ":runtime:core-runtime", ":runtime:core-app")
project(":runtime:core-identity").projectDir = file("runtime/identity")
project(":runtime:core-app").projectDir = file("runtime/app")
project(":runtime:core-runtime").projectDir = file("runtime/core")
include(":compiler-plugins:logging-compiler-plugin", ":gradle-plugins:producer-plugin")

// Logging owns both pieces physically; published build/runtime artifacts stay independent.
// Gradle 9 needs every project directory to exist: the compiler plugins live under features/.
project(":compiler-plugins").projectDir = file("features")
project(":compiler-plugins:logging-compiler-plugin").projectDir = file("features/logging/compiler-plugin")

// Optional runtime modules: kept outside :runtime, so core-runtime and the host plugin's runtime bundle never include
// them. An app gets one only through the SDK that needs it. Each holds an iOS API that App Store Connect asks every app
// containing it to describe in its Info.plist; Core's host plugin adds that description (OptionalCoreModules).
include(":core-permissions-microphone")
project(":core-permissions-microphone").projectDir = file("features/permissions/microphone")

// Test helpers for SDK tests. Kept outside :runtime so the runtime bundle never ships them to apps.
include(":core-test-kit")
project(":core-test-kit").projectDir = file("test-kit")

// The React Native package's Kotlin, built and tested against this build's Core. Not published.
include(":react-native-host-tests")
