#!/usr/bin/env bash
# Releases Core to Lokal's Maven repository (scripts/lokal-maven.sh has its address).
#
#   scripts/release-core.sh <version> [--dry-run]
#
# 1. Checks the git tree is clean and the repository doesn't have <version>. Checks Core's public API only grew since
#    the last release, unless <version> starts a new line (scripts/check-api-since-release.sh).
# 2. Sets <version> everywhere Core keeps it (scripts/set-version.sh).
# 3. Runs Core's checks: Gradle tests and ABI, then the React Native package's tests.
# 4. Commits "Release Core <version>", tags core-v<version>, and pushes the branch and the tag.
# 5. Waits for .github/workflows/publish-core.yml, which the tag starts: it builds and signs the release with this
#    repository's secrets and attaches it to a release on GitHub.
# 6. Starts the Maven repository's own "Add a release" workflow, which checks the release and publishes it, and waits
#    until Core <version> can be downloaded.
#
# Needs gh 2.87.0 or later, signed in with write access to both repositories. No other credentials are needed here. A published
# version can't be changed or removed, so never reuse one.
#
# --dry-run stops before step 4: nothing is committed, tagged or pushed. A version it set is left in the working tree.
#
# Steps 5 and 6 can be run again by hand if one fails: re-run the failed workflow on GitHub, and for step 6
#   gh workflow run add-release.yml --repo <the Maven repository's> -f repository=<this one> -f tag=core-v<version>
#
# Then release the React Native package at the same version: scripts/release-rn.sh <version>.
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
. "$repo_dir/scripts/lokal-maven.sh"

MIN_GH_VERSION='2.87.0'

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
core_pom="$(core_pom_url "$version")"

step "Checking Core $version"
cd "$repo_dir"
branch="$(git symbolic-ref --short HEAD)" || fail "check out a branch first"
if ! $dry_run; then
    [ -z "$(git status --porcelain)" ] || fail "commit or stash your changes first; the release must match a commit"
    # Step 6 follows the run it starts by the address gh prints for it, which gh does from 2.87.0. Checked here,
    # before anything is pushed: found out later, the release would be half done.
    gh_version="$(gh --version | sed -n '1s/^gh version \([0-9.]*\).*/\1/p')"
    [ "$(printf '%s\n' "$MIN_GH_VERSION" "$gh_version" | sort -V | head -1)" = "$MIN_GH_VERSION" ] \
        || fail "gh $MIN_GH_VERSION or later is needed; this is gh ${gh_version:-of an unknown version}. Update it: brew upgrade gh"
fi
# 200: published. 404: not published. Anything else: the repository can't be read, so nothing is known.
status="$(curl --silent --head --location --output /dev/null --write-out '%{http_code}' "$core_pom" || true)"
case $status in
    404) echo "$MAVEN_REPOSITORY doesn't have Core $version yet." ;;
    200) fail "Core $version is already published at $MAVEN_REPOSITORY. Versions can't be reused." ;;
    *) fail "can't read $MAVEN_REPOSITORY (HTTP $status for $core_pom)" ;;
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

this_repository="$(gh repo view --json nameWithOwner --jq .nameWithOwner)"

# The run of publish-core.yml that pushing this tag started: on the tag, at this commit. A run takes a few seconds to
# appear.
tag_run() {
    local id='' tries=0 commit
    commit="$(git rev-parse HEAD)"
    while [ -z "$id" ] && [ $tries -lt 30 ]; do
        id="$(gh run list --repo "$this_repository" --workflow publish-core.yml --event push --branch "$tag" --limit 5 \
            --json databaseId,headSha --jq "[.[] | select(.headSha == \"$commit\")] | first | .databaseId // empty")"
        [ -n "$id" ] || { sleep 4; tries=$((tries + 1)); }
    done
    [ -n "$id" ] || fail "no run of publish-core.yml appeared for $tag. Look at $this_repository's Actions tab."
    echo "$id"
}

step "Waiting for GitHub to build and sign Core $version"
run="$(tag_run)"
gh run watch "$run" --repo "$this_repository" --exit-status > /dev/null \
    || fail "publish-core.yml failed: gh run view $run --repo $this_repository --log-failed. Fix the cause, re-run it there, then run step 6 by hand (see the top of this script)."
echo "Built, signed and attached to the release $tag."

# gh prints the address of the run it started, which ends in the run's ID: this release's run, and no other library's.
step "Adding it to $MAVEN_REPOSITORY"
started="$(gh workflow run add-release.yml --repo "$MAVEN_REPOSITORY_SOURCE" -f repository="$this_repository" -f tag="$tag")"
run="$(grep -Eo '/actions/runs/[0-9]+' <<< "$started" | grep -Eo '[0-9]+$' | tail -1 || true)"
[ -n "$run" ] || fail "started \"Add a release\" in $MAVEN_REPOSITORY_SOURCE, but gh didn't say which run it is (update gh). Watch it on that repository's Actions tab; nothing more is needed here once it passes."
gh run watch "$run" --repo "$MAVEN_REPOSITORY_SOURCE" --exit-status > /dev/null \
    || fail "the Maven repository didn't take the release: gh run view $run --repo $MAVEN_REPOSITORY_SOURCE --log-failed"

# GitHub Pages serves a new file a little after its deployment finishes, and may go on answering "not found" for some
# minutes where it answered that before. The wait is longer than that.
step "Checking Core $version can be downloaded"
tries=0
until curl --silent --fail --head --location --output /dev/null "$core_pom"; do
    tries=$((tries + 1))
    [ $tries -lt 60 ] || fail "$core_pom isn't there 15 minutes after the release was added. Look at $MAVEN_REPOSITORY_SOURCE's Actions tab."
    sleep 15
done

echo
echo "Core $version is published at $MAVEN_REPOSITORY."
echo "Then, for the React Native package: scripts/release-rn.sh $version"
