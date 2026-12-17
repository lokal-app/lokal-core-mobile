#!/usr/bin/env bash
# Releases Core to Lokal's Maven repository (scripts/lokal-maven.sh has its address), and its React Native package,
# @lokal-dev/react-native-core, to npm. The two share one version and one tag.
#
#   scripts/release-core.sh <version> [--dry-run]
#
# 1. Checks the git tree is clean and the repository doesn't have <version>, which can't be a -dev placeholder, and is
#    of the line main's placeholder names when main has one. Checks Core's public API only grew since
#    the last final release, unless <version> starts a new line (scripts/check-api-since-release.sh).
#    Checks npm has the package, at another version: step 7 can only publish a package npm already has.
#    Checks the React Native package installs and prebuilds on every Expo SDK it supports
#    (react-native/lokal-core-expo-sdk/scripts/check-expo-sdks.sh).
# 2. Sets <version> everywhere Core keeps it (scripts/set-version.sh).
#    A final version also gets its heading in CHANGELOG.md, below "Unreleased".
# 3. Runs Core's checks: Gradle tests and ABI, then the React Native package's tests.
# 4. Commits "Release Core <version>" on the branch release/core-v<version>, opens a pull request for it and puts it in
#    main's merge queue, as any change to main goes. Waits for it to merge, then tags the merged commit
#    core-v<version> and pushes the tag.
# 5. Waits for the first two jobs of .github/workflows/publish-core.yml, which the tag starts: they build and sign the
#    release with this repository's secrets and attach it to a release on GitHub.
# 6. Starts the Maven repository's own "Add a release" workflow, which checks the release and publishes it, and waits
#    until Core <version> can be downloaded.
# 7. Waits for the workflow's last job, which was waiting for the same thing: it publishes the React Native package
#    to npm, from GitHub and with no token (the top of publish-core.yml says how npm is told to trust it). Then checks
#    npm has the version.
#
# Run it on main, up to date with GitHub and with nothing uncommitted. Needs gh 2.87.0 or later, signed in with write
# access to both repositories and allowed to push release tags. No other credentials are needed here. A published
# version can't be changed or removed, so never reuse one.
#
# --dry-run stops before step 4: nothing is committed, tagged or pushed. A version it set is left in the working tree.
#
# Run again after it stopped once the pull request is open, it goes on from where the release is: a pull request
# that's open is waited for, and one that's merged is tagged. Nothing on main or in the tags is done twice; step 6 is
# started again, which is harmless: the Maven repository takes a version once and refuses it after. Stopped before
# that, by a failed check, it leaves the version it set in the working tree, as a dry run does.
# Stopped after step 6 started, with Core out and the workflow's run still going, it picks up at step 7.
#
# The pull request it follows is the one it made: opened by whoever runs this, at the commit it made, which it writes
# down in this clone's git config. Another's, or one whose branch got more commits, is refused, so nothing else rides
# into the release. So a release is finished from the clone that started it.
#
# Steps 5 and 6 can be run again by hand if one fails: re-run the failed workflow on GitHub, and for step 6
#   gh workflow run add-release.yml --repo <the Maven repository's> -f repository=<this one> -f tag=core-v<version>
#
# Step 7 too: if the npm job failed, fix the cause and re-run that job on GitHub. Core is out by then, and nothing
# else is needed here.
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
. "$repo_dir/scripts/lokal-maven.sh"
. "$repo_dir/scripts/versions.sh"

