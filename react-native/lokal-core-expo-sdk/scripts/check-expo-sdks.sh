#!/usr/bin/env bash
# Checks the package on each Expo SDK it supports: packs it as npm would publish it, installs that in a new app made
# from Expo's template for the SDK, and runs `expo prebuild` for Android and iOS. That shows the package installs
# beside that Expo (peerDependencies), that the config plugin runs on that Expo's templates, and that it leaves Core's
# host project in the app. On iOS, prebuild also builds Core's Kotlin framework for the app, with Core's Gradle
# plugins, which read the template's Xcode project and write to it; that needs a Mac. It doesn't build the app.
#
#   scripts/check-expo-sdks.sh             every SDK from the lowest supported to the test app's
#   scripts/check-expo-sdks.sh --lowest    the lowest only
#   scripts/check-expo-sdks.sh --newest    the newest only
#   scripts/check-expo-sdks.sh 54 55       these SDKs
#
# --android-build, before any of those, also builds each app for Android (a debug build, for one ABI) and runs the
# bridge's Kotlin unit tests in it (android/src/test, which the npm package leaves out, so they're copied in). A
# prebuild only writes the Android project: this is what runs Gradle on it, with Core's settings and Android host
# plugins, the app's Kotlin project and the bridge's Kotlin, none of which is compiled anywhere else. It's slow, so CI
# asks for it on the newest SDK only. It needs the Android SDK (ANDROID_HOME).
#
# The lowest is the `expo` range in package.json. The test app (../expo-consumer) is on the newest. CI checks those
# two when a change merges, each in a job of its own: the lowest is where using something new breaks, and the newest
# is where Expo's template changed last. A release checks them all, before it sets its version
# (scripts/release-core.sh).
#
# The framework is built from this repository's Core, not a published one: on a Mac the check first builds Core
# (kmp/) into a Maven Local folder of its own, and the apps take Core from there (the plugin's useMavenLocal). So a
# change to Core's Gradle plugins or runtime is checked here before it's released, and the check is the same whether
# the package's version is published yet or not. Maven Local comes before Lokal's Maven repository in the app's
# builds, so this Core is the one used even at a version that is published. ~/.m2 is neither read nor written.
# A Linux machine can't build for iOS: there iOS is left out, with a line that says so, and Core is built only for
# --android-build.
set -euo pipefail

package="$(cd "$(dirname "$0")/.." && pwd)"
consumer="$package/../expo-consumer"
kmp="$package/../../kmp"

# The file's path goes to Node as an argument: in the script's text, a quote in a folder's name would end the string.
major() { node -p "(/\\d+/.exec(require(process.argv[1]).$2) || [])[0] || ''" "$1"; }

usage() { echo "usage: scripts/check-expo-sdks.sh [--android-build] [--lowest | --newest | <sdk>...]" >&2; exit 2; }

android_build=false
if [ "${1:-}" = --android-build ]; then
  android_build=true
  shift
fi

if [ "$#" -gt 0 ] && [[ $1 != --* ]]; then
  sdks=("$@")
  for sdk in "${sdks[@]}"; do [[ $sdk =~ ^[0-9]+$ ]] || usage; done
else
  [ "$#" -le 1 ] || usage
  lowest="$(major "$package/package.json" peerDependencies.expo)"
  newest="$(major "$consumer/package.json" dependencies.expo)"
  if [ -z "$lowest" ] || [ -z "$newest" ] || [ "$lowest" -gt "$newest" ]; then
    echo "Can't tell which Expo SDKs to check: the package's lowest is '$lowest', and the test app is on '$newest'." >&2
    exit 1
  fi
  sdks=()
  case "${1:-}" in
    '') for ((sdk = lowest; sdk <= newest; sdk++)); do sdks+=("$sdk"); done ;;
    --lowest) sdks=("$lowest") ;;
    --newest) sdks=("$newest") ;;
    *) usage ;;
  esac
fi

platform=all
core="$(node -p "require(process.argv[1]).version" "$package/package.json")"
if [ "$(uname)" != Darwin ]; then
  platform=android
  echo "Not a Mac: checking Android only."
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# Core as this repository has it, for the apps' builds. maven.repo.local is where Gradle's Maven Local is: set for the
# publishing here, and through GRADLE_OPTS for the Gradle builds: the one each prebuild starts, and the Android app's.
from_tree=false
if [ "$platform" = all ] || $android_build; then
  from_tree=true
  maven_local="$work/m2"
  if [[ $maven_local =~ [[:space:]] ]]; then
    echo "The temporary folder's path has a space ($maven_local), which GRADLE_OPTS can't carry. Set TMPDIR to one without." >&2
    exit 1
  fi
  echo "Building this repository's Core $core for the apps"
  (cd "$kmp" && ./gradlew publishToMavenLocal -Dmaven.repo.local="$maven_local" --console=plain -q)
  built="$maven_local/com/lokalapps/sdk/core/core-runtime/$core/core-runtime-$core.pom"
  if [ ! -f "$built" ]; then
    echo "Core's build left no $built: the package is $core, and kmp/gradle.properties must name the same version." >&2
    exit 1
  fi
  export GRADLE_OPTS="${GRADLE_OPTS:-} -Dmaven.repo.local=$maven_local"
