#!/usr/bin/env bash
# Checks the package on each Expo SDK it supports: packs it as npm would publish it, installs that in a new app made
# from Expo's template for the SDK, and runs `expo prebuild` for Android and iOS. That shows the package installs
# beside that Expo (peerDependencies), that the config plugin runs on that Expo's templates, and that it leaves Core's
# host project in the app. On iOS, prebuild also builds Core's Kotlin framework for the app, which reads the
# template's Xcode project; that needs a Mac. It doesn't build the app.
#
#   scripts/check-expo-sdks.sh             every SDK from the lowest supported to the test app's
#   scripts/check-expo-sdks.sh --lowest    the lowest only
#   scripts/check-expo-sdks.sh --newest    the newest only
#   scripts/check-expo-sdks.sh 54 55       these SDKs
#
# The lowest is the `expo` range in package.json. The test app (../expo-consumer) is on the newest. CI checks those
# two when a change merges, each in a job of its own: the lowest is where using something new breaks, and the newest
# is where Expo's template changed last. A release checks them all, before it sets its version
# (scripts/release-core.sh).
#
# The framework is built from Core in Lokal's Maven repository, at the package's version. The pull request that
# releases a version sets it before it's published, and a Linux machine can't build for iOS: in both cases iOS is
# left out, with a line that says so.
set -euo pipefail

package="$(cd "$(dirname "$0")/.." && pwd)"
consumer="$package/../expo-consumer"
. "$package/../../scripts/lokal-maven.sh"

# The file's path goes to Node as an argument: in the script's text, a quote in a folder's name would end the string.
major() { node -p "(/\\d+/.exec(require(process.argv[1]).$2) || [])[0] || ''" "$1"; }

usage() { echo "usage: scripts/check-expo-sdks.sh [--lowest | --newest | <sdk>...]" >&2; exit 2; }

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
else
  # 404 is a version that isn't published. Anything else but 200 is the network, which mustn't pass for that.
  status="$(curl --silent --head --location --output /dev/null --write-out '%{http_code}' "$(core_pom_url "$core")" || true)"
  case "$status" in
    200) ;;
    404)
      platform=android
      echo "Core $core isn't in Lokal's Maven repository, as before its release: checking Android only."
      ;;
    *)
      echo "Couldn't ask Lokal's Maven repository for Core $core (HTTP $status). Run this again." >&2
      exit 1
      ;;
  esac
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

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
    config.expo.plugins = [...(config.expo.plugins || []), "@lokal-dev/react-native-core"];
    fs.writeFileSync(file, JSON.stringify(config, null, 2));
  ' "$app"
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
  echo "Expo SDK $sdk: installed and prebuilt ($platform)"
done