MIN_GH_VERSION='2.87.0'
PACKAGE='@lokal-dev/react-native-core'
NPM_REGISTRY='https://registry.npmjs.org'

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
# The form above is what the other scripts take, which read versions already in the files. This is where a new one is
# typed, and Semantic Versioning takes less: no number may start with a 0 unless it is 0, and no part after the "-"
# may be empty. Maven takes 1.0.0-rc.01 as typed. npm doesn't refuse it: it publishes it as 1.0.0-rc.1, with a
# warning. So Core and its package would be out under two versions, or the package's would be one npm already has,
# and that's found after the tag, when a version can't be used again.
strict_version() {
    local numbers=${1%%-*} rest='' part
    [[ $1 != *-* ]] || rest=${1#*-}
    local IFS=.
    for part in $numbers; do
        [[ $part =~ ^(0|[1-9][0-9]*)$ ]] || return 1
    done
    [[ $1 == *-* ]] || return 0
    [[ $rest != .* && $rest != *. && $rest != *..* ]] || return 1
    for part in $rest; do
        # Only a part that is all digits is a number: rc-1 and 01a are names.
        [[ $part =~ ^[0-9]+$ ]] || continue
        [[ $part =~ ^(0|[1-9][0-9]*)$ ]] || return 1
    done
}
strict_version "$version" || fail "\"$version\" isn't a version npm publishes as written: a number in it starts with 0, or a part after the \"-\" is empty. Write it like 1.2.3 or 1.2.3-rc.1"
# A -dev version is the placeholder a change that breaks the API sets (scripts/check-version-change.sh). It says the
# next release is a major one, and isn't one itself.
if [[ $version == *-dev ]]; then
    fail "$version is a placeholder and can't be released. It only says that the next release is a major one. Release a real version of that line, for example: scripts/release-core.sh ${version%-dev}-rc.1"
fi
tag="core-v$version"
release_branch="release/$tag"
core_pom="$(core_pom_url "$version")"

step "Checking Core $version"
cd "$repo_dir"
branch="$(git symbolic-ref --short HEAD)" || fail "check out a branch first"
if ! $dry_run; then
    [ -z "$(git status --porcelain)" ] || fail "commit or stash your changes first; the release must match a commit"
    # A release is main as GitHub has it, and nothing else: its one commit is the version.
    [ "$branch" = main ] || fail "check out main first; this is $branch"
    git fetch --quiet origin main
    git merge-base --is-ancestor HEAD origin/main || fail "main here has commits GitHub's main doesn't; they go through a pull request first"
    git merge --quiet --ff-only origin/main
    # Step 6 follows the run it starts by the address gh prints for it, which gh does from 2.87.0. Checked here,
    # before anything is pushed: found out later, the release would be half done.
    gh_version="$(gh --version | sed -n '1s/^gh version \([0-9.]*\).*/\1/p')"
    [ "$(printf '%s\n' "$MIN_GH_VERSION" "$gh_version" | sort -V | head -1)" = "$MIN_GH_VERSION" ] \
        || fail "gh $MIN_GH_VERSION or later is needed; this is gh ${gh_version:-of an unknown version}. Update it: brew upgrade gh"
fi
line_of() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    if [ "${BASH_REMATCH[1]}" = 0 ]; then echo "0.${BASH_REMATCH[2]}"; else echo "${BASH_REMATCH[1]}"; fi
}
# What npm answers for the package, or with /<version> for one version of it: 200 when it has it, 404 when it doesn't.
# Asked of the registry as the Maven repository is, not through the npm command, whose warnings would come along.
# Anyone can read npm: no sign-in.
npm_status() {
    curl --silent --location --output /dev/null --write-out '%{http_code}' "$NPM_REGISTRY/${PACKAGE/\//%2F}${1:-}" || true
}
# The package's version on npm: <version>, nothing when npm doesn't have it, and a failure when npm can't be read.
on_npm() {
    local status
    status="$(npm_status "/$version")"
    case $status in
        200) echo "$version" ;;
        404) ;;
        *) fail "can't read $PACKAGE from $NPM_REGISTRY (HTTP $status)" ;;
    esac
}
# Step 7: waits for a run of publish-core.yml to end, then for npm to list the version it published.
#   wait_for_npm <run> <repository>
wait_for_npm() {
    local tries=0 npm_has
    gh run watch "$1" --repo "$2" --exit-status > /dev/null \
        || fail "Core $version is out, but the npm job of publish-core.yml failed: gh run view $1 --repo $2 --log-failed. Fix the cause and re-run that job there. Nothing more is needed here."
    # npm lists a new version a little after it takes it.
    while npm_has="$(on_npm)"; [ "$npm_has" != "$version" ]; do
        tries=$((tries + 1))
        [ $tries -lt 20 ] || fail "npm doesn't list $PACKAGE $version five minutes after the workflow published it. Look at https://www.npmjs.com/package/$PACKAGE"
        sleep 15
    done
    echo
    echo "Released Core $version at $MAVEN_REPOSITORY, and $PACKAGE $version: https://www.npmjs.com/package/$PACKAGE/v/$version"
}
# Assigned first: a failure to read npm stops the release here, which it wouldn't from inside a test.
npm_has="$(on_npm)"
# 200: published. 404: not published. Anything else: the repository can't be read, so nothing is known.
status="$(curl --silent --head --location --output /dev/null --write-out '%{http_code}' "$core_pom" || true)"
case $status in
    404)
        [ -z "$npm_has" ] || fail "npm already has $PACKAGE $version, though $MAVEN_REPOSITORY doesn't have Core $version. Versions can't be reused: release the next one."
        echo "$MAVEN_REPOSITORY doesn't have Core $version yet, and npm doesn't have $PACKAGE $version."
        # The workflow publishes with no token, which npm allows only for a package it already has. Found out at
        # step 7, Core would be out with no package.
        package_status="$(npm_status)"
        case $package_status in
            200) ;;
            404)
                first="npm doesn't have $PACKAGE at all yet, and the workflow can only publish a package npm already has. Publish its first version by hand, and name the workflow as its trusted publisher: the top of .github/workflows/publish-core.yml says how."
                if $dry_run; then echo "A release would stop here: $first"; else fail "$first"; fi
                ;;
            *) fail "can't read $PACKAGE from $NPM_REGISTRY (HTTP $package_status)" ;;
        esac
        ;;
    200)
        [ -z "$npm_has" ] || fail "Core $version is already published at $MAVEN_REPOSITORY, and $PACKAGE $version on npm. Versions can't be reused."
        # Core is out and the package isn't: a run of this script that was stopped after step 6. The workflow's npm
        # job goes on by itself, so if its run is still going, this picks up at step 7.
        going=''
        if ! $dry_run; then
            this_repository="$(gh repo view --json nameWithOwner --jq .nameWithOwner)"
            going="$(gh run list --repo "$this_repository" --workflow publish-core.yml --event push --branch "$tag" --limit 1 \
                --json databaseId,status --jq '.[] | select(.status != "completed") | .databaseId' || true)"
        fi
        if [ -n "$going" ]; then
            echo "Core $version is published at $MAVEN_REPOSITORY, and publish-core.yml's run for $tag is still going."
            step "Waiting for GitHub to publish $PACKAGE $version to npm"
            wait_for_npm "$going" "$this_repository"
            exit 0
        fi
        fail "Core $version is published at $MAVEN_REPOSITORY, but npm doesn't have $PACKAGE $version. If the npm job of publish-core.yml's run for $tag failed, fix the cause and re-run that job on GitHub. If the job passed a moment ago, npm may not list the version yet: run this again in a minute. A version from before the package was published this way is published by hand, once."
        ;;
    *) fail "can't read $MAVEN_REPOSITORY (HTTP $status for $core_pom)" ;;
