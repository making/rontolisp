#!/usr/bin/env bash
# Cuts a release: a commit on top of one of develop's whose version is the release's date,
# and the tags that release it (.kb/session-workflow.md, "Cutting a release"). develop
# keeps its SNAPSHOT version and never gets the commit back.
#
# Usage: cut-release.sh [YYYYMMDD [COMMIT]]
#   YYYYMMDD  the version: today in Japan by default
#   COMMIT    the commit of develop to release: origin/develop's tip by default
#
# The commit goes straight into the repository, through an index of its own, so no working
# tree is touched. Nothing is pushed: the command that releases is printed.
set -euo pipefail

die() {
	echo "cut-release: $1" >&2
	exit 1
}

version=${1:-$(TZ=Asia/Tokyo date +%Y%m%d)}
[[ $version =~ ^20[0-9]{2}(0[1-9]|1[0-2])(0[1-9]|[12][0-9]|3[01])$ ]] || die "not a date, YYYYMMDD: $version"
tags=("$version" "lispresen-$version")

cd "$(git rev-parse --show-toplevel)"
git fetch --quiet origin develop
base=$(git rev-parse --verify --quiet "${2:-origin/develop}^{commit}") || die "no such commit: $2"
git merge-base --is-ancestor "$base" origin/develop || die "not a commit of origin/develop: $base"
# The push of a tag runs the workflows of the tag's own commit.
git cat-file -e "$base:.github/workflows/release.yaml" 2>/dev/null || die "no release workflow in $base"

# A version Maven Central holds is never replaced, so neither is its tag.
taken=$(
	git tag --list "${tags[@]}"
	git ls-remote --tags origin "${tags[@]/#/refs/tags/}" | sed 's|.*refs/tags/||'
)
[[ -z $taken ]] || die "already a tag, here or on origin: $(sort -u <<<"$taken" | paste -sd ' ' -)"

snapshot=$(awk -F '[<>]' '/<version>/ { print $3; exit }' <<<"$(git show "$base:pom.xml")")
[[ $snapshot == *-SNAPSHOT ]] || die "the version of $base is no snapshot: $snapshot"

GIT_INDEX_FILE=$(git rev-parse --git-path cut-release.index)
export GIT_INDEX_FILE
git read-tree "$base"

# rewrite <sed script> <pathspec>...: edits the commit's files that name its version
rewrite() {
	local script=$1 path mode blob
	shift
	while IFS= read -r -d '' path; do
		path=${path#"$base:"}
		mode=$(git ls-files --stage -- "$path" | cut -d ' ' -f 1)
		blob=$(git cat-file blob "$base:$path" | sed -E "$script" | git hash-object -w --stdin)
		git update-index --cacheinfo "$mode,$blob,$path"
	done < <(git grep -z -lIF "$snapshot" "$base" -- "$@")
}

# Every pom, and elsewhere the jar the tree builds and the coordinates of its projects.
# What is left names the snapshot itself: its release's URLs, what was measured with it.
old=${snapshot//./\\.}
rewrite "s/$old/$version/g" '*pom.xml'
rewrite "s/(target\/rontolisp-)$old(-exec\.jar)/\1$version\2/g
	s/(am\.ik\.[a-z.]+:[a-z0-9-]+:)$old/\1$version/g" ':!*pom.xml' ':!.kb' ':!.todo'
tree=$(git write-tree)

# The projects Maven Central holds are the ones with its plugin: the release deploys them
# all, and none of them may need a snapshot.
published=$(git grep -lF 'central-publishing-maven-plugin' "$tree" -- '*pom.xml' | sed 's/^[^:]*://' | sort)
released=$(git show "$tree:.github/release/pom.xml" |
	sed -nE 's|.*<module>\.\./\.\.(/.*)?</module>.*|\1/pom.xml|p' | sed 's|^/||' | sort)
[[ $published == "$released" ]] ||
	die "not the modules of .github/release/pom.xml (<) but the published projects (>):
$(diff <(echo "$released") <(echo "$published"))"
# shellcheck disable=SC2086
if git grep -n -e '-SNAPSHOT' "$tree" -- $published .github/release/pom.xml; then
	die "a snapshot is left in the projects to publish"
fi

commit=$(git commit-tree "$tree" -p "$base" -m "Release $version")
for tag in "${tags[@]}"; do
	git tag "$tag" "$commit"
done

cat <<END
$version is $commit, cut from $(git log -1 --format='%h (%s)' "$base"):
$(git diff --shortstat "$base" "$commit")
The push of its tags releases it, which cannot be taken back:
  git push origin ${tags[*]/#/refs/tags/}
To drop it instead:
  git tag -d ${tags[*]}
END