fi

echo "Packing the package"
(cd "$package" && npm pack --silent --pack-destination "$work" > /dev/null)
tarball="$(ls "$work"/*.tgz)"

# The apps first, one at a time: npx puts create-expo-app in a folder they'd all write to at once.
for sdk in "${sdks[@]}"; do
  app="$work/app$sdk"
  (cd "$work" && npx --yes create-expo-app@latest "app$sdk" --template "blank-typescript@sdk-$sdk" --no-install --yes > /dev/null)

  # Core's plugin, and the two names prebuild would otherwise ask for.
  node -e '
    const fs = require("fs");
    const file = process.argv[1] + "/app.json";
    const config = JSON.parse(fs.readFileSync(file, "utf8"));
    config.expo.ios = { ...config.expo.ios, bundleIdentifier: "com.example.expocheck" };
    config.expo.android = { ...config.expo.android, package: "com.example.expocheck" };
    // With Core from the Maven Local folder built above, where there is one.
    const core = process.argv[2] === "true" ? ["@lokal-dev/react-native-core", { useMavenLocal: true }] : "@lokal-dev/react-native-core";
    config.expo.plugins = [...(config.expo.plugins || []), core];
    fs.writeFileSync(file, JSON.stringify(config, null, 2));
  ' "$app" "$from_tree"
done

# Then every app's packages at the same time, which is most of the wait. With the app's own dependencies: npm fails
# here if the package's peerDependencies refuse this Expo.
echo "Installing in a new app on Expo SDK ${sdks[*]}"
installs=()
for sdk in "${sdks[@]}"; do
  (cd "$work/app$sdk" && npm install --no-audit --no-fund --silent "$tarball" > "$work/install$sdk.log" 2>&1) &
  installs+=("$!")
done
failed=false
for i in "${!sdks[@]}"; do
  if ! wait "${installs[$i]}"; then
    echo "Expo SDK ${sdks[$i]}: npm couldn't install the package:" >&2
    cat "$work/install${sdks[$i]}.log" >&2
    failed=true
  fi
done
! $failed || exit 1

for sdk in "${sdks[@]}"; do
  echo
  echo "Expo SDK $sdk"
  app="$work/app$sdk"
  installed="$(major "$app/node_modules/expo/package.json" version)"
  if [ "$installed" != "$sdk" ]; then
    echo "Expo's template for SDK $sdk installed Expo $installed." >&2
    exit 1
  fi

  (cd "$app" && CI=1 npx expo prebuild --clean --no-install --platform "$platform")

  # Core's host project, for both platforms, and the app's settings for it where each platform's half writes them.
  made=(.lokal-kmp/host/build.gradle.kts .lokal-kmp/host/src/commonMain android/gradle.properties)
  [ "$platform" = android ] || made+=(.lokal-kmp/gradle.properties)
  for file in "${made[@]}"; do
    if [ ! -e "$app/$file" ]; then
      echo "Expo SDK $sdk: prebuild left no $file in the app." >&2
      exit 1
    fi
    case "$file" in *gradle.properties)
      if ! grep -q '^lokalCoreVersion=.' "$app/$file"; then
        echo "Expo SDK $sdk: $file has no Core version." >&2
        exit 1
      fi
    esac
  done
  also=
  if $android_build; then
    echo "Expo SDK $sdk: building the Android app and running the bridge's tests"
    # The package's own tests, into the copy of it the app installed: Gradle builds the bridge from there.
    cp -R "$package/android/src/test" "$app/node_modules/@lokal-dev/react-native-core/android/src/test"
    # One ABI: the app's native code is React Native's, and building it four times over shows nothing more.
    (cd "$app/android" && ./gradlew :app:assembleDebug :lokal-dev-react-native-core:testDebugUnitTest \
      -PreactNativeArchitectures=arm64-v8a --console=plain -q)
    also=", built for Android, bridge tests passed"
  fi
  echo "Expo SDK $sdk: installed and prebuilt ($platform)$also"
done