esac

# The commit this script made for the release, as it wrote it down when it made it (in this clone's git config). The
# release branch here could be moved by a fetch or a pull; this can't.
made_commit() {
    git config --local --get "lokal-release.$tag.commit" || true
}

# The release's pull request, as "<number> <OPEN|MERGED> <merged commit, or -> <queued|-> <its branch's commit>
# <mine|other>", or nothing when there is none. A closed one that didn't merge is passed over: the release can be
# started again. So is one from a fork, whose branch anyone can name as they like: the release's pull request is from
# this repository's own branch. Of several, it's the one this script made, at its commit; failing that, the newest.
release_pull_request() {
    local rows made
    # shellcheck disable=SC2016  # $owner, $name and $head are GraphQL's variables, not the shell's.
    rows="$(gh api graphql -F owner='{owner}' -F name='{repo}' -f head="$release_branch" -f query='
        query($owner: String!, $name: String!, $head: String!) {
            viewer { login }
            repository(owner: $owner, name: $name) {
                pullRequests(headRefName: $head, baseRefName: "main", states: [OPEN, MERGED], first: 100, orderBy: { field: CREATED_AT, direction: DESC }) {
                    nodes { number state isCrossRepository headRefOid author { login } mergeCommit { oid } mergeQueueEntry { id } }
                }
            }
        }' --jq '.data.viewer.login as $me
            | .data.repository.pullRequests.nodes[] | select(.isCrossRepository | not)
            | "\(.number) \(.state) \(.mergeCommit.oid // "-") \(if .mergeQueueEntry then "queued" else "-" end) \(.headRefOid) \(if .author.login == $me then "mine" else "other" end)"')" || return 1
    made="$(made_commit)"
    if [ -n "$made" ] && grep -m1 " $made mine\$" <<< "$rows"; then
        return 0
    fi
    sed -n 1p <<< "$rows"
}

