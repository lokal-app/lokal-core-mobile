#!/usr/bin/env bash
# Releases @lokal-app/react-native-core to GitHub Packages from this machine.
#
#   scripts/release-rn.sh <version> [--dry-run]
#
# 1. Checks the git tree is clean, gh can publish packages, and <version> isn't published yet. Checks Core's public API
#    only grew since the last release, unless <version> starts a new line (scripts/check-api-since-release.sh).
# 2. Sets <version> everywhere Core keeps it (scripts/set-version.sh). After scripts/release-core.sh <version>, it
#    already is.
# 3. Runs Core's checks: Gradle tests and ABI, then the React Native package's tests.
# 4. Commits "Release @lokal-app/react-native-core <version>" and tags react-native-core-v<version>.
# 5. Publishes. The package ships no Core artifacts: apps take Core <version> from Maven Central, so it must be there
#    (scripts/release-core.sh <version> comes first).
# 6. Checks the registry has it, then pushes the branch and the tag.
#
# --dry-run stops before step 4: it packs without publishing, and changes nothing in git or on the registry.
# A version it set is left in the working tree.
#
# Needs gh logged in with write:packages: gh auth refresh -h github.com -s write:packages,read:packages
# The token goes from gh to npm in an environment variable; it's never written to a file.
set -euo pipefail

PACKAGE='@lokal-app/react-native-core'
REGISTRY='https://npm.pkg.github.com'

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
sdk_dir="$repo_dir/kmp"
rn_dir="$repo_dir/react-native"
package_dir="$rn_dir/lokal-core-expo-sdk"

fail() { echo "release: $*" >&2; exit 1; }
step() { echo; echo "== $*"; }

version=''
dry_run=false
for arg in "$@"; do
    case $arg in
        --dry-run) dry_run=true ;;
        -*) fail "unknown option $arg" ;;
        *) [ -z "$version" ] || fail "one version only"; version=$arg ;;
    esac
done
[ -n "$version" ] || fail "usage: scripts/release-rn.sh <version> [--dry-run]"
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] || fail "\"$version\" is not a version like 1.2.3 or 1.2.3-alpha.1"
tag="react-native-core-v$version"
# npm won't publish a prerelease without a dist-tag. Apps install by exact version either way.
if [[ $version == *-* ]]; then dist_tag='next'; else dist_tag='latest'; fi

# npm reads the token from NODE_AUTH_TOKEN, set only for its own process.
npmrc="$(mktemp)"
trap 'rm -f "$npmrc"' EXIT
printf '%s\n' "@lokal-app:registry=$REGISTRY" '//npm.pkg.github.com/:_authToken=${NODE_AUTH_TOKEN}' > "$npmrc"
registry_npm() { NODE_AUTH_TOKEN="$(gh auth token)" npm --userconfig "$npmrc" "$@"; }

# Prints the published version, nothing when it isn't published, and fails on any other error.
published_version() {
    local output
    if output="$(registry_npm view "$PACKAGE@$version" version 2>&1)"; then
        echo "$output"
    elif ! grep -q 'E404' <<< "$output"; then
        fail "can't read $PACKAGE from $REGISTRY: $(grep -m1 'npm error' <<< "$output")"
    fi
}

step "Checking $PACKAGE $version"
cd "$repo_dir"
branch="$(git symbolic-ref --short HEAD)" || fail "check out a branch first"
can_publish=false
gh auth status 2>&1 | grep -q 'write:packages' && can_publish=true
if ! $dry_run; then
    [ -z "$(git status --porcelain)" ] || fail "commit or stash your changes first; the release must match a commit"
    $can_publish || fail "gh can't publish packages. Run: gh auth refresh -h github.com -s write:packages,read:packages"
fi
if $can_publish; then
    [ -z "$(published_version)" ] || fail "$PACKAGE $version is already published. Versions can't be reused."
else
    echo "gh has no write:packages, so the registry isn't checked (dry run)."
fi
if git rev-parse -q --verify "refs/tags/$tag" > /dev/null && [ "$(git rev-list -n1 "$tag")" != "$(git rev-parse HEAD)" ]; then
    fail "tag $tag already exists on another commit"
fi

step "Comparing Core's API with the last release"
"$repo_dir/scripts/check-api-since-release.sh" "$version" || fail "Core's API lost lines since the last release; see above"

step "Setting the version to $version"
"$repo_dir/scripts/set-version.sh" "$version"
git status --short

step "Running Core's checks"
(cd "$sdk_dir" && ./gradlew test checkKotlinAbi --console=plain -q)
(cd "$rn_dir" && npm --workspace "$PACKAGE" test > /dev/null) || fail "the React Native package's tests failed; run them in $rn_dir to see why"
echo "Gradle tests, ABI check and package tests passed."

# The package holds no Core artifacts: an app's build takes Core at this version from Maven Central. Publishing the
# package first would give apps a version they can't build.
core_pom="https://repo1.maven.org/maven2/com/lokalapps/sdk/core/core-runtime/$version/core-runtime-$version.pom"
core_on_central() { curl --silent --fail --head --output /dev/null "$core_pom"; }
step "Checking Core $version is on Maven Central"
if core_on_central; then
    echo "Found core-runtime $version."
elif $dry_run; then
    echo "Core $version isn't on Maven Central yet. A release would stop here."
else
    fail "Core $version isn't on Maven Central ($core_pom). Release Core first: scripts/release-core.sh $version, then wait for it to appear."
fi

if $dry_run; then
    step "Packing (dry run)"
    (cd "$rn_dir" && npm pack --dry-run --workspace "$PACKAGE" 2>&1 | grep -E 'npm notice (filename|version|package size|total files)')
    echo
    echo "Dry run done: nothing was committed, tagged, published or pushed."
    exit 0
fi

step "Committing and tagging $tag"
if [ -n "$(git status --porcelain)" ]; then
    git add -A
    git commit -q -m "Release $PACKAGE $version"
fi
git rev-parse -q --verify "refs/tags/$tag" > /dev/null || git tag "$tag"
git log --oneline -1

step "Publishing to $REGISTRY with dist-tag $dist_tag"
(cd "$rn_dir" && registry_npm publish --workspace "$PACKAGE" --tag "$dist_tag" --access public)
[ "$(published_version)" = "$version" ] || fail "the registry doesn't list $PACKAGE $version after publishing"

step "Pushing $branch and $tag"
git push origin "$branch"
git push origin "$tag"

echo
echo "Released $PACKAGE $version."
