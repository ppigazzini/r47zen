#!/bin/bash
# Contract: .github/workflows/actions.lock covers every remote action each workflow
# runs, offline, as gh-actions-lock's --verify-local does without the
# extension; actions_lock.py coverage says what that means: every remote action
# a workflow runs, those of the local composites it calls included, is locked,
# every workflow is in the lockfile, and it names no other. The tool does not
# follow ./ actions, so a remote action a composite gains needs a never-run step in
# each workflow that calls it; this contract is what notices. The Actions Lock
# workflow runs the extension's --verify, which also checks each pin upstream.
# The checker proves it fails on seeded copies first, with the never-run
# setup-android entries, the checkout entries, or a workflow left out, and on a
# fixture tree whose only remote action sits two local composites deep. Pure
# host test.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
LOCKFILE="$WORKFLOW_DIR/actions.lock"
[ -f "$LOCKFILE" ] || contract_fail "no $LOCKFILE"

# problems LOCKFILE [ROOT]: each gap between LOCKFILE and the workflows under ROOT.
problems() {
    python3 -I "$SCRIPT_DIR/actions_lock.py" coverage "${2:-$PROJECT_ROOT}" "$1"
}

found="$(problems "$LOCKFILE")"
[ -z "$found" ] || contract_fail "actions.lock does not cover what the workflows run:" "$found"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
seed() {
    local name="$1" pattern="$2"
    grep -v -- "$pattern" "$LOCKFILE" >"$work/seeded.lock"
    cmp -s "$LOCKFILE" "$work/seeded.lock" && contract_fail "seed '$name' changed nothing; the contract is stale"
    [ -n "$(problems "$work/seeded.lock")" ] || contract_fail "the coverage check passed seed '$name'"
}
# What a composite runs, recorded only through the never-run lock step.
seed 'no setup-android' "^        - 'android-actions/setup-android@"
seed 'no checkout' "^        - 'actions/checkout@"
seed 'a workflow left out' "^    '.github/workflows/shell-lint.yml':"

# A remote action reached only through composites, which the tracked workflows'
# never-run steps would otherwise name directly.
tree="$work/tree"
mkdir -p "$tree/.github/workflows" "$tree/.github/actions/outer" "$tree/.github/actions/inner"
printf 'jobs:\n  j:\n    steps:\n      - uses: ./.github/actions/outer\n' >"$tree/.github/workflows/w.yml"
printf 'runs:\n  steps:\n    - uses: ./.github/actions/inner\n' >"$tree/.github/actions/outer/action.yml"
printf 'runs:\n  steps:\n    - uses: Owner/Tool/sub@0123\n' >"$tree/.github/actions/inner/action.yml"
printf "workflows:\n    '.github/workflows/w.yml':\n        - 'owner/tool@0123'\n" >"$work/tree.lock"
[ -z "$(problems "$work/tree.lock" "$tree")" ] ||
    contract_fail "the coverage check refused a lockfile that records a composite's action."
printf "workflows:\n    '.github/workflows/w.yml':\n" >"$work/tree.lock"
[ -n "$(problems "$work/tree.lock" "$tree")" ] ||
    contract_fail "the coverage check passed a lockfile without the action a composite two deep runs."

contract_pass "actions.lock records every remote action each workflow runs, its composites' included."