# One pull request, by its number, as "<OPEN|MERGED|CLOSED> <merged commit, or -> <queued|-> <its branch's commit>".
# Once the release's pull request is known, it's followed by number: another from a branch of the same name isn't it.
pull_request_now() {
    # shellcheck disable=SC2016  # $owner, $name and $number are GraphQL's variables.
    gh api graphql -F owner='{owner}' -F name='{repo}' -F number="$1" -f query='
        query($owner: String!, $name: String!, $number: Int!) {
            repository(owner: $owner, name: $name) {
                pullRequest(number: $number) { state headRefOid mergeCommit { oid } mergeQueueEntry { id } }
            }
        }' --jq '.data.repository.pullRequest | select(.)
            | "\(.state) \(.mergeCommit.oid // "-") \(if .mergeQueueEntry then "queued" else "-" end) \(.headRefOid)"'
}

# Stops unless the pull request is the one this script made here: opened by whoever runs this, and its branch at the
# commit this script made and wrote down. What merges is then the version and nothing else.
check_its_ours() {
    # What to do about one that isn't: an open one can be closed and the release started over. A merged one is on
    # main for good, so a person looks at its commit, and tags it if it's the version and nothing else.
    local advice made
    advice="Look at it on GitHub; close it to start the release over."
    [ -z "$release_commit" ] || advice="Look at $release_commit: if it only sets the version, tag it here (git tag $tag $release_commit) and run this again. If not, release the next version."
    [ "$author" = mine ] || fail "pull request #$pull_request, from $release_branch, was opened by someone else. $advice"
    made="$(made_commit)"
    [ -n "$made" ] && [ "$made" = "$head" ] \
        || fail "pull request #$pull_request isn't at the commit this script made here (${made:-none is on record in this clone}); its branch is at $head. $advice"
}

# Puts the pull request in main's merge queue, as it is at the commit this script made: with more commits on its
# branch, GitHub refuses. `gh pr merge` can't do this: with a queue it asks for auto-merge, which is off.
enqueue() {
    local id
    id="$(gh pr view "$1" --json id --jq .id)"
    # shellcheck disable=SC2016  # $id and $head are GraphQL's variables.
    gh api graphql --silent -f id="$id" -f head="$2" \
        -f query='mutation($id: ID!, $head: GitObjectID!) { enqueuePullRequest(input: { pullRequestId: $id, expectedHeadOid: $head }) { mergeQueueEntry { id } } }'
}

# The last final release's tag is what the API is compared with. Without it here, the comparison passes for want of one.
git fetch --quiet origin 'refs/tags/core-v*:refs/tags/core-v*' \
    || fail "can't fetch the release tags from GitHub, or one here differs from GitHub's"

