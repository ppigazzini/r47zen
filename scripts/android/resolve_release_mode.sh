#!/bin/bash
# Print the mode of an android-release.yml dispatch, which every later job's
# condition reads: dry-run (build, sign with a key the run makes, verify, and
# publish nothing), github (publish the release on GitHub only), or play
# (publish on GitHub, then upload to the Play track).
#
# Two of the input combinations fit no mode and are refused before anything
# builds: a dry run with a Play track, which names a track it would not
# upload to, and a real release off main, which would build a release from a
# commit main never had. test_release_mode_contract.py runs this for every
# combination and simulates each job's condition on what it prints.
#
# Usage: resolve_release_mode.sh REF DRY_RUN PLAY_TRACK
# Exits 1 on a refused combination, 2 on a malformed argument.

set -Eeuo pipefail

[ "$#" -eq 3 ] || {
    echo "usage: $0 REF DRY_RUN PLAY_TRACK" >&2
    exit 2
}
ref="$1" dry_run="$2" track="$3"
case "$dry_run" in
    true | false) ;;
    *)
        echo "dry_run is '$dry_run', not true or false." >&2
        exit 2
        ;;
esac
[ -n "$track" ] || {
    echo "play_track is empty; none publishes on GitHub only." >&2
    exit 2
}

if [ "$dry_run" = true ]; then
    if [ "$track" != none ]; then
        echo "a dry run takes play_track none, got ${track}." >&2
        exit 1
    fi
    echo dry-run
    exit 0
fi
if [ "$ref" != refs/heads/main ]; then
    echo "a real release runs from main; ${ref} takes dry_run true." >&2
    exit 1
fi
if [ "$track" = none ]; then
    echo github
else
    echo play
fi
