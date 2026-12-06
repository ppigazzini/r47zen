#!/bin/bash
# Choose which -dev pre-releases prune-dev-releases.yml deletes.
#
# android-ci publishes a -dev pre-release per commit pair, and its build gate
# skips a pair whose release exists, so the newest few must stay. The newest
# --keep-min stay whatever their age; of the rest, those published within
# --keep-days stay and the others go. Only a pre-release whose tag ends in -dev
# is considered: a production release is a full release tagged
# r47zen-v<version>, so it can match neither half of the filter.
#
# Input is what `gh release list --json tagName,isPrerelease,publishedAt` returns,
# in any order; the newest is the latest publishedAt, the time each build went
# out. (createdAt is the date of the release's commit, which builds of one commit
# share.) A publishedAt jq cannot read fails the run, so nothing is deleted on a
# date it misread.
#
# Prints one line per -dev pre-release, newest first: keep or delete, the tag,
# and its publishedAt, separated by tabs.

set -Eeuo pipefail

usage() {
    cat <<'EOF'
Usage:
    scripts/android/select_dev_releases_to_prune.sh --releases-json <file>
      --keep-min <n >= 1> --keep-days <n >= 0> [--now <epoch seconds>]
EOF
}

releases_json=""
keep_min=""
keep_days=""
now="$(date -u +%s)"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --releases-json | --keep-min | --keep-days | --now)
            [[ $# -ge 2 ]] || {
                echo "$1 takes a value." >&2
                exit 2
            }
            case "$1" in
                --releases-json) releases_json="$2" ;;
                --keep-min) keep_min="$2" ;;
                --keep-days) keep_days="$2" ;;
                --now) now="$2" ;;
            esac
            shift 2
            ;;
        --help | -h)
            usage
            exit 0
            ;;
        *)
            echo "Unknown argument: $1" >&2
            usage >&2
            exit 2
            ;;
    esac
done
[[ -f "$releases_json" && "$now" =~ ^[0-9]+$ ]] || {
    usage >&2
    exit 2
}
# Keeping none would let a prune delete the release the build gate keys on.
if [[ ! "$keep_min" =~ ^[1-9][0-9]{0,5}$ || ! "$keep_days" =~ ^[0-9]{1,5}$ ]]; then
    echo "keep_min must be a positive integer and keep_days a non-negative integer; got keep_min='$keep_min' keep_days='$keep_days'." >&2
    exit 2
fi

jq -r --argjson keep "$keep_min" --argjson cutoff "$((now - keep_days * 86400))" '
    [.[] | select(.isPrerelease == true and (.tagName | endswith("-dev")))]
    | sort_by(.publishedAt) | reverse
    | to_entries[]
    | (.value.publishedAt | fromdateiso8601) as $published
    | (if .key < $keep or $published >= $cutoff then "keep" else "delete" end)
      + "\t" + .value.tagName + "\t" + .value.publishedAt
' "$releases_json"