release_commit=''
if ! $dry_run; then
    found="$(release_pull_request)" || fail "can't read this repository's pull requests; is gh signed in?"
    read -r pull_request state merged queued head author <<< "$found"
    if [ "${state:-}" = MERGED ]; then
        [ "$merged" != - ] || fail "pull request #$pull_request has just merged, and GitHub doesn't name its commit yet. Run this again."
        release_commit="$merged"
        echo "Pull request #$pull_request already merged the release, as $release_commit."
    elif [ "${state:-}" = OPEN ]; then
        echo "Pull request #$pull_request for the release is open."
    fi
fi
# A tag that's here already is this release's, from a run that stopped after making it, or it's in the way.
if git rev-parse -q --verify "refs/tags/$tag" > /dev/null; then
    if $dry_run; then
        [ "$(git rev-list -n1 "$tag")" = "$(git rev-parse HEAD)" ] || fail "tag $tag already exists on another commit"
    else
        [ -n "$release_commit" ] && [ "$(git rev-list -n1 "$tag")" = "$release_commit" ] || fail "tag $tag already exists, and not on this release's merged commit"
    fi
fi

if [ -z "${pull_request:-}" ]; then
    # main at a placeholder has had its API broken since the line before: what's released from it is on the new
    # line. For a release that's starting: one whose pull request is open or merged was held to this when it started,
    # and main may have gone on to the next placeholder since.
    # As committed: a dry run leaves its version in the working tree.
    on_main="$(git show HEAD:kmp/gradle.properties | sed -n 's/^coreSdkVersion=//p')"
    if [[ $on_main == *-dev ]] && [ "$(line_of "$version")" != "$(line_of "$on_main")" ]; then
        fail "main is at $on_main, so its API may have broken since the line before, and $version can't be released from it. Release a version of the $(line_of "$on_main").x line, for example: scripts/release-core.sh ${on_main%-dev}-rc.1"
    fi

    # The same rule scripts/check-version-change.sh holds the release's pull request to, before anything slow runs.
    if [[ $on_main != *-dev ]] && [ "$version" != "$on_main" ] && ! later_version "$on_main" "$version"; then
        fail "main is at $on_main, and $version doesn't come after it. Release a later version."
    fi

    step "Comparing Core's API with the last final release"
    "$repo_dir/scripts/check-api-since-release.sh" "$version" || fail "Core's API lost lines since the last final release; see above"

    # Before the version is set: the check builds the iOS framework from the Core that's published, and <version>
    # isn't yet. CI checks only the lowest and the newest SDK when a change merges.
    step "Checking the React Native package on every Expo SDK it supports"
    "$repo_dir/react-native/lokal-core-expo-sdk/scripts/check-expo-sdks.sh" | { grep -E '^(Expo SDK [0-9]+: |Not a Mac|Core .* checking Android only)' || true; } || fail "the React Native package doesn't install or prebuild on an Expo SDK it supports; run react-native/lokal-core-expo-sdk/scripts/check-expo-sdks.sh to see why"

    step "Setting the version to $version"
    "$repo_dir/scripts/set-version.sh" "$version" || fail "couldn't set the version everywhere; see above. Fix the cause, discard what was set (git checkout -- .), then run this again."
    # A final release takes what the changelog has under "Unreleased" as its own: its heading goes in below that
    # one, which stays for what comes next. A pre-release leaves the changelog as it is. No date, so that a run
    # on another day writes the same commit.
    if [[ $version != *-* ]] && ! grep -qxF "## $version" CHANGELOG.md; then
        grep -qxF '## Unreleased' CHANGELOG.md || fail "CHANGELOG.md has no \"## Unreleased\" heading for $version to go under. Discard the version this run set (git checkout -- .), and put the heading back through a pull request first."
        awk -v heading="## $version" '{ print } $0 == "## Unreleased" && !done { print ""; print heading; done = 1 }' CHANGELOG.md > CHANGELOG.md.new
        mv CHANGELOG.md.new CHANGELOG.md
    fi
    git status --short

    step "Running Core's checks"
    (cd "$repo_dir/kmp" && ./gradlew test checkKotlinAbi --console=plain -q)
    (cd "$repo_dir/react-native" && npm --workspace @lokal-dev/react-native-core test > /dev/null) || fail "the React Native package's tests failed; run them in react-native/ to see why"
    echo "Gradle tests, ABI check and package tests passed."

    if $dry_run; then
        echo
        echo "Dry run done: nothing was committed, tagged or pushed."
        exit 0
    fi

    step "Opening the release's pull request"
    [ -n "$(git status --porcelain)" ] || fail "main already has version $version, with no release of it, so there's nothing for a release to set. A version is set by releasing it: scripts/check-version-change.sh keeps a pull request from setting one. Release the next version."
    # A branch of this name, here or on GitHub, is this script's to use only at the commit an earlier run wrote down.
    made="$(made_commit)"
    here="$(git rev-parse -q --verify "refs/heads/$release_branch" || true)"
    there="$(git ls-remote origin "refs/heads/$release_branch" | cut -f1)"
    [ -z "$here" ] || [ "$here" = "$made" ] || fail "the branch $release_branch here isn't one this script made. Rename or delete it, discard the version this run set (git checkout -- .), then run this again."
    [ -z "$there" ] || [ "$there" = "$made" ] || fail "GitHub has a branch $release_branch that this script didn't make. Look at it there and delete it, discard the version this run set (git checkout -- .), then run this again."
    if [ -n "$there" ] && [ "$(git rev-parse "$made^")" = "$(git rev-parse HEAD)" ] && git diff --quiet "$made"; then
        # An earlier run stopped between pushing the release's commit and opening its pull request, and main is as
        # it was: that commit is this release, to the letter. It's used as it is.
        git checkout --quiet -- .
    else
        [ -z "$there" ] || fail "GitHub has $release_branch from an earlier run, made before main changed. Delete it there (git push origin --delete $release_branch), discard the version this run set (git checkout -- .), then run this again."
        # Back on main before anything goes to GitHub: if a step after this fails, this can be run again as it is.
        git checkout --quiet -B "$release_branch"
        git add -A
        if ! git commit --quiet -m "Release Core $version"; then
            git reset --quiet
            git checkout --quiet main
            # The branch just made, or moved here from the commit on record, has nothing of the release on it.
            git branch --quiet -D "$release_branch"
            git config --local --unset "lokal-release.$tag.commit" 2> /dev/null || true
            fail "couldn't commit the release; see above. The version is set in the working tree, as after a dry run."
        fi
        git checkout --quiet main
        git config --local "lokal-release.$tag.commit" "$(git rev-parse "refs/heads/$release_branch")"
        git push --quiet origin "$release_branch"
    fi
    # The description's last line tells CodeRabbit not to review this pull request: it only sets the version. The
    # line works from the description only, not from a comment.
    gh pr create --base main --head "$release_branch" --title "Release Core $version" \
        --body "Sets the version to $version. Made by \`scripts/release-core.sh\`, which tags the merged commit \`$tag\`; the tag starts the release.

