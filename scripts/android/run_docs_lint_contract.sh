#!/bin/bash
# Contract: scripts/docs/run_docs_lint.sh fails on each rot class it claims, and
# says it could not run when it could not.
#
# A copy of the tracked tree, as a git repository, takes one seeded failure per
# check, and the lint must exit 1 with that check's report: a broken link, a dead
# path, a non-ASCII byte, a pointer into the git-ignored maintainer directory, a
# CLAUDE.md that does not import AGENTS.md, an AGENTS.md rule that links no
# page, a dead anchor, a workflow no page lists, a test the tests page names that the tree
# lacks, a lint check 10 does not number, a British spelling, a private tracker
# ID, a source file the zone table does not give exactly one page, a dev page
# the README's index or the writing page's temperature table leaves out, a word that states
# what the tree was, and a variable a script reads that its header does not
# name, even when a comment below the header does. The clean copy must pass,
# and a copy that is not a git checkout must exit 2: a lint that read no
# markdown checked nothing. Checks 7, 8, 9, and 12 also seed themselves inside
# the lint; checks 1 to 6, 10, 11, and 13 have no other negative control. Pure
# host test.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"

# Run from a pre-commit hook, git exports GIT_INDEX_FILE and the other
# repository-local variables; clear them before driving the copy's repository.
mapfile -t git_local_vars < <(git rev-parse --local-env-vars)
unset "${git_local_vars[@]}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
tree="$work/tree"
mkdir -p "$tree"
tracked="$(git -C "$PROJECT_ROOT" ls-files -z | tr '\0' '\n')" ||
    contract_fail "git cannot list the tracked files"
[ -n "$tracked" ] || contract_fail "git lists no tracked file"
(cd "$PROJECT_ROOT" && tr '\n' '\0' <<<"$tracked" | tar --null -T - -cf -) | tar -x -C "$tree"

GIT=(git -C "$tree" -c user.name=contract -c user.email=contract@example.org
    -c commit.gpgsign=false -c core.hooksPath=/dev/null)
"${GIT[@]}" -c init.defaultBranch=main init -q
"${GIT[@]}" add -A
"${GIT[@]}" commit -qm tree

run_lint() {
    local status=0
    (cd "$tree" && bash scripts/docs/run_docs_lint.sh) >"$work/out" 2>&1 || status=$?
    printf '%s' "$status"
}

failures=()
seeds=0

# expect_caught NAME REPORT EDIT: apply EDIT in the copy, stage it, and require
# exit 1 with a REPORT line; then put the copy back.
expect_caught() {
    local name="$1" report="$2" edit="$3" status
    (cd "$tree" && eval "$edit")
    "${GIT[@]}" add -A
    status="$(run_lint)"
    seeds=$((seeds + 1))
    if [ "$status" -ne 1 ] || ! grep -q "docs-lint: $report" "$work/out"; then
        failures+=("$name: expected exit 1 with '$report', got exit $status")
    fi
    "${GIT[@]}" reset -q --hard
    "${GIT[@]}" clean -fdq
}

page=android/docs/dev/README.md
status="$(run_lint)"
[ "$status" -eq 0 ] || failures+=("the clean copy failed, exit $status: $(tail -3 "$work/out")")

expect_caught "check 1, a broken link" "BROKEN LINK" \
    "printf '\n[gone](no-such-page.md)\n' >>$page"
expect_caught "check 1, a broken link with a title" "BROKEN LINK" \
    "printf '\n[gone](no-such-page.md \"title\")\n' >>$page"
expect_caught "check 1, a broken reference link" "BROKEN LINK" \
    "printf '\n[gone][r]\n\n[r]: no-such-page.md\n' >>$page"
expect_caught "checks 1 and 6, no link read at all" "EMPTY SET" \
    "git ls-files '*.md' | xargs sed -i 's/\\](/] (/g'"
expect_caught "check 2, a dead path" "DEAD PATH" \
    "printf '\nSee \`scripts/android/no_such_script.sh\`.\n' >>$page"
expect_caught "check 2, a dead path in parentheses" "DEAD PATH" \
    "printf '\nThe script (scripts/android/no_such_script.sh) runs.\n' >>$page"
expect_caught "check 2, a dead page in a code span" "DEAD PATH" \
    "printf '\nSee \`no-such-page.md\`.\n' >>$page"
expect_caught "check 3, a non-ASCII byte" "NON-ASCII" \
    "printf '\ncaf\303\251\n' >>$page"
expect_caught "check 4, a pointer into the maintainer directory" "CITES __DEV/" \
    "printf '\nSee __%s/notes.md.\n' DEV >>$page"
expect_caught "check 5, a CLAUDE.md that imports nothing" "IMPORT DEAD" \
    "printf 'Read AGENTS.md.\n' >CLAUDE.md"
expect_caught "check 5, an AGENTS.md rule that links no page" "RULE UNLINKED" \
    "printf '\n## Definition of done\n\n- A rule with no page.\n' >>AGENTS.md"
