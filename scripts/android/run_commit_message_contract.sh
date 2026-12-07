#!/bin/bash

# Contract: scripts/docs/check_commit_message.sh holds the commit rules in
# android/docs/dev/10-writing.md. It runs the checker on seeded messages, each
# rule's boundary case on both sides, and on a scratch repository through
# --range and --push: a push over a known commit, a new branch, and a force
# push, and a commit Dependabot wrote, skipped, beside the same message from
# anyone else, refused. It fails if any verdict is wrong. Two mutants of the
# checker, one that skips no Dependabot commit and one that always reads
# BEFORE..AFTER, each fail it.
#
# Pure host: bash and git, no SDK, no build.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"

CHECKER="$PROJECT_ROOT/scripts/docs/check_commit_message.sh"
[ -x "$CHECKER" ] || contract_fail "$CHECKER is missing or not executable." \
    "pre-commit runs it as a language: script hook, which needs the executable bit."

SCRATCH="$(mktemp -d)"
trap 'rm -rf "$SCRATCH"' EXIT

failures=()

pad() {
    local width="$1" text="$2"
    while [ "${#text}" -lt "$width" ]; do
        text+="x"
    done
    printf '%s' "$text"
}

# expect_pass NAME MESSAGE
expect_pass() {
    printf '%s' "$2" >"$SCRATCH/msg"
    if ! "$CHECKER" "$SCRATCH/msg" >/dev/null 2>"$SCRATCH/err"; then
        failures+=("$1: expected pass, got: $(tr '\n' ' ' <"$SCRATCH/err")")
    fi
}

# expect_fail NAME MESSAGE REASON-SUBSTRING
expect_fail() {
    printf '%s' "$2" >"$SCRATCH/msg"
    if "$CHECKER" "$SCRATCH/msg" >/dev/null 2>"$SCRATCH/err"; then
        failures+=("$1: expected a failure, the checker passed")
    elif ! grep -qF -- "$3" "$SCRATCH/err"; then
        failures+=("$1: expected '$3', got: $(tr '\n' ' ' <"$SCRATCH/err")")
    fi
}

subject72="$(pad 72 'docs(dev): ')"
subject73="$(pad 73 'docs(dev): ')"
line80="$(pad 80 'Body ')"
line81="$(pad 81 'Body ')"
# Built from halves so this file holds no form the docs gate bans.
british="col""our"
tag="NAT""-09"
decision="decis""ion 11"

expect_pass "scoped subject with a body" \
    $'docs(dev): add the seam review page\n\nSay why.\n'
expect_pass "subject alone" $'fix(sync): retry the fetch\n'
expect_pass "breaking change, no scope" $'refactor!: drop the legacy flag\n'
expect_pass "subject at 72" "${subject72}"$'\n'
expect_pass "body line at 80" $'test: pin it\n\n'"${line80}"$'\n'
expect_pass "trailing blank lines" $'ci: pin it\n\nBody.\n\n\n'
expect_pass "comment and scissors lines dropped" \
    $'ci: pin it\n\nBody.\n# '"${line81}"$'\n# ------------------------ >8 ------------------------\n'"${line81}"$'\n'
expect_pass "git-written fixup subject" \
    "fixup! $(pad 90 'docs(dev): ')"$'\n'
expect_pass "Signed-off-by trailer" \
    $'build: bump it\n\nBody.\n\nSigned-off-by: A Maintainer <a@example.org>\n'
expect_pass "British spelling in a quoted span" \
    $'revert: drop it\n\nThe log says "the '"${british}"$' map".\n'
expect_pass "British spelling in a code span" \
    $'test: pin it\n\nThe call is `'"${british}"$'Map()`.\n'
expect_pass "American forms the list must not catch" \
    $'fix: keep it\n\nThe color, the cancellation, and the analyses held.\n'
expect_pass "look-alikes of a private ID" \
    $'build: bump it\n\nc47 on C17, S1 at HEAD, junit 5.11.0-M2, UP-TO-DATE.\n'

expect_fail "subject at 73" "${subject73}"$'\n' "subject is 73 characters"
expect_fail "scope with a space" $'fix(upstream sync): retry\n' "single-token scope"
expect_fail "scope with a comma" $'fix(android,keypad): match\n' "single-token scope"
expect_fail "unknown type" $'i18n: move the toast\n' "single-token scope"
expect_fail "no type" $'Fix the thing\n' "single-token scope"
expect_fail "no space after the colon" $'fix:retry\n' "single-token scope"
expect_fail "line 2 not blank" $'fix: retry\nBody at once.\n' "line 2 is not blank"
expect_fail "body line at 81" $'test: pin it\n\n'"${line81}"$'\n' "line 3 is 81 characters"
expect_fail "co-author trailer" \
    $'feat: add it\n\nBody.\n\nCo-Authored-By: Someone <s@example.org>\n' \
    "Co-authored-by trailer"
expect_fail "lower-case co-author trailer" \
    $'feat: add it\n\nBody.\n\nco-authored-by: Someone <s@example.org>\n' \
    "Co-authored-by trailer"
expect_fail "agent e-mail in another trailer" \
    $'feat: add it\n\nBody.\n\nSigned-off-by: Agent <noreply@anthropic.com>\n' \
    "agent attribution"
expect_fail "British spelling in the subject" \
    "docs(dev): fix the ${british}"$'\n' "line 1 has the British spelling '${british}'"
expect_fail "British spelling in an identifier" \
    $'test: pin it\n\nRename LCD_'"${british^^}"$'_TOLERANCE.\n' \
    "line 3 has the British spelling '${british^^}'"