@coderabbitai ignore" > /dev/null
    # GitHub lists a pull request a moment after it's opened.
    tries=0
    found=''
    while [ -z "$found" ] && [ $tries -lt 10 ]; do
        found="$(release_pull_request 2> /dev/null)" || found=''
        [ -n "$found" ] || { sleep 3; tries=$((tries + 1)); }
    done
    read -r pull_request state merged queued head author <<< "$found"
    [ -n "${pull_request:-}" ] || fail "opened the release's pull request, but can't find it. Look at the repository's pull requests, then run this again."
    echo "Pull request #$pull_request."
fi

# A tag that's here on the merged commit is someone's word that the commit is the release. Short of that, the pull
# request has to be the one this script made.
if [ -z "$release_commit" ] || ! git rev-parse -q --verify "refs/tags/$tag" > /dev/null; then
    check_its_ours
fi

# The queue runs the checks main requires on the release as it will merge, and merges it.
if [ -z "$release_commit" ]; then
    step "Waiting for pull request #$pull_request to merge through main's queue"
    was_queued=false
    [ "$queued" != queued ] || was_queued=true
    tries=0
    unqueued=0
    refusals=0
    silent=0
    refusal=''
    while :; do
        # A pull request just opened can't be queued until GitHub has looked at it, so this is tried until it's taken.
        if ! $was_queued; then
            if refused="$(enqueue "$pull_request" "$head" 2>&1)"; then
                was_queued=true
                unqueued=0
            else
                [ "$refused" = "$refusal" ] || echo "Not in the queue yet: $refused"
                refusal="$refused"
                # Long enough for GitHub to take a new pull request in; a refusal that lasts is one to look at.
                refusals=$((refusals + 1))
                [ $refusals -lt 45 ] || fail "pull request #$pull_request couldn't be put in the merge queue in 15 minutes: $refusal. Look at it on GitHub, then run this again."
            fi
        fi
        sleep 20
        tries=$((tries + 1))
        [ $tries -lt 270 ] || fail "pull request #$pull_request hasn't merged after 90 minutes. Look at it on GitHub, then run this again."
        # A read that fails, or says nothing, is tried again: GitHub not answering once isn't the release failing.
        # Fifteen in a row is GitHub not answering at all.
        found="$(pull_request_now "$pull_request" 2> /dev/null)" || found=''
        if [ -z "$found" ]; then
            silent=$((silent + 1))
            [ $silent -lt 15 ] || fail "can't read pull request #$pull_request from GitHub. Look at it there, then run this again."
            continue
        fi
        silent=0
        read -r state merged queued now_head <<< "$found"
        case "${state:-}" in
            MERGED)
                # Merged with more commits than this script made is as bad as waiting with them, and past stopping.
                [ "$now_head" = "$head" ] || fail "pull request #$pull_request merged with more commits on its branch ($now_head). $version is on main but isn't tagged or released. Look at what merged, then release the next version."
                # The merged commit is named a moment after the pull request shows as merged.
                [ "$merged" = - ] || { release_commit="$merged"; break; }
                ;;
            OPEN)
                [ "$now_head" = "$head" ] || fail "pull request #$pull_request's branch got more commits ($now_head). Look at it on GitHub; close it to start the release over."
                # Out of the queue on two reads running, not one: the entry can be gone a moment before the merge shows.
                if [ "$queued" = queued ]; then
                    # Also when the answer to queueing it was lost: it's in the queue, at this commit.
                    was_queued=true
                    unqueued=0
                elif $was_queued; then
                    unqueued=$((unqueued + 1))
                    [ $unqueued -lt 2 ] || fail "pull request #$pull_request left the merge queue without merging: a check failed, or it was taken out. Look at it on GitHub, fix the cause, and run this again; it's queued again."
                else
                    unqueued=0
                fi
                ;;
            *) fail "pull request #$pull_request was closed without merging. Run this again to start the release over." ;;
        esac
    done
    echo "Merged as $release_commit."
