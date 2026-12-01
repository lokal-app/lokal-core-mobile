#!/usr/bin/env bash
# Releases Core to Maven Central: prepares the release here, and GitHub Actions publishes it.
#
#   scripts/release-core.sh <version> [--dry-run]
#
# 1. Checks the git tree is clean and Maven Central doesn't have <version>. Checks Core's public API only grew since
#    the last release, unless <version> starts a new line (scripts/check-api-since-release.sh).
# 2. Sets <version> everywhere Core keeps it (scripts/set-version.sh).
# 3. Runs Core's checks: Gradle tests and ABI, then the React Native package's tests.
# 4. Commits "Release Core <version>", tags core-v<version>, and pushes the branch and the tag.
#
# The tag starts .github/workflows/publish-core.yml, which signs and publishes with the repository's secrets. No
# credentials are needed here. A release on Maven Central can't be changed or removed, so never reuse a version.
#
# --dry-run stops before step 4: nothing is committed, tagged or pushed. A version it set is left in the working tree.
#
# Then release the React Native package at the same version: scripts/release-rn.sh <version>.
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"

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
[ -n "$version" ] || fail "usage: scripts/release-core.sh <version> [--dry-run]"
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] || fail "\"$version\" is not a version like 1.2.3 or 1.2.3-rc.1"
tag="core-v$version"
core_pom="https://repo1.maven.org/maven2/com/lokalapps/sdk/core/core-runtime/$version/core-runtime-$version.pom"

step "Checking Core $version"
cd "$repo_dir"
branch="$(git symbolic-ref --short HEAD)" || fail "check out a branch first"
if ! $dry_run; then
    [ -z "$(git status --porcelain)" ] || fail "commit or stash your changes first; the release must match a commit"
fi
# 200: published. 404: not published. Anything else: Central can't be read, so nothing is known.
status="$(curl --silent --head --output /dev/null --write-out '%{http_code}' "$core_pom" || true)"
case $status in
    404) echo "Maven Central doesn't have Core $version yet." ;;
    200) fail "Core $version is already on Maven Central. Versions can't be reused." ;;
    *) fail "can't read Maven Central (HTTP $status for $core_pom)" ;;
esac
if git rev-parse -q --verify "refs/tags/$tag" > /dev/null && [ "$(git rev-list -n1 "$tag")" != "$(git rev-parse HEAD)" ]; then
    fail "tag $tag already exists on another commit"
fi

step "Comparing Core's API with the last release"
"$repo_dir/scripts/check-api-since-release.sh" "$version" || fail "Core's API lost lines since the last release; see above"

step "Setting the version to $version"
"$repo_dir/scripts/set-version.sh" "$version"
git status --short

step "Running Core's checks"
(cd "$repo_dir/kmp" && ./gradlew test checkKotlinAbi --console=plain -q)
(cd "$repo_dir/react-native" && npm --workspace @lokal-app/react-native-core test > /dev/null) || fail "the React Native package's tests failed; run them in react-native/ to see why"
echo "Gradle tests, ABI check and package tests passed."

if $dry_run; then
    echo
    echo "Dry run done: nothing was committed, tagged or pushed."
    exit 0
fi

step "Committing and tagging $tag"
if [ -n "$(git status --porcelain)" ]; then
    git add -A
    git commit -q -m "Release Core $version"
fi
git rev-parse -q --verify "refs/tags/$tag" > /dev/null || git tag "$tag"
git log --oneline -1

step "Pushing $branch and $tag"
git push origin "$branch"
git push origin "$tag"

echo
echo "Pushed $tag. GitHub Actions is publishing Core $version to Maven Central:"
echo "  gh run watch \"\$(gh run list --workflow publish-core.yml --limit 1 --json databaseId --jq '.[0].databaseId')\""
echo "It appears on Maven Central 10 to 30 minutes after that run passes. Then: scripts/release-rn.sh $version"
