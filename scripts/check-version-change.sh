#!/usr/bin/env bash
# Checks how a change to main changes Core's version, if it does.
#
#   scripts/check-version-change.sh <base> [--each-commit]
#
# The version main has is the last one released, and it changes in two ways only:
#
# - A release sets the next version, in a pull request that changes nothing but the version: that's what
#   scripts/release-core.sh opens. So every version is one commit, and nothing else rides in with it. A final
#   release's also has the version's heading in CHANGELOG.md, below "Unreleased".
# - A change that means to break the API sets the next line's placeholder, 2.0.0-dev after any 1.x, in the same pull
#   request. It says the next release is a major one, which is what lets the change past the API check
#   (scripts/check-api-since-release.sh). A placeholder is never released: the release sets a real 2.x over it.
#   Until the line main is on has a final release (before 1.0.0, and again before 2.0.0) there's no API to break
#   yet, and no placeholder.
#
# Anything else fails here, with what to do about it. <base> is the commit main was at: the change is <base>..HEAD,
# taken as one. With --each-commit every commit since <base> is taken by itself, for a push that brought several
# pull requests.
#
# CI runs it on every change to main (.github/workflows/ci.yml).
set -euo pipefail

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$repo_dir"

# Where the version is kept: what scripts/set-version.sh writes, and the changelog, where scripts/release-core.sh
# writes a final release's heading.
CHANGELOG=CHANGELOG.md
VERSION_FILES=(
    kmp/gradle.properties
    react-native/lokal-core-expo-sdk/package.json
    react-native/expo-consumer/package.json
    react-native/package-lock.json
    "$CHANGELOG"
)