fi

step "Tagging $release_commit as $tag"
git fetch --quiet origin main
git merge --quiet --ff-only origin/main
git merge-base --is-ancestor "$release_commit" origin/main 2> /dev/null || fail "the merged commit $release_commit isn't on GitHub's main"
# The tag has to be the version it names: publish-core.yml checks the same, and stops if it isn't.
grep -qx "coreSdkVersion=$version" <(git show "$release_commit:kmp/gradle.properties") || fail "$release_commit doesn't set the version to $version"
# The API was compared before the pull request opened, and other pull requests may have merged before this one did.
# What gets tagged is compared again, as it merged: a release can't be taken back.
checkout="$(mktemp -d)"
remove_checkout() {
    git worktree remove --force "$checkout/release" 2> /dev/null || true
    rm -rf "$checkout"
    git worktree prune
}
trap remove_checkout EXIT
git worktree add --quiet --detach "$checkout/release" "$release_commit"
api_grew=true
"$checkout/release/scripts/check-api-since-release.sh" "$version" || api_grew=false
remove_checkout
trap - EXIT
$api_grew || fail "main lost API before the release merged; see above. $version is on main but isn't tagged or released. Bring the API back through a pull request, then release the next version."
if git rev-parse -q --verify "refs/tags/$tag" > /dev/null; then
    [ "$(git rev-list -n1 "$tag")" = "$release_commit" ] || fail "tag $tag is here already, and not on $release_commit"
