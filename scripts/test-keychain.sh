#!/usr/bin/env bash
# Runs Core's Keychain tests against a real Keychain, on a booted iOS simulator.
#
#   scripts/test-keychain.sh
#
# SdkSecrets keeps an SDK's secrets in the Keychain on iOS. `./gradlew test` can't check that: the simulator gives a
# test program no Keychain, so KeychainVaultTest passes there without checking anything. The Keychain answers a
# program that is an app, with an app's identifier. This gives the settings module's test program one, wraps it in a
# bare app, installs that on the booted simulator and runs KeychainVaultTest in it.
#
# Run it after a change to SecretVault.ios.kt, and before a release. It needs Xcode and a booted simulator
# (`xcrun simctl boot "iPhone 17 Pro"`). The app it installs, com.lokalapps.sdk.core.keychain-test, is removed again.
set -euo pipefail

BUNDLE_ID='com.lokalapps.sdk.core.keychain-test'
repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
fail() { echo "test-keychain: $*" >&2; exit 1; }

device="$(xcrun simctl list devices booted | sed -n 's/.*(\([0-9A-F-]\{36\}\)) (Booted).*/\1/p' | head -1)"
[ -n "$device" ] || fail "no booted simulator. Boot one first: xcrun simctl boot \"iPhone 17 Pro\""

work="$(mktemp -d)"
trap 'rm -rf "$work"; xcrun simctl uninstall "$device" "$BUNDLE_ID" > /dev/null 2>&1 || true' EXIT

# What Xcode gives a simulator app: its identifier and its own Keychain group, as a property list and in DER.
cat > "$work/entitlements.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>application-identifier</key><string>LOKALTEST1.$BUNDLE_ID</string>
<key>keychain-access-groups</key><array><string>LOKALTEST1.$BUNDLE_ID</string></array>
</dict></plist>
PLIST
xcrun derq query -f xml -i "$work/entitlements.plist" -o "$work/entitlements.der" --raw

echo "== Building the test program"
(cd "$repo_dir/kmp" && ./gradlew :runtime:core-settings:linkDebugTestIosSimulatorArm64 "-PkeychainTestEntitlements=$work" --console=plain -q)

app="$work/KeychainTest.app"
mkdir "$app"
cp "$repo_dir/kmp/features/settings/runtime/build/bin/iosSimulatorArm64/debugTest/test.kexe" "$app/KeychainTest"
cat > "$app/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>$BUNDLE_ID</string>
<key>CFBundleExecutable</key><string>KeychainTest</string>
<key>CFBundleName</key><string>KeychainTest</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>1</string>
<key>CFBundleShortVersionString</key><string>1.0</string>
<key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
<key>MinimumOSVersion</key><string>16.0</string>
<key>UIDeviceFamily</key><array><integer>1</integer></array>
<key>CFBundleSupportedPlatforms</key><array><string>iPhoneSimulator</string></array>
<key>DTPlatformName</key><string>iphonesimulator</string>
<key>LSRequiresIPhoneOS</key><true/>
</dict></plist>
PLIST
codesign --force --sign - "$app" 2> /dev/null

echo "== Running KeychainVaultTest on simulator $device"
xcrun simctl install "$device" "$app"
# The program is the app: it runs the tests, prints their results and exits. Nothing else ends `launch --console`.
output="$work/output.txt"
xcrun simctl launch --console-pty "$device" "$BUNDLE_ID" '--ktest_filter=*KeychainVaultTest*' > "$output" 2>&1 &
launch=$!
for _ in $(seq 1 60); do
    grep -qE '^\[  (PASSED|FAILED)  \]' "$output" && break
    sleep 1
done
kill "$launch" 2> /dev/null || true
wait "$launch" 2> /dev/null || true

grep -E '^\[ +(OK|FAILED|PASSED) +\]|AssertionError|no Keychain here' "$output" || true
if grep -q 'no Keychain here' "$output"; then fail "the tests found no Keychain, so nothing was checked"; fi
if grep -qE '^\[  FAILED  \]' "$output"; then fail "the Keychain tests failed; the full output is above"; fi
grep -qE '^\[  PASSED  \] [1-9]' "$output" || { cat "$output"; fail "the tests didn't finish"; }
echo
echo "The Keychain tests passed on a real Keychain."
