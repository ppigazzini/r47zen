#!/bin/bash
# Contract: decide_dev_build.sh builds every android-ci run that has something
# new to build, skips one whose pair's -dev release carries its APK, and
# publishes exactly the runs on main that build.
#
# The table crosses the events android-ci runs on with main and another ref,
# and the APK count gh gave: 1 or more, 0 (a canceled publish), and empty (a
# failed call or no release). A dispatch builds whatever the count, a failed
# call builds rather than skips, and only a build on main from a push, the
# schedule, or a dispatch publishes. The dev build is named
# <version>-<run>.<attempt> from the defaults file, and a version name that is
# not major.minor.patch is refused. Pure host test.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
DECIDE="$SCRIPT_DIR/decide_dev_build.sh"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
printf 'R47_DEFAULT_ANDROID_VERSION_CODE=19\nR47_DEFAULT_ANDROID_VERSION_NAME=0.5.1\n' >"$work/defaults"

decide() { # EVENT REF APKS: should_run and publishes, on one line
    bash "$DECIDE" --event "$1" --ref "$2" --published-apks "$3" --defaults "$work/defaults" \
        --run-number 812 --run-attempt 2 2>/dev/null | grep -E '^(should_run|publishes)=' | paste -sd ' ' -
}

# event ref apks -> should_run publishes
while read -r event ref apks should_run publishes; do
    [ -n "$event" ] || continue
    [ "$apks" != - ] || apks=""
    want="should_run=$should_run publishes=$publishes"
    got="$(decide "$event" "$ref" "$apks")"
    [ "$got" = "$want" ] ||
        contract_fail "$event on $ref with apks '${apks}': expected '$want', got '$got'."
done <<'TABLE'
push              refs/heads/main      1   false false
push              refs/heads/main      3   false false
push              refs/heads/main      0   true  true
push              refs/heads/main      -   true  true
push              refs/heads/main      x   true  true
push              refs/heads/github_ci 1   false false
push              refs/heads/github_ci -   true  false
schedule          refs/heads/main      1   false false
schedule          refs/heads/main      -   true  true
workflow_dispatch refs/heads/main      1   true  true
workflow_dispatch refs/heads/main      -   true  true
workflow_dispatch refs/heads/github_ci 1   true  false
pull_request      refs/pull/7/merge    -   true  false
pull_request      refs/pull/7/merge    1   false false
TABLE

expected="should_run=true
publishes=true
dev_version_code=812
dev_version_name=0.5.1
dev_version=0.5.1-812.2
dev_build_token=812.2"
got="$(bash "$DECIDE" --event push --ref refs/heads/main --published-apks "" --defaults "$work/defaults" \
    --run-number 812 --run-attempt 2 2>/dev/null)"
[ "$got" = "$expected" ] ||
    contract_fail "the dev build's outputs are wrong:" "$(diff <(echo "$expected") <(echo "$got") || true)"

printf 'R47_DEFAULT_ANDROID_VERSION_NAME=0.5.1-rc1\n' >"$work/defaults"
if bash "$DECIDE" --event push --ref refs/heads/main --published-apks "" --defaults "$work/defaults" \
    --run-number 812 --run-attempt 2 >/dev/null 2>&1; then
    contract_fail "a version name that is not major.minor.patch was taken as a dev build's base."
fi

contract_pass "decide_dev_build.sh builds what is new, skips a pair already published, builds on a failed gh call, and publishes only builds on main."
