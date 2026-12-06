#!/bin/bash
# Contract: scripts/android/check_actions_lock_identity.sh refuses a lockfile
# change that moves a locked action to another repository unless a commit names
# it, in both of its modes, and passes every change that moves nothing.
#
# Each case is one edit of a seeded lockfile. A commit bump that keeps the identity, a new action, and
# a rename that keeps both numbers pass; a new repo_id under the same name, a new
# owner_id under the same repo_id, and a move named for another repository fail;
# a move named with Action-Identity-Moved passes; a lockfile the parser reads no
# identity from and a missing lockfile exit 2. Each edit runs as plain files and
# staged in the scratch repository.
# The tracked lockfile is checked against itself too. Pure host test.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
CHECK="$PROJECT_ROOT/scripts/android/check_actions_lock_identity.sh"

# Run from a pre-commit hook, git exports GIT_INDEX_FILE and the other
# repository-local variables; clear them before driving the scratch repository.
mapfile -t git_local_vars < <(git rev-parse --local-env-vars)
unset "${git_local_vars[@]}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
repo="$work/repo"
GIT=(git -C "$repo" -c user.name=contract -c user.email=contract@example.org
    -c commit.gpgsign=false -c core.hooksPath=/dev/null)

# lockfile NAME OWNER_ID REPO_ID SHA: one dependency, as gh actions-lock writes it.
lockfile() {
    printf '%s\n' "version: 'v0.0.3'" 'workflows:' "    '.github/workflows/ci.yml':" \
        "        - '$1@$4'" 'dependencies:' "    '$1@$4':" "        ref: 'v1'" \
        "        commit: 'sha1-$4'" "        owner_id: $2" "        repo_id: $3"
}
OLD_SHA=1111111111111111111111111111111111111111
NEW_SHA=2222222222222222222222222222222222222222

failures=()
cases=0
# expect WANT NAME LOCKFILE_TEXT MESSAGE: check the edit as files, then commit
# the base lockfile, stage the edit, and check the hook mode with MESSAGE; both
# must exit WANT.
expect() {
    local want="$1" name="$2" text="$3" message="$4" status
    lockfile actions/checkout 44036562 197814629 "$OLD_SHA" >"$work/old"
    printf '%s\n' "$text" >"$work/new"
    printf '%s\n' "$message" >"$work/message"
    status=0
    bash "$CHECK" --files "$work/old" "$work/new" "$work/message" >"$work/out" 2>&1 || status=$?
    [ "$status" -eq "$want" ] || failures+=("$name, files: exit $status, not $want: $(tail -1 "$work/out")")
    rm -rf "$repo"
    mkdir -p "$repo/.github/workflows"
    "${GIT[@]}" -c init.defaultBranch=main init -q
    lockfile actions/checkout 44036562 197814629 "$OLD_SHA" >"$repo/.github/workflows/actions.lock"
    "${GIT[@]}" add -A
    "${GIT[@]}" commit -qm base
    cp "$work/new" "$repo/.github/workflows/actions.lock"
    "${GIT[@]}" add -A
    status=0
    (cd "$repo" && bash "$CHECK" --staged "$work/message") >"$work/out" 2>&1 || status=$?
    [ "$status" -eq "$want" ] || failures+=("$name, staged: exit $status, not $want: $(tail -1 "$work/out")")
    cases=$((cases + 1))
}

expect 0 "a commit bump that keeps the identity" \
    "$(lockfile actions/checkout 44036562 197814629 "$NEW_SHA")" "build(deps): bump checkout"
expect 0 "a rename that keeps both numbers" \
    "$(lockfile actions/checkout-renamed 44036562 197814629 "$OLD_SHA")" "build(deps): follow a rename"
expect 0 "a new action" \
    "$(
        lockfile actions/checkout 44036562 197814629 "$OLD_SHA"
        printf '%s\n' \
            "    'other/action@$NEW_SHA':" "        ref: 'v2'" "        commit: 'sha1-$NEW_SHA'" \
            "        owner_id: 7" "        repo_id: 8"
    )" "build(deps): add an action"
expect 1 "a new repo_id under the same name" \
    "$(lockfile actions/checkout 44036562 999 "$NEW_SHA")" "build(deps): bump checkout"
expect 1 "a new owner_id under the same repo_id" \
    "$(lockfile someone/checkout 31337 197814629 "$NEW_SHA")" "build(deps): bump checkout"
expect 1 "a move named for another repository" \
    "$(lockfile actions/checkout 44036562 999 "$NEW_SHA")" \
    "$(printf 'build(deps): bump checkout\n\nAction-Identity-Moved: actions/cache')"
expect 0 "a move the commit names" \
    "$(lockfile actions/checkout 44036562 999 "$NEW_SHA")" \
    "$(printf 'build(deps): bump checkout\n\nAction-Identity-Moved: actions/checkout')"

expect 2 "a lockfile whose shape the parser cannot read" \
    "$(lockfile actions/checkout 44036562 197814629 "$NEW_SHA" | sed 's/^    /  /')" "build(deps): reindent"

status=0
bash "$CHECK" --files "$work/no-such-lockfile" "$work/new" "$work/message" >"$work/out" 2>&1 || status=$?
[ "$status" -eq 2 ] || failures+=("a missing lockfile: exit $status, not 2")
cases=$((cases + 1))

status=0
LOCK="$PROJECT_ROOT/.github/workflows/actions.lock"
: >"$work/empty"
bash "$CHECK" --files "$LOCK" "$LOCK" "$work/empty" >"$work/out" 2>&1 || status=$?
[ "$status" -eq 0 ] || failures+=("the tracked lockfile against itself: exit $status: $(tail -1 "$work/out")")

if [ "${#failures[@]}" -ne 0 ]; then
    contract_fail "check_actions_lock_identity.sh gives a wrong verdict:" "${failures[@]}"
fi
contract_pass_count "$cases" "seeded lockfile change" \
    "a move to another repository fails unless a message names it, as files and staged, and nothing else does."
