#!/bin/bash

# Meta-test for scripts/lib/ci_contract.sh: the comment-safe helpers must treat a
# directive that appears only in a YAML, shell, C, Kotlin, or Groovy comment as
# absent, and a real (non-comment) occurrence as present, so a commented
# "gh attestation verify" never reads as a step. strip_c_comments keeps the live
# code beside a comment and one output line per input line; workflow_grep reads
# the composite actions beside the workflows; sourcing the library stops a
# contract when .github/workflows, .github/actions, or scripts/ holds none of
# its files, so no scan passes on nothing; and contract_pass_count fails on a
# zero or a non-count, so a contract fails when what it scans for is gone.
# Pure host test, no SDK needed.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"

fixture_dir="$(mktemp -d)"
trap 'rm -rf "$fixture_dir"' EXIT
fixture="$fixture_dir/wf.yml"

# strip_hash_comments: a directive only in a comment must be dropped.
commented='      # run: gh attestation verify "$artifact"'
real='        run: gh attestation verify "$artifact"'
printf '%s\n%s\n' "$commented" "$real" >"$fixture"

stripped="$(printf '%s\n' "$commented" | strip_hash_comments || true)"
if grep -q 'gh attestation verify' <<<"$stripped"; then
    echo "FAIL: strip_hash_comments did not drop a comment-only directive." >&2
    exit 1
fi
stripped="$(printf '%s\n' "$real" | strip_hash_comments)"
if ! grep -q 'gh attestation verify' <<<"$stripped"; then
    echo "FAIL: strip_hash_comments dropped a real directive line." >&2
    exit 1
fi

# strip_c_comments: // and /* */ comments are blanked, live code is kept, and
# every input line yields one output line.
cat >"$fixture_dir/source.gradle" <<'GROOVY'
// languageVersion = JavaLanguageVersion.of(buildJdkVersion)
/* languageVersion =
   JavaLanguageVersion.of(buildJdkVersion) */
def x = 1 /* JavaLanguageVersion.of(buildJdkVersion) */ + 2
languageVersion = JavaLanguageVersion.of(17) // JavaLanguageVersion.of(buildJdkVersion)
GROOVY
stripped="$(strip_c_comments "$fixture_dir/source.gradle")"
if grep -q 'buildJdkVersion' <<<"$stripped"; then
    echo "FAIL: strip_c_comments kept text that only a comment held:" >&2
    printf '%s\n' "$stripped" >&2
    exit 1
fi
if ! grep -qx 'def x = 1  + 2' <<<"$stripped" ||
    ! grep -qx 'languageVersion = JavaLanguageVersion.of(17) ' <<<"$stripped"; then
    echo "FAIL: strip_c_comments dropped live code next to a comment:" >&2
    printf '%s\n' "$stripped" >&2
    exit 1
fi
if [ "$(wc -l <<<"$stripped")" -ne 5 ]; then
    echo "FAIL: strip_c_comments did not keep one output line per input line." >&2
    exit 1
fi

# workflow_job_block: extract a named job, stop at the next job header.
cat >"$fixture" <<'YAML'
jobs:
  alpha:
    steps:
      - run: echo alpha
  beta:
    steps:
      - run: echo beta
YAML
block="$(workflow_job_block "$fixture" alpha)"
if ! grep -q 'echo alpha' <<<"$block" || grep -q 'echo beta' <<<"$block"; then
    echo "FAIL: workflow_job_block did not isolate the alpha job." >&2
    printf '%s\n' "$block" >&2
    exit 1
fi

# contract_pass_count: a contract that checked nothing has proven nothing, so a
# zero or a non-count fails, and a positive count passes and says what it read.
for count in 0 '' 3x; do
    if (contract_pass_count "$count" thing "each holds." >/dev/null 2>&1); then
        echo "FAIL: contract_pass_count passed on '$count'." >&2
        exit 1
    fi
done
passed="$(contract_pass_count 3 thing "each holds.")"
if [ "$passed" != "OK: 3 thing checked: each holds." ]; then
    echo "FAIL: contract_pass_count 3 printed '$passed'." >&2
    exit 1
fi

# Sourcing: the library takes PROJECT_ROOT from its own location, so a copy in a
# seeded tree reads that tree. Each scanned directory with none of its files
# stops the contract; workflow_grep reads the composites beside the workflows.
root="$fixture_dir/root"
mkdir -p "$root/scripts/lib" "$root/.github/workflows" "$root/.github/actions/setup"
cp "$SCRIPT_DIR/../lib/ci_contract.sh" "$root/scripts/lib/"
printf 'jobs: {}\n' >"$root/.github/workflows/ci.yml"
printf 'runs:\n  # composite-marker in a comment\n  using: composite-marker\n' \
    >"$root/.github/actions/setup/action.yml"
lib="$root/scripts/lib/ci_contract.sh"
found="$(bash -c 'source "$1" && { workflow_grep composite-marker || true; }' _ "$lib")" || {
    echo "FAIL: sourcing ci_contract.sh stopped on a complete seeded tree." >&2
    exit 1
}
if [ "$(wc -l <<<"$found")" -ne 1 ] || ! grep -q 'using: composite-marker' <<<"$found"; then
    echo "FAIL: workflow_grep did not read the composite's live line alone:" >&2
    printf '%s\n' "$found" >&2
    exit 1
fi
for gone in .github/workflows/ci.yml .github/actions/setup/action.yml scripts/lib/ci_contract.sh; do
    mv "$root/$gone" "$root/$gone.away"
    probe="$lib"
    [ -e "$probe" ] || probe="$lib.away"
    if bash -c 'source "$1"' _ "$probe" >"$fixture_dir/out" 2>&1 ||
        ! grep -q "holds no .*, so a scan of it would pass on nothing" "$fixture_dir/out"; then
        echo "FAIL: sourcing ci_contract.sh did not stop with no file where $gone was." >&2
        exit 1
    fi
    mv "$root/$gone.away" "$root/$gone"
done

echo "OK: ci_contract.sh helpers treat comment-only directives as absent, keep live code beside a comment, isolate job blocks, read the composites, stop on a scanned directory with none of its files, and refuse a contract that counted nothing."
