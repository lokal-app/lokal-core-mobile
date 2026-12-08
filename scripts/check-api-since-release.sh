#!/usr/bin/env bash
# Checks Core's public API against the last final release.
#
#   scripts/check-api-since-release.sh <version>
#
# Within a line (0.<minor> before 1.0, the major version after) Core only adds API: an SDK built on an earlier release
# of the line runs on a later one, and Core's host plugins let apps pair them on that promise. This compares the API
# dumps with those of the last final release's tag before HEAD (core-v* or react-native-core-v*), uncommitted changes
# included: Kotlin's (kmp/**/api/, which checkKotlinAbi keeps in step with the code) and the React Native package's JS
# (react-native/lokal-core-expo-sdk/api/, which the package's tests keep in step). A removed or changed line fails,
# unless <version> starts a new line. A changed line shows as removed, so a compatible change to a line, such as a
# class gaining a supertype, needs a new line too.
#
# A pre-release (1.0.0-rc.1) promises nothing, and isn't compared with: what a release candidate shows to be wrong can
# still be put right, until the version is final. So SDKs are released on final versions of Core only. The host
# plugins count a pre-release as part of its line, and would pair an SDK built on one with a later Core unchecked.
#
# scripts/release-core.sh and scripts/release-rn.sh run it before they change anything. CI runs it on every change
# to main (.github/workflows/ci.yml), with the version main has, so a pull request that takes API away fails there
# and not at the next release.
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_dir"

version=${1:-}
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] || { echo "usage: scripts/check-api-since-release.sh <version>" >&2; exit 2; }

line_of() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    if [ "${BASH_REMATCH[1]}" = 0 ]; then echo "0.${BASH_REMATCH[2]}"; else echo "${BASH_REMATCH[1]}"; fi
}
next_line_version() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    if [ "${BASH_REMATCH[1]}" = 0 ]; then echo "0.$((BASH_REMATCH[2] + 1)).0"; else echo "$((BASH_REMATCH[1] + 1)).0.0"; fi
}

# The release being made may already be tagged on HEAD, when an earlier run stopped after tagging: that tag isn't the
# last release, it's this one. Anywhere else, <version>'s tag is a release like any other: on main after <version>
# is out, it's the one to compare with.
own_tags=()
for own in "core-v$version" "react-native-core-v$version"; do
    if [ "$(git rev-parse -q --verify "refs/tags/$own^{commit}" || true)" = "$(git rev-parse HEAD)" ]; then
        own_tags+=(--exclude "$own")
    fi
done
# A final release's tag has no "-" after its version; a pre-release's has (core-v1.0.0-rc.1).
# ${own_tags[@]+...}: bash before 4.4 takes an empty array for an unset variable.
if ! previous_tag="$(git describe --tags --abbrev=0 --match 'core-v*' --match 'react-native-core-v*' \
    --exclude 'core-v*-*' --exclude 'react-native-core-v*-*' ${own_tags[@]+"${own_tags[@]}"} HEAD 2> /dev/null)"; then
    echo "No final release of Core before this to compare the API with: until one is out, the API may change."
    exit 0
fi
previous=${previous_tag##*core-v}

# Every line the dumps lost since then, as "<file>: <line>". Comments and blank lines aren't API.
# Releases up to 0.1.0-alpha.4 kept the two folders as LokalCoreSDK/ and LokalCoreSDKReactNative/. Their paths are
# listed too, and -M pairs each old dump with its renamed one, so a tag from before the rename still compares line by line
# (1%: a dump that changed a lot since must still pair with itself, not count as wholly removed).
removed="$(git diff --unified=0 -M1% "$previous_tag" -- ':(glob)kmp/**/api/**' ':(exclude)kmp/integration-tests/**' \
    ':(glob)react-native/lokal-core-expo-sdk/api/**' \
    ':(glob)LokalCoreSDK/**/api/**' ':(exclude)LokalCoreSDK/integration-tests/**' \
    ':(glob)LokalCoreSDKReactNative/lokal-core-expo-sdk/api/**' | awk '
    /^diff --git / { file = $4; sub(/^b\//, "", file); next }
    /^(---|\+\+\+) / { next }
    /^-/ { line = substr($0, 2); if (line ~ /^[[:space:]]*(\/\/.*)?$/) next; sub(/^[[:space:]]+/, "", line); print file ": " line }
')"

if [ -z "$removed" ]; then
    echo "Core's API only grew since $previous, the last final release, so SDKs built on it run on $version."
    exit 0
fi

echo "Core's API lost these lines since $previous (removed, or changed and shown as removed):"
sed 's/^/  /' <<< "$removed"
echo
if [ "$(line_of "$version")" = "$(line_of "$previous")" ]; then
    echo "SDKs built on Core $previous may call what's gone, and $version is on the same line ($(line_of "$version")), so Core's host plugins" >&2
    echo "would let apps pair them, and the app would fail when the SDK calls it. Keep the API, or release on a new line:" >&2
    echo "$(next_line_version "$previous") or later." >&2
    exit 1
fi
echo "$version starts the $(line_of "$version") line, so that's allowed: Core's host plugins stop apps that pair it with SDKs built on the $(line_of "$previous") line."