expect_caught "check 5, an AGENTS.md rule list it reads as empty" "EMPTY SET" \
    "sed -i 's/^## Facts that surprise people\$/## Facts/' AGENTS.md"
expect_caught "check 6, a dead anchor" "DEAD ANCHOR" \
    "printf '\n[gone](project-and-upstream.md#no-such-heading)\n' >>$page"
expect_caught "check 7, a workflow no page lists" "UNLISTED" \
    "printf 'name: Seeded\non: push\njobs: {}\n' >.github/workflows/zz-seeded.yml"
expect_caught "check 7, a member named only inside a longer name" "UNLISTED" \
    "sed -i 's/\`WorkDirectoryTest\\.kt\`/\`Gone.kt\`/g' android/docs/dev/tests-and-contracts.md"
expect_caught "check 8, a British spelling" "BRITISH" \
    "printf '\nThe %s of the key.\n' colo''ur >>$page"
expect_caught "check 9, a private tracker ID" "PRIVATE-ID" \
    "printf '\nAs %s says.\n' REPORT-''42 >>$page"
expect_caught "check 10, a file in a directory no zone row owns" "UNOWNED" \
    "mkdir -p scripts/zz-new && printf 'true\n' >scripts/zz-new/tool.sh"
expect_caught "check 10, a zone row naming a deleted file" "ZONE IDLE" \
    "sed -i 's/| \`pc_keyboard.c\` |/| \`pc_keyboard.c\`, \`no_such_glue.c\` |/' android/docs/dev/project-and-upstream.md"
expect_caught "check 10, a path two zone rows own" "TWO OWNERS" \
    "sed -i '/| \`android\/app\/src\/main\/cpp\/r47zen\/\` | \`pc_keyboard.c\` |/p' android/docs/dev/project-and-upstream.md"
expect_caught "check 10, an empty zone table" "EMPTY SET" \
    "sed -i '/^| \`/d' android/docs/dev/project-and-upstream.md"
expect_caught "check 9, an audit row ID" "PRIVATE-ID" \
    "printf '\nAs %s found.\n' K-''01 >>$page"
heat=android/docs/dev/writing.md
expect_caught "check 11, a page the index leaves out" "UNINDEXED" \
    "sed -i '/^- \\[ui-rendering/d' $page"
# The index's last section sits under the fifth ### heading, so a reader that
# stops at a ### heading reads no page there and reports an empty set instead.
expect_caught "check 11, a page the index's last section leaves out" \
    "UNINDEXED     android/docs/dev/official-references.md" \
    "sed -i '/^- \\[official-references/d' $page"
expect_caught "check 11, a new page with no temperature" "NO HEAT" \
    "printf '# New\n' >android/docs/dev/new-page.md"
expect_caught "check 11, a row for a page that does not exist" "INDEX DEAD" \
    "sed -i 's/(reviewing-a-change.md) | the four/(gone.md) | the four/' $heat"
expect_caught "check 11, a temperature none of the three" "NO HEAT" \
    "sed -i 's/| cold - only a page added/| tepid - only a page added/' $heat"
expect_caught "check 11, an index it reads as empty" "EMPTY SET" \
    "sed -i 's/^## Read In Order\$/## Read First/' $page"
expect_caught "check 7, a test the tests page names that is not in the tree" \
    "UNLISTED      android/docs/dev/tests-and-contracts.md names GoneTest.kt" \
    "printf '\nSee \`GoneTest.kt\`.\n' >>android/docs/dev/tests-and-contracts.md"
expect_caught "check 7, a lint check 10 does not number" "UNLISTED      android/docs/dev/writing.md numbers" \
    "sed -i 's/^12\\. a word that states/13. a word that states/' android/docs/dev/writing.md"
expect_caught "check 12, history on a page" "HISTORY" \
    "printf '\nThe lane %s fail here.\n' us''ed' to' >>$page"
expect_caught "check 12, history in a comment" "HISTORY" \
    "printf '# The %s paths.\n' for''mer >>scripts/lib/common.sh"
# The read is built from halves, so this file holds no read check 13 would see.
expect_caught "check 13, a variable no header names" "UNNAMED ENV" \
    "printf 'x=\"\$%s\"\n' '{R47_SEEDED_KNOB:-}' >>scripts/lib/common.sh"
expect_caught "check 13, a variable only a body comment names" "UNNAMED ENV" \
    "printf '# R47_SEEDED_KNOB\nx=\"\$%s\"\n' '{R47_SEEDED_KNOB-}' >>scripts/lib/common.sh"

rm -rf "$tree/.git"
status="$(run_lint)"
[ "$status" -eq 2 ] || failures+=("a copy that is not a git checkout exited $status, not 2")

if [ "${#failures[@]}" -ne 0 ]; then
    contract_fail "run_docs_lint.sh gives a wrong verdict:" "${failures[@]}"
fi
contract_pass_count "$seeds" "seeded docs-lint check" \
    "each fails with its own report, the clean tree passes, and a copy with no git exits 2."
