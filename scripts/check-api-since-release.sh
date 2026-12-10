#!/usr/bin/env bash
# Checks Core's public API against the last final release.
#
#   scripts/check-api-since-release.sh <version> [--merging]
#
# Within a line (0.<minor> before 1.0, the major version after) Core only adds API: an SDK built on an earlier release
# of the line runs on a later one, and Core's host plugins let apps pair them on that promise. This compares the API
# dumps with those of the last final release's tag before HEAD (core-v*), uncommitted changes
# included: Kotlin's (kmp/**/api/, which checkKotlinAbi keeps in step with the code) and the React Native package's JS
# (react-native/lokal-core-expo-sdk/api/, which the package's tests keep in step). A removed or changed line fails,
# unless <version> starts a new line. A changed line shows as removed, so a compatible change to a line, such as a
# class gaining a supertype, needs a new line too.
#
# A pre-release (1.0.0-rc.1) promises nothing, and isn't compared with: what a release candidate shows to be wrong can
# still be put right, until the version is final. So SDKs are released on final versions of Core only. The host
# plugins count a pre-release as part of its line, and would pair an SDK built on one with a later Core unchecked.
#
# What Core runs on is held the same way: the lowest iOS (CORE_IOS_MINIMUM, in the host plugin's
# IosHostConfiguration.kt) and the lowest Expo SDK (the expo range in the React Native package's peerDependencies).
# An app on either would stop building if it were raised, so within a line neither is: lowering is fine.
#
# A release that adds API isn't a patch: after 1.0.0, what gains a line is 1.1.0, not 1.0.1. That's checked for
# <version> too, unless --merging is given.
#
# scripts/release-core.sh runs it, for the version being released, before it changes anything. CI runs it with
# --merging on every change to main (.github/workflows/ci.yml), for the version main has:
# a change that takes API away fails there, and not at the next release, unless it sets the version to the next
# line's placeholder (2.0.0-dev), which says the break is meant. What a change adds is no concern there, since the
# version it will be released as isn't chosen yet.
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_dir"

version=${1:-}
merging=false
[ "${2:-}" != --merging ] || merging=true
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] && { [ $# -le 1 ] || { $merging && [ $# -eq 2 ]; }; } \
    || { echo "usage: scripts/check-api-since-release.sh <version> [--merging]" >&2; exit 2; }

line_of() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    if [ "${BASH_REMATCH[1]}" = 0 ]; then echo "0.${BASH_REMATCH[2]}"; else echo "${BASH_REMATCH[1]}"; fi
}
next_line_version() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    if [ "${BASH_REMATCH[1]}" = 0 ]; then echo "0.$((BASH_REMATCH[2] + 1)).0"; else echo "$((BASH_REMATCH[1] + 1)).0.0"; fi
}
# 1.4 for 1.4.2 and for 1.4.0-rc.1: what a patch release keeps.
minor_of() {
    [[ $1 =~ ^([0-9]+\.[0-9]+)\. ]]
    echo "${BASH_REMATCH[1]}"
}
next_minor_version() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    echo "${BASH_REMATCH[1]}.$((BASH_REMATCH[2] + 1)).0"
}

# The release being made may already be tagged on HEAD, when an earlier run stopped after tagging: that tag isn't the
# last release, it's this one. Anywhere else, <version>'s tag is a release like any other: on main after <version>
# is out, it's the one to compare with.
own_tags=()
if [ "$(git rev-parse -q --verify "refs/tags/core-v$version^{commit}" || true)" = "$(git rev-parse HEAD)" ]; then
    own_tags+=(--exclude "core-v$version")
fi
# A final release's tag has no "-" after its version; a pre-release's has (core-v1.0.0-rc.1).
# ${own_tags[@]+...}: bash before 4.4 takes an empty array for an unset variable.
if ! previous_tag="$(git describe --tags --abbrev=0 --match 'core-v*' \
    --exclude 'core-v*-*' ${own_tags[@]+"${own_tags[@]}"} HEAD 2> /dev/null)"; then
    echo "No final release of Core before this to compare the API with: until one is out, the API may change."
    exit 0