base=${1:-}
each=false
[ "${2:-}" != --each-commit ] || each=true
[ -n "$base" ] && { [ $# -eq 1 ] || { $each && [ $# -eq 2 ]; }; } \
    || { echo "usage: scripts/check-version-change.sh <base> [--each-commit]" >&2; exit 2; }
git rev-parse -q --verify "$base^{commit}" > /dev/null || { echo "check-version-change: $base isn't a commit here" >&2; exit 2; }

# Nothing, for a commit that doesn't have the file: one from before the version was kept there.
version_at() {
    { git show "$1:kmp/gradle.properties" 2> /dev/null || true; } | sed -n 's/^coreSdkVersion=//p'
}
# The coreSdkVersion lines a commit has, as they are. An empty one counts: it's the last that the build takes.
entries_at() {
    { git show "$1:kmp/gradle.properties" 2> /dev/null || true; } | grep '^coreSdkVersion=' || true
}
line_of() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    if [ "${BASH_REMATCH[1]}" = 0 ]; then echo "0.${BASH_REMATCH[2]}"; else echo "${BASH_REMATCH[1]}"; fi
}
# One line holding one version.
is_version() {
    [ "$(grep -c . <<< "$1")" = 1 ] && [[ $1 =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]]
}
next_line_version() {
    [[ $1 =~ ^([0-9]+)\.([0-9]+)\. ]]
    if [ "${BASH_REMATCH[1]}" = 0 ]; then echo "0.$((BASH_REMATCH[2] + 1)).0"; else echo "$((BASH_REMATCH[1] + 1)).0.0"; fi
}

# Checks the change <from>..<to>. Says what's wrong and returns 1, or returns 0.
check() {
    local from=$1 to=$2 old new entries others placeholder released tag tagged file stray
    old="$(version_at "$from")"
    new="$(version_at "$to")"
    # A commit from before the version was kept here has none: nothing to compare.
    [ -n "$old" ] || return 0
    if [ -z "$new" ]; then
        cat <<MESSAGE
This change takes Core's version, $old, out of kmp/gradle.properties.

Why this fails
  That file's coreSdkVersion line is where the version is kept: the build, the release scripts and these checks
  read it there.

How to pass
  Put the line back as it was:
      coreSdkVersion=$old
MESSAGE
        return 1
    fi
    # Unchanged, with the lines it had: a second line, even an empty one after the first, is a change.
    entries="$(entries_at "$to" | grep -c '' || true)"
    if [ "$old" = "$new" ] && { [ "$entries" = 1 ] || [ "$(entries_at "$from")" = "$(entries_at "$to")" ]; }; then
        return 0
    fi
    # One line, and a version: the checks below, and everything that reads the file, take it for one.
    if [ "$entries" != 1 ] || ! is_version "$new"; then
        cat <<MESSAGE
This change leaves kmp/gradle.properties with this for Core's version:

$(entries_at "$to" | sed 's/^/  /')

Why this fails
  The version is one coreSdkVersion line holding one version, such as 1.2.0 or 1.2.0-rc.1. With two lines, the
  build takes the last, and these checks can't tell which is meant.

How to pass
  Leave one line, with the version main has$(is_version "$old" && printf ':\n      coreSdkVersion=%s' "$old" || echo .)
MESSAGE
        return 1
    fi
    # What main had wasn't a version: only a push round these checks leaves that, and this change puts it right.
    is_version "$old" || return 0

    if [[ $new == *-dev ]]; then
        if [[ $old == *-dev ]]; then
            cat <<MESSAGE
This change sets Core's version from $old to $new.

Why this fails
  main is at a placeholder already: $old says the next release is a major one, and that's all a placeholder
  says. There's nothing for another one to add.

How to pass
  Leave the version as it is:
      scripts/set-version.sh $old
  To release, run scripts/release-core.sh with a real version of the $(line_of "$old").x line.
MESSAGE
            return 1
        fi
        placeholder="$(next_line_version "$old")-dev"
        # A placeholder lets a change break the API of a final release of the line main is on. Before that line has
        # one (at 1.0.0-rc.1, and again at 2.0.0-rc.1) its API may change as it is, and the next line's placeholder
        # would only keep that final release from being made: from a main at 2.0.0-dev, 1.0.0 can't be released.
        # A final version on main is a final release, or one being made: its tag comes after its commit merges.
        # Any final release of the line will do, not the nearest tag: that may be another line's, merged in.
        released=''
        if [[ $old != *-* ]]; then
            released=$old
        else
            while IFS= read -r tag; do
                tagged=${tag#core-v}
                [[ $tagged =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || continue
                [ "$(line_of "$tagged")" != "$(line_of "$old")" ] || { released=$tagged; break; }
            done < <(git tag --merged "$to" --list 'core-v*')
        fi
        if [ -z "$released" ]; then
            cat <<MESSAGE
This change sets Core's version from $old to $new.

Why this fails
  A -dev version is the placeholder a change sets to break the API of a final release. main is at $old, and no
  final release of the $(line_of "$old").x line is tagged before this commit: until ${old%%-*} is out, that line's API may
  change without a placeholder, and the next line's would keep ${old%%-*} from being released.

How to pass
  Leave the version as it is:
      scripts/set-version.sh $old
  The change itself needs nothing more. If that line does have a final release and its tag is missing here,
  fetch the tags and run this again: git fetch --tags

More: "The public API" in CONTRIBUTING.md.
MESSAGE
            return 1
        fi
        [ "$new" != "$placeholder" ] || return 0
        cat <<MESSAGE
This change sets Core's version from $old to $new.

Why this fails
  A -dev version is a placeholder with one meaning: the next release is a major one, and the API may break. It's
  never released. The version on main is $old, so the only placeholder there can be is $placeholder.

How to pass: choose one
  1. You mean to break the API:
         scripts/set-version.sh $placeholder
  2. You don't:
         scripts/set-version.sh $old
     A version that isn't a placeholder is set by releasing it: scripts/release-core.sh <version>.
MESSAGE
        return 1
    fi

    # A real version. After a placeholder, it's one of the line the placeholder declared.
    if [[ $old == *-dev ]] && [ "$(line_of "$new")" != "$(line_of "$old")" ]; then
        cat <<MESSAGE
This change sets Core's version from $old to $new.

Why this fails
  main is at $old: a change that broke the API said, with that placeholder, that the next release is a major
  one. $new isn't on the $(line_of "$old").x line, so SDKs built on the line before would be paired with it, and fail.

How to pass
  Release a version of the $(line_of "$old").x line, or a pre-release of one:
      scripts/release-core.sh ${old%-dev}
MESSAGE
        return 1
    fi

    # Only a release sets a real version, and a release changes nothing else: no other file, and in the files that
    # keep the version, no line but the ones scripts/set-version.sh writes. A line that went is one of those with
    # the old version, and a line that came is one with the new.
    others="$(git diff --name-only "$from" "$to" | grep -vxF "$(printf '%s\n' "${VERSION_FILES[@]}")" || true)"
    for file in "${VERSION_FILES[@]}"; do
        if [ "$file" = "$CHANGELOG" ]; then
            # The changelog is as it was, or, for a final version, exactly what scripts/release-core.sh makes of it:
            # the version's heading, once, straight below "Unreleased". A heading anywhere else would leave the
            # release's lines under "Unreleased".
            git diff --quiet "$from" "$to" -- "$file" && continue
            if [[ $new != *-* ]] && diff -q \
                <(git show "$from:$file" 2> /dev/null | awk -v heading="## $new" '{ print } $0 == "## Unreleased" && !done { print ""; print heading; done = 1 }') \
                <(git show "$to:$file" 2> /dev/null) > /dev/null; then
                continue
            fi
            others="${others:+$others
}$file, in more than a final version's heading below \"Unreleased\""
            continue
        fi
        stray="$(git diff --unified=0 "$from" "$to" -- "$file" | awk -v old="$old" -v new="$new" '
            function version_line(line, version,    name, i) {
                sub(/^[[:space:]]+/, "", line); sub(/,?[[:space:]]*$/, "", line)
                if (line == "coreSdkVersion=" version) return 1
                names[1] = "version"; names[2] = "nativeVersion"; names[3] = "@lokal-dev/react-native-core"
                for (i = 1; i <= 3; i++) if (line == "\"" names[i] "\": \"" version "\"") return 1
                return 0
            }
            /^(---|\+\+\+) / { next }
            /^-/ { if (!version_line(substr($0, 2), old)) print }
            /^\+/ { if (!version_line(substr($0, 2), new)) print }
        ')"
        [ -z "$stray" ] || others="${others:+$others
}$file, in lines that aren't the version's"
    done
    [ -n "$others" ] || return 0
    echo "This change sets Core's version from $old to $new, and also changes $(grep -c . <<< "$others") other thing(s):"
    echo
    sed 's/^/  /' <<< "$others" | sed -n '1,10p'
    [ "$(grep -c . <<< "$others")" -le 10 ] || echo "  ... and $(($(grep -c . <<< "$others") - 10)) more"
    cat <<MESSAGE

Why this fails
  A version is set by releasing it, in a pull request that changes nothing but the version: the one
  scripts/release-core.sh opens. That keeps each version to one commit, with nothing else in it.

How to pass: choose one
  1. You didn't mean to change the version:
         scripts/set-version.sh $old
  2. You want to release $new:
     merge this without the version change (the command above), then run
         scripts/release-core.sh $new
  3. You mean to break the API:
     set the placeholder, not a version:
         scripts/set-version.sh $(next_line_version "$old")-dev

More: "The public API" in CONTRIBUTING.md.
MESSAGE
    return 1
}

if $each; then
    # Oldest first, along main: what each pull request merged as.
    previous=$base
    for commit in $(git rev-list --reverse --first-parent "$base..HEAD"); do
        check "$previous" "$commit" || { echo; echo "(in $(git log -1 --format='%h %s' "$commit"))"; exit 1; }
        previous=$commit
    done
else
    check "$base" HEAD || exit 1
fi
new="$(version_at HEAD)"
old="$(version_at "$base")"
if [ "$old" = "$new" ]; then
    echo "Core's version is unchanged: ${new:-none}."
elif [ -z "$old" ] || [ -z "$new" ]; then
    echo "Core's version is ${new:-not kept here}; $base has ${old:-none} to compare it with."
else
    echo "Core's version goes from $old to $new, as a $([[ $new == *-dev ]] && echo "placeholder for a major release" || echo release) does."
fi
