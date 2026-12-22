#!/usr/bin/env bash
# Re-runs a failed run whose only trouble is a job GitHub found no hosted runner for
# (.kb/session-workflow.md, "A job no runner took"). Such a job ends `cancelled` after 15
# minutes with no step run, and only its annotation says why. A run with a job that really
# failed is left alone.
#
# Usage: rerun-unacquired.sh <run-id> <attempt>
# Needs GH_TOKEN with actions: write (the re-run) and checks: read (the annotations).
# DRY_RUN=1 prints the decision only.
set -euo pipefail

run="$1"
attempt="$2"
repo="$GITHUB_REPOSITORY"
max_attempts=6

jobs=$(gh api --paginate "repos/$repo/actions/runs/$run/attempts/$attempt/jobs?per_page=100" \
	--jq '.jobs[] | "\(.conclusion) \(.id) \(.name)"')
if failed=$(grep -Ev '^(success|skipped|neutral|cancelled) ' <<<"$jobs"); then
	echo "not re-run, a job failed by itself:"$'\n'"$failed"
	exit 0
fi

unacquired=""
while read -r _ id name; do
	messages=$(gh api "repos/$repo/check-runs/$id/annotations" --jq '.[].message')
	if [[ "$messages" == *'was not acquired by Runner'* ]]; then
		unacquired+="${unacquired:+, }$name"
	fi
done < <(grep '^cancelled ' <<<"$jobs" || true)
if [[ -z "$unacquired" ]]; then
	echo "not re-run, no job was refused a runner"
	exit 0
fi
if ((attempt >= max_attempts)); then
	echo "::error::no runner in $attempt attempts for $unacquired (run $run)"
	exit 1
fi
echo "::notice::re-running run $run after attempt $attempt: no runner for $unacquired"
if [[ -z "${DRY_RUN:-}" ]]; then
	gh run rerun "$run" --repo "$repo" --failed
fi