fi
previous=${previous_tag#core-v}

# Every line the dumps lost since then, and every line they gained, as "<file>: <line>". Comments and blank lines
# aren't API.
# Releases up to 0.1.0-alpha.4 kept the two folders as LokalCoreSDK/ and LokalCoreSDKReactNative/. Their paths are
# listed too, and -M pairs each old dump with its renamed one, so a tag from before the rename still compares line by
# line (1%: a dump that changed a lot since must still pair with itself, not count as wholly removed).
changed() {
    git diff --unified=0 -M1% "$previous_tag" -- ':(glob)kmp/**/api/**' ':(exclude)kmp/integration-tests/**' \
        ':(glob)react-native/lokal-core-expo-sdk/api/**' \
        ':(glob)LokalCoreSDK/**/api/**' ':(exclude)LokalCoreSDK/integration-tests/**' \
        ':(glob)LokalCoreSDKReactNative/lokal-core-expo-sdk/api/**' | awk -v sign="$1" '
        /^diff --git / { file = $4; sub(/^b\//, "", file); next }
        /^(---|\+\+\+) / { next }
        substr($0, 1, 1) == sign {
            line = substr($0, 2)
            if (line ~ /^[[:space:]]*(\/\/.*)?$/) next
            sub(/^[[:space:]]+/, "", line)
            print file ": " line
        }
    '
}
removed="$(changed -)"
added="$(changed +)"
count() { grep -c . <<< "$1" || true; }
# Up to twenty of them: a release can add hundreds.
listed() {
    sed 's/^/  /' <<< "$1" | sed -n '1,20p'
    [ "$(count "$1")" -le 20 ] || echo "  ... and $(($(count "$1") - 20)) more"
}

if [ -n "$removed" ] && [ "$(line_of "$version")" = "$(line_of "$previous")" ]; then
    echo "Core's public API lost $(count "$removed") line(s) since $previous, the last final release:"
    echo
    listed "$removed"
    cat <<MESSAGE

Why this fails
  Core $(line_of "$previous").x only adds to its API. SDKs built on Core $previous may call what was removed, and
  Core's host plugins would still let an app pair them with this Core: the app would fail when the SDK calls it.
  A changed line counts as removed, because the old form is gone.

How to pass: choose one
  1. You didn't mean to remove it:
     put it back. To rename or replace something, keep the old one, marked @Deprecated, and add the new one
     beside it.
  2. You mean to break the API:
     in the same pull request, run
         scripts/set-version.sh $(next_line_version "$previous")-dev
     That says the next release is a major one: $(next_line_version "$previous"), or a pre-release of it. It's a maintainer's
     decision.

More: "The public API" in CONTRIBUTING.md.
MESSAGE
    exit 1
fi

# What Core runs on: the lowest iOS and the lowest Expo SDK, at a commit, or in the working tree when none is given.
# Nothing, where the file doesn't say it in the form written here.
IOS_MINIMUM_FILE=kmp/gradle-plugins/host-spi/src/main/kotlin/com/lokalapps/sdk/core/buildtools/IosHostConfiguration.kt
EXPO_MINIMUM_FILE=react-native/lokal-core-expo-sdk/package.json
file_at() {
    if [ -n "$2" ]; then git show "$2:$1" 2> /dev/null || true; else cat "$1" 2> /dev/null || true; fi
}
ios_minimum() {
    file_at "$IOS_MINIMUM_FILE" "${1:-}" | sed -n 's/^const val CORE_IOS_MINIMUM: String = "\([0-9][0-9.]*\)"$/\1/p' | sed -n '1p'
}
expo_minimum() {
    file_at "$EXPO_MINIMUM_FILE" "${1:-}" | sed -n 's/^[[:space:]]*"expo": ">=\([0-9][0-9.]*\)",\{0,1\}$/\1/p' | sed -n '1p'
}
# Whether version $2 is later than $1, part by part as numbers: 15.10 is later than 15.2, and 15.1.0 is 15.1.
later() {
    local before now i
    IFS=. read -r -a before <<< "$1"
    IFS=. read -r -a now <<< "$2"
    for ((i = 0; i < ${#before[@]} || i < ${#now[@]}; i++)); do
        [ "$((10#${now[i]:-0}))" -eq "$((10#${before[i]:-0}))" ] && continue
        [ "$((10#${now[i]:-0}))" -gt "$((10#${before[i]:-0}))" ]
        return
    done
    return 1
}
# check_minimum <what> <where it's written> <at the last release> <now>
check_minimum() {
    local what=$1 where=$2 before=$3 now=$4
    # The last release didn't say it this way: nothing to hold this one to.
    [ -n "$before" ] || return 0
    if [ -z "$now" ]; then
        cat <<MESSAGE
$what can't be read. It was $before in $previous, the last final release.

Why this fails
  Within Core $(line_of "$previous").x it isn't raised, and this check reads it from $where
  to see that. It isn't there in the form the check reads, so the rule would go unchecked.

How to pass
  Write it there as it was, or change scripts/check-api-since-release.sh along with where it's kept.

More: "What Core runs on" in CONTRIBUTING.md.
MESSAGE
        return 1
    fi
    later "$before" "$now" || return 0
    cat <<MESSAGE
$what goes from $before to $now since $previous, the last final release.

Why this fails
  An app on $before uses Core $(line_of "$previous").x today. With this change, a later $(line_of "$previous").x would stop it from building,
  and it could only go on by dropping what it supports. Within a major version what Core runs on is never raised;
  lowering it is fine.

How to pass: choose one
  1. You didn't mean to raise it:
     put $before back, in $where.
  2. You mean to raise it:
     in the same pull request, run
         scripts/set-version.sh $(next_line_version "$previous")-dev
     That says the next release is a major one: $(next_line_version "$previous"), or a pre-release of it. It's a maintainer's
     decision.

More: "What Core runs on" in CONTRIBUTING.md.
MESSAGE
    return 1
}
if [ "$(line_of "$version")" = "$(line_of "$previous")" ]; then
    check_minimum "The lowest iOS Core runs on" "$IOS_MINIMUM_FILE (CORE_IOS_MINIMUM)" "$(ios_minimum "$previous_tag")" "$(ios_minimum)" || exit 1
    check_minimum "The lowest Expo SDK the React Native package supports" "$EXPO_MINIMUM_FILE (peerDependencies.expo, as \">=<version>\")" \
        "$(expo_minimum "$previous_tag")" "$(expo_minimum)" || exit 1
fi

# A patch release keeps the API as it was: it's the one an app takes without a second thought.
if ! $merging && [ -n "$added" ] && [[ $previous != 0.* ]] && [ "$(minor_of "$version")" = "$(minor_of "$previous")" ]; then
    echo "Core's public API gained $(count "$added") line(s) since $previous, the last final release:"
    echo
    listed "$added"
    cat <<MESSAGE

Why this fails
  $version would be a patch release of $(minor_of "$previous"), and a patch release doesn't change the API. A release that
  adds to it is a minor one.

How to pass
  Release the next minor version, or a pre-release of it:
      scripts/release-core.sh $(next_minor_version "$previous")

More: "The public API" in CONTRIBUTING.md.
MESSAGE
    exit 1
fi

if [ -n "$removed" ]; then
    echo "Core's API lost $(count "$removed") line(s) since $previous, the last final release:"
    listed "$removed"
    echo "$version is on the $(line_of "$version") line, so that's allowed: Core's host plugins stop apps that pair it with SDKs built on the $(line_of "$previous") line."
    exit 0
fi
echo "Core's API only grew since $previous, the last final release, so SDKs built on it run on $version."