expect_fail "empty message" $'# only a comment\n\n' "the message is empty"
expect_fail "private tracker ID in a body" \
    $'fix: export less\n\nOnly JNI leaves the library ('"${tag}"$').\n' \
    "line 3 cites the private tracker ID '${tag}'"
expect_fail "private tracker ID in a code span" \
    $'fix: export less\n\nSee `'"${tag}"$'`.\n' \
    "line 3 cites the private tracker ID '${tag}'"
expect_fail "numbered decision" \
    $'ci: wait for it\n\nAs '"${decision}"$' says.\n' \
    "line 3 cites the private tracker ID '${decision}'"

# --range reads committed messages through git, so prove it on a scratch
# repository: one good commit, one bad, and only the bad one is named.
repo="$SCRATCH/repo"
# Run from a pre-commit hook, git exports GIT_INDEX_FILE and the other
# repository-local variables; `git commit <path>` makes it an absolute path to
# this repository's commit index, so a commit here would build its tree from
# that index. githooks(5): clear them before driving a foreign repository.
mapfile -t git_local_vars < <(git rev-parse --local-env-vars)
unset "${git_local_vars[@]}"
# git commit also gives its hooks the author it is committing as, which would
# override each scratch commit's own, the Dependabot one's included.
unset GIT_AUTHOR_NAME GIT_AUTHOR_EMAIL GIT_AUTHOR_DATE
git_scratch() {
    git -C "$repo" -c user.name=contract -c user.email=contract@example.org \
        -c commit.gpgsign=false -c core.hooksPath=/dev/null "$@"
}
git -c init.defaultBranch=main init -q "$repo"
git_scratch commit -q --allow-empty -m 'chore: start'
git_scratch commit -q --allow-empty -m 'docs(dev): say it plainly'
git_scratch commit -q --allow-empty -m 'Fix things'
if (cd "$repo" && "$CHECKER" --range HEAD~2..HEAD) >/dev/null 2>"$SCRATCH/err"; then
    failures+=("--range: expected a failure for 'Fix things', the checker passed")
else
    grep -qF 'Fix things' "$SCRATCH/err" ||
        failures+=("--range: the report does not name the bad commit")
    grep -qF 'say it plainly' "$SCRATCH/err" &&
        failures+=("--range: the report names the good commit")
    grep -qF '1 of 2 commit(s)' "$SCRATCH/err" ||
        failures+=("--range: expected '1 of 2 commit(s)' in the summary")
fi
(cd "$repo" && "$CHECKER" --range HEAD~2..HEAD~1) >/dev/null 2>&1 ||
    failures+=("--range: a range of good commits failed")
# A range git cannot read, or one with no commit in it, checked nothing: exit 2,
# could not run, never the 0 of a range that passed.
status=0
(cd "$repo" && "$CHECKER" --range nosuchref..HEAD) >/dev/null 2>&1 || status=$?
[ "$status" -eq 2 ] || failures+=("--range: a range git cannot read exited $status, not 2")
status=0
(cd "$repo" && "$CHECKER" --range HEAD..HEAD) >/dev/null 2>&1 || status=$?
[ "$status" -eq 2 ] || failures+=("--range: an empty range exited $status, not 2")

# --push reads BEFORE..AFTER, or AFTER alone when BEFORE is no commit here.
(cd "$repo" && "$CHECKER" --push "$(git_scratch rev-parse HEAD~2)" HEAD) >/dev/null 2>"$SCRATCH/err" &&
    failures+=("--push: a push adding the bad commit passed")
grep -qF '1 of 2 commit(s)' "$SCRATCH/err" ||
    failures+=("--push: a push over a known commit did not check both it adds")
zeros=0000000000000000000000000000000000000000
(cd "$repo" && "$CHECKER" --push "$zeros" HEAD~1) >"$SCRATCH/out" 2>&1 ||
    failures+=("--push: a new branch whose head is good failed")
grep -qF '1 commit(s) follow' "$SCRATCH/out" ||
    failures+=("--push: a new branch checked more than its head")
(cd "$repo" && "$CHECKER" --push "${zeros//0/1}" HEAD) >/dev/null 2>&1 &&
    failures+=("--push: a force push whose head is bad passed")

# A commit Dependabot wrote is skipped, so its long lines fail nothing; the
# same message from anyone else fails.
long="$(printf 'x%.0s' {1..90})"
git -C "$repo" -c user.name='dependabot[bot]' \
    -c user.email='49699333+dependabot[bot]@users.noreply.github.com' \
    -c commit.gpgsign=false -c core.hooksPath=/dev/null \
    commit -q --allow-empty -m 'Bump a thing' -m "$long"
(cd "$repo" && "$CHECKER" --range HEAD~1..HEAD) >"$SCRATCH/out" 2>&1 ||
    failures+=("--range: a commit Dependabot wrote failed")
grep -qF '1 by Dependabot skipped' "$SCRATCH/out" ||
    failures+=("--range: the Dependabot commit was not reported skipped")
git_scratch commit -q --allow-empty -m 'Bump a thing' -m "$long"
(cd "$repo" && "$CHECKER" --range HEAD~1..HEAD) >/dev/null 2>&1 &&
    failures+=("--range: Dependabot's message from another author passed")

if [ "${#failures[@]}" -ne 0 ]; then
    contract_fail "check_commit_message.sh gives a wrong verdict." "${failures[@]}"
fi

contract_pass "check_commit_message.sh holds every commit rule it claims, on both sides of each boundary, for files, --range, and --push, and skips what Dependabot wrote."