else
    git tag "$tag" "$release_commit"
fi
git push origin "$tag"
# The release branch has done its work. It's removed only where it's still what this release made: here at the commit
# written down, on GitHub at the commit that merged. One that has moved is someone's, and is left.
made="$(made_commit)"
if [ -n "$made" ] && [ "$(git rev-parse -q --verify "refs/heads/$release_branch" || true)" = "$made" ]; then
    # Not worth stopping a release for: the tag is pushed, and what's left to do is on GitHub.
    git branch --quiet -D "$release_branch" 2> /dev/null || echo "Couldn't delete the branch $release_branch here; it's left."
fi
# The lease makes it one step: GitHub deletes the branch only while it's at the commit that merged, and refuses if
# it has moved since. Nothing is forced over: a commit pushed there a moment ago stays.
if ! git push --quiet --force-with-lease="refs/heads/$release_branch:$head" origin ":refs/heads/$release_branch" 2> /dev/null; then
    if [ -n "$(git ls-remote origin "refs/heads/$release_branch" 2> /dev/null)" ]; then
        echo "The branch $release_branch on GitHub has moved since the release merged; it's left."
    fi
fi
git config --local --unset "lokal-release.$tag.commit" 2> /dev/null || true

this_repository="$(gh repo view --json nameWithOwner --jq .nameWithOwner)"

# The run of publish-core.yml that pushing this tag started: on the tag, at this commit. A run takes a few seconds to
# appear.
tag_run() {
    local id='' tries=0 commit
    commit="$release_commit"
    while [ -z "$id" ] && [ $tries -lt 30 ]; do
        id="$(gh run list --repo "$this_repository" --workflow publish-core.yml --event push --branch "$tag" --limit 5 \
            --json databaseId,headSha --jq "[.[] | select(.headSha == \"$commit\")] | first | .databaseId // empty")"
        [ -n "$id" ] || { sleep 4; tries=$((tries + 1)); }
    done
    [ -n "$id" ] || fail "no run of publish-core.yml appeared for $tag. Look at $this_repository's Actions tab."
    echo "$id"
}

# The workflow's last job publishes the React Native package once Core can be downloaded, which step 6 brings about.
# So what's waited for here is its release job, not the whole run: waiting for the run would wait for itself.
# Succeeds when the release job has. Returns 1 when it, or the run, ended any other way, and 2 when neither has ended
# an hour on.
wait_for_release_job() {
    local state tries=0
    while [ $tries -lt 240 ]; do
        state="$(gh run view "$publish_run" --repo "$this_repository" --json status,jobs \
            --jq '"\(.status) \([.jobs[] | select(.name == "release") | .conclusion] | first // "")"' 2> /dev/null || true)"
        case $state in
            *' success') return 0 ;;
            *' failure' | *' cancelled' | *' skipped' | *' timed_out' | 'completed '*) return 1 ;;
        esac
        sleep 15
        tries=$((tries + 1))
    done
    return 2
}

step "Waiting for GitHub to build and sign Core $version"
publish_run="$(tag_run)"
waited=0
wait_for_release_job || waited=$?
case $waited in
    0) ;;
    2) fail "publish-core.yml hasn't made the release an hour on, and hasn't failed: gh run view $publish_run --repo $this_repository. Once its release job has passed, run this again: it goes on from here." ;;
    *) fail "publish-core.yml didn't make the release: gh run view $publish_run --repo $this_repository --log-failed. Fix the cause, re-run it there, then run step 6 by hand (see the top of this script)." ;;
esac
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

echo "Core $version is published at $MAVEN_REPOSITORY."

step "Waiting for GitHub to publish $PACKAGE $version to npm"
wait_for_npm "$publish_run" "$this_repository"
