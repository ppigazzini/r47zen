#!/bin/bash
# Contract: scripts/android/run_detekt.sh holds each detekt baseline to the
# code, and is seen to fail.
#
# The script runs the real detekt only through Gradle, so it is run here against
# a sandbox: a copy of it beside seeded baselines and a fake gradlew. The fake's
# analysis tasks exit with a planted status; its baseline tasks rewrite every
# baseline without the entries a planted name marks as fixed, as detekt's own
# would. The clean sandbox passes; a baseline entry the code no longer has, a
# new finding, and a baseline file the script does not compare each fail; the
# committed baselines are restored after every run; and the extra arguments
# reach both Gradle runs, with the test build type pinned to debug. Pure host
# test: no SDK, no Gradle.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"

RUNNER="$PROJECT_ROOT/scripts/android/run_detekt.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

failures=()
cases=0

# Build a fresh sandbox at $work/sandbox with one entry in each baseline.
sandbox() {
    local box="$work/sandbox" variant
    rm -rf "$box"
    mkdir -p "$box/scripts/android" "$box/android/app"
    cp "$RUNNER" "$box/scripts/android/run_detekt.sh"
    for variant in debug release debugUnitTest debugAndroidTest; do
        printf '%s\n' '<?xml version="1.0" ?>' '<SmellBaseline>' '  <ManuallySuppressedIssues/>' \
            '  <CurrentIssues>' "    <ID>LongMethod:Kept.kt:Kept\$fun $variant</ID>" \
            '  </CurrentIssues>' '</SmellBaseline>' >"$box/android/app/detekt-baseline-$variant.xml"
    done
    cat >"$box/android/gradlew" <<'FAKE'
#!/bin/bash
# The analysis tasks exit FAKE_DETEKT_STATUS; the baseline tasks drop from each
# baseline every line holding FAKE_FIXED, as a fixed finding would.
printf '%s\n' "$*" >>"$FAKE_LOG"
case " $* " in
    *" :app:detektBaselineMain "*)
        [ -z "${FAKE_FIXED:-}" ] && exit 0
        for f in app/detekt-baseline-*.xml; do
            grep -vF -- "$FAKE_FIXED" "$f" >"$f.new" || true
            mv "$f.new" "$f"
        done
        ;;
    *) exit "${FAKE_DETEKT_STATUS:-0}" ;;
esac
FAKE
    chmod +x "$box/android/gradlew"
    (cd "$box/android/app" && cat detekt-baseline-*.xml) >"$work/before"
}

# run_case NAME WANT [GREP]: run the copied script and require exit WANT, the
# committed baselines left as they were, and, given GREP, a matching output line.
run_case() {
    local name="$1" want="$2" expect="${3:-}" status=0
    cases=$((cases + 1))
    : >"$work/gradle.log"
    FAKE_LOG="$work/gradle.log" bash "$work/sandbox/scripts/android/run_detekt.sh" \
        --max-workers 2 >"$work/out" 2>&1 || status=$?
    if [ "$status" -ne "$want" ]; then
        failures+=("$name: exit $status, not $want: $(tail -2 "$work/out")")
    elif [ -n "$expect" ] && ! grep -qF -- "$expect" "$work/out"; then
        failures+=("$name: no line with '$expect' in the output")
    fi
    if ! cmp -s "$work/before" <(cd "$work/sandbox/android/app" && cat detekt-baseline-*.xml); then
        failures+=("$name: the committed baselines were not restored")
    fi
}

export FAKE_DETEKT_STATUS=0 FAKE_FIXED=''

sandbox
run_case "clean baselines" 0 "OK: no new detekt finding"
runs="$(grep -c -- '--max-workers 2 -Pr47.testBuildType=debug$' "$work/gradle.log" || true)"
[ "$runs" -eq 2 ] ||
    failures+=("the extra arguments and the debug test build type reached $runs Gradle runs, not 2")

sandbox
sed -i 's#  </CurrentIssues>#    <ID>MagicNumber:Gone.kt:Gone$val x</ID>\n  </CurrentIssues>#' \
    "$work/sandbox/android/app/detekt-baseline-release.xml"
(cd "$work/sandbox/android/app" && cat detekt-baseline-*.xml) >"$work/before"
FAKE_FIXED='Gone.kt' run_case "a stale baseline entry" 1 "detekt-baseline-release.xml lists findings the code no longer has"
grep -qF -- '-    <ID>MagicNumber:Gone.kt:Gone$val x</ID>' "$work/out" ||
    failures+=("a stale baseline entry: the diff does not show the entry to remove")

sandbox
FAKE_DETEKT_STATUS=1 run_case "a new finding" 1
[ "$(wc -l <"$work/gradle.log")" -eq 1 ] ||
    failures+=("a new finding: the baseline tasks ran after the analysis failed")

sandbox
cp "$work/sandbox/android/app/detekt-baseline-debug.xml" "$work/sandbox/android/app/detekt-baseline-benchmark.xml"
(cd "$work/sandbox/android/app" && cat detekt-baseline-*.xml) >"$work/before"
run_case "a baseline the script does not compare" 1 "detekt-baseline-benchmark.xml is not one of the baselines"

if [ "${#failures[@]}" -ne 0 ]; then
    contract_fail "run_detekt.sh gives a wrong verdict:" "${failures[@]}"
fi
contract_pass_count "$cases" "seeded detekt baseline case" \
    "a stale entry, a new finding, and an uncompared baseline fail, the clean case passes, and the baselines are restored."
