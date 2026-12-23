#!/bin/bash
# The subshells below source run_workload_regressions.sh so that its variables,
# PROJECT_ROOT among them, stay inside them; PROJECT_ROOT out here is this
# script's own, which SC2031 cannot tell.
# shellcheck disable=SC2031

# Contract: the test-integrity guards stay in place, so a test lane cannot
# silently pass having tested nothing.
#
# 1. count_androidtest_cases (scripts/lib/common.sh) is exercised functionally
#    against synthetic JUnit result XML: it must sum <testsuite tests="N">
#    counts and report 0 for an empty or missing directory. The connected lane
#    fails a selection that reports success with 0 executed cases.
# 2. The host workload runner's fixture-exit policy is run, not read: the
#    contract sources run_workload_regressions.sh (its main guard builds
#    nothing) and drives run_host_workload_fixture with a stub timeout that
#    exits 124, 137, 3, 1, or 0. With every tolerate variable unset, as the
#    correctness lane runs it, a hang, a wrong result, and a bounded-stop
#    failure each fail; each tolerate variable widens only what it names. The
#    runner's fixture list, the harness's scenario table, and the fixtures
#    ProgramFixtureInstrumentedTest runs are one set, and a fixture dropped
#    from the runner's list is named.
# 3. The mutation spot-check is run, not read: the contract runs
#    mutation_spot_check.sh against a sandbox that holds copies of the seam
#    sources and a fake gradlew. It must kill every mutant when the tests fail,
#    fail when a mutant survives, when a test class runs zero tests, when no
#    results XML appears, and when a mutant does not compile; it must compile
#    each mutant before scoring it, and must restore every seam source. The
#    replace step both spot-checks share applies a text found once and refuses
#    one found twice or not at all.
# 4. The connected-test runner's guards are run, not read: the contract runs
#    run_connected_android_tests.sh against a sandbox with a fake gradlew and
#    adb that write AGP-shaped result XML and, like connectedReleaseAndroidTest,
#    run only the first class of a comma-joined filter. Every class must run in
#    a selection of its own and report results for exactly that class; a later
#    selection that runs nothing fails even after earlier ones ran tests; a
#    stale result file never counts; each selection's results survive for the
#    artifact upload; a selection the outer timeout stops, with 124 or 137, fails
#    the run, it ran under its bound and a kill-after, and the runner kept the
#    device log and a bug report, each under a bound, before any force-stop,
#    and named both in its error. One whose APK install stalled runs once more,
#    with a warning, the first run's files kept, and the packages the stalled
#    install left on the device removed; it is taken for a stall only
#    when the device log holds the selection's marker, with or without the
#    trailing space Android 7's log tool writes, and no start of the app's
#    process after it, and the device lists its packages without the test package;
#    a second stall fails. Under the real timeout, the install watch stops such a
#    stall its window after Gradle's "Running tests on devices:" line, not at the
#    bound, and the selection runs once more; a second stopped stall fails. It
#    takes the stall proof above, so a selection whose app process started runs
#    to its end, and it never looks without that line. A window that is no whole
#    number of seconds fails. Only a device below API 26 gets r47.pushInstall.
#    A class below its @SdkSuppress floor runs nothing
#    by design and is skipped with the reason; at its floor, and for a class
#    with none, a selection that runs nothing still fails.
# 5. The connected runner's class list is the androidTest classes on disk:
#    every androidTest file whose live code declares a @Test is a selection,
#    and every selection is such a file. Both directions first prove they fail
#    on a seeded tree.
# 6. The coverage gate is run, not read: coverage_gate.sh reads seeded Kover
#    XML reports through R47_COVERAGE_REPORT_XML. A report above the floor with
#    both seams fully covered passes; a total below the floor, a seam with a
#    missed line, a seam the report lacks, a seam with no covered line, a
#    report with no LINE counter, and a LINE counter without its missed count
#    each fail; and a missing report exits 2, could not run, instead of
#    building one of its own.
# 7. The upstream suite's verdict is run, not read:
#    run_upstream_suite_android_config.py checks seeded logs of upstream's suite
#    runner against a fixture tree whose test file holds three cases. A log with
#    no failure passes; a log with one, a signal's status, a missing summary,
#    fewer cases than the files hold, a process stopped by a signal, a list
#    entry that names no file, GMP memory left over, and a failed count no
#    record backs each fail. And a run goes through upstream's runner, never in
#    the runner's one-process mode, where a test file starts from what the file
#    before it left.
#
# Pure-host check: no SDK, no staged native tree, no build.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"

WORKLOAD_RUNNER="$PROJECT_ROOT/scripts/workload-regressions/run_workload_regressions.sh"
MUTATION="$PROJECT_ROOT/scripts/android/mutation_spot_check.sh"
CONNECTED="$PROJECT_ROOT/scripts/android/run_connected_android_tests.sh"

fail() {
    echo "FAIL: $1" >&2
    exit 1
}

# --- 1. count_androidtest_cases functional test ------------------------------
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

[ "$(count_androidtest_cases "$tmp")" = "0" ] ||
    fail "count_androidtest_cases reported non-zero for an empty directory."
[ "$(count_androidtest_cases "$tmp/does-not-exist")" = "0" ] ||
    fail "count_androidtest_cases reported non-zero for a missing directory."

cat >"$tmp/TEST-a.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="a" tests="3" failures="0" errors="0" skipped="0"></testsuite>
XML
cat >"$tmp/TEST-b.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="b" tests="2" failures="0" errors="0" skipped="0"></testsuite>
XML
got="$(count_androidtest_cases "$tmp")"
[ "$got" = "5" ] ||
    fail "count_androidtest_cases summed to '$got', expected 5 across two suites."

# AGP's shape: a <testsuites> wrapper that repeats the total, and suite and
# class names that carry digits of their own (r47zen). Only the suite's tests
# attribute counts.
rm -f "$tmp"/TEST-*.xml
cat >"$tmp/TEST-agp.xml" <<'XML'
<?xml version='1.0' encoding='UTF-8' ?>
<testsuites tests="3" failures="0" errors="0" skipped="0" time="0.000">
  <testsuite name="io.github.ppigazzini.r47zen.Sample2Test" tests="3" failures="0" errors="0" skipped="0" time="1.5">
    <testcase name="a1" classname="io.github.ppigazzini.r47zen.Sample2Test" time="0.5" />
    <testcase name="a2" classname="io.github.ppigazzini.r47zen.Sample2Test" time="0.5" />
    <testcase name="a3" classname="io.github.ppigazzini.r47zen.Sample2Test" time="0.5" />
  </testsuite>
</testsuites>
XML
got="$(count_androidtest_cases "$tmp")"
[ "$got" = "3" ] ||
    fail "count_androidtest_cases counted '$got' in AGP-shaped XML holding 3 tests."
got="$(androidtest_classes_run "$tmp")"
[ "$got" = "io.github.ppigazzini.r47zen.Sample2Test" ] ||
    fail "androidtest_classes_run reported '$got' for a single-class result."

# A results tree that exists but holds no <testsuite tests=> lines is zero.
rm -f "$tmp"/TEST-*.xml
echo '<other/>' >"$tmp/TEST-empty.xml"
[ "$(count_androidtest_cases "$tmp")" = "0" ] ||
    fail "count_androidtest_cases counted a file with no testsuite tests attribute."

# --- 2. workload runner fixture-exit policy, run against a stub timeout -------
[ -f "$WORKLOAD_RUNNER" ] || fail "missing $WORKLOAD_RUNNER"
stub_timeout="$tmp/stub-timeout"
printf '#!/bin/bash\nexit "${STUB_EXIT:?}"\n' >"$stub_timeout"
chmod +x "$stub_timeout"

# Print the status run_host_workload_fixture returns for FIXTURE when the
# fixture process exits STUB_STATUS, under the NAME=VALUE tolerate settings
# that follow. Everything else starts unset, as in the correctness lane.
fixture_status() {
    local fixture="$1" stub_status="$2"
    shift 2
    (
        unset HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE HOST_WORKLOAD_TOLERATE_TIMEOUT \
            HOST_WORKLOAD_TOLERATE_TIMEOUT_FIXTURES GITHUB_ACTIONS GITHUB_STEP_SUMMARY
        local setting
        for setting in "$@"; do
            export "${setting?}"
        done
        # shellcheck source=scripts/workload-regressions/run_workload_regressions.sh
        source "$WORKLOAD_RUNNER"
        export STUB_EXIT="$stub_status"
        local status=0
        run_host_workload_fixture "$fixture" "$stub_timeout" 1s 1s 2>/dev/null || status=$?
        echo "$status"
    )
}

# expect_fixture_status LABEL pass|fail FIXTURE STUB_STATUS [NAME=VALUE...]
expect_fixture_status() {
    local label="$1" want="$2"
    shift 2
    local got
    got="$(fixture_status "$@")"
    if [ "$want" = pass ] && [ "$got" != 0 ]; then
        fail "workload runner: $label returned $got, expected success."
    fi
    if [ "$want" = fail ] && [ "$got" = 0 ]; then
        fail "workload runner: $label returned success, expected a failure."
    fi
}

# The runner's fixture list and the harness's scenario table must name the same
# fixtures; the runner checks this before it builds, and so does this contract.
fixture_gaps="$(
    # shellcheck source=scripts/workload-regressions/run_workload_regressions.sh
    source "$WORKLOAD_RUNNER"
    program_fixture_list_gaps
)"
[ -z "$fixture_gaps" ] || fail "workload runner, harness, and Android test name different fixtures: $fixture_gaps"
# The same check with one fixture dropped from the runner's list must name it,
# and the two lists that still hold it, or its silence above proves nothing.
seeded_gaps="$(
    # shellcheck source=scripts/workload-regressions/run_workload_regressions.sh
    source "$WORKLOAD_RUNNER"
    dropped="${REQUIRED_PROGRAM_FIXTURE_SPECS[0]%%|*}"
    REQUIRED_PROGRAM_FIXTURE_SPECS=("${REQUIRED_PROGRAM_FIXTURE_SPECS[@]:1}")
    printf '%s\n' "$dropped"
    program_fixture_list_gaps
)"
dropped="${seeded_gaps%%$'\n'*}"
[ "${seeded_gaps#*$'\n'}" = "$dropped: in ProgramFixtureInstrumentedTest, kProgramFixtureScenarios only" ] ||
    fail "a fixture dropped from the runner's list went unreported: $seeded_gaps"

expect_fixture_status "a clean fixture" pass NQueens.p47 0
expect_fixture_status "an outer-timeout kill (124)" fail NQueens.p47 124
expect_fixture_status "an outer-timeout kill (137)" fail NQueens.p47 137
expect_fixture_status "a wrong result" fail NQueens.p47 1
expect_fixture_status "a bounded-stop failure (exit 3)" fail MANSLV2.p47:stop 3
expect_fixture_status "HOST_WORKLOAD_TOLERATE_TIMEOUT on a timeout" pass \
    NQueens.p47 124 HOST_WORKLOAD_TOLERATE_TIMEOUT=true
expect_fixture_status "HOST_WORKLOAD_TOLERATE_TIMEOUT on a wrong result" fail \
    NQueens.p47 1 HOST_WORKLOAD_TOLERATE_TIMEOUT=true
expect_fixture_status "HOST_WORKLOAD_TOLERATE_TIMEOUT on a bounded-stop failure" fail \
    MANSLV2.p47:stop 3 HOST_WORKLOAD_TOLERATE_TIMEOUT=true
expect_fixture_status "the timeout allowlist on its own fixture" pass \
    SPIRALk.p47 124 HOST_WORKLOAD_TOLERATE_TIMEOUT_FIXTURES=SPIRALk.p47
expect_fixture_status "the timeout allowlist on another fixture" fail \
    NQueens.p47 124 HOST_WORKLOAD_TOLERATE_TIMEOUT_FIXTURES=SPIRALk.p47
expect_fixture_status "HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE on a wrong result" pass \
    NQueens.p47 1 HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE=true
expect_fixture_status "HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE on a bounded-stop failure" pass \
    MANSLV2.p47:stop 3 HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE=true

# --- 3. mutation spot-check, run against a sandbox and a fake gradlew ---------
[ -f "$MUTATION" ] || fail "missing $MUTATION"
seam_rel="app/src/main/java/io/github/ppigazzini/r47zen"
sandbox="$tmp/mutation-sandbox"
mkdir -p "$sandbox/android/$seam_rel" "$sandbox/originals"
# The seams are the *_FILE sources the spot-check names, read from the script so
# a seam added there is sandboxed here too.
mapfile -t seams < <(sed -n 's|^[A-Z_]*_FILE="\$KOTLIN_ROOT/\([A-Za-z0-9/]*\)\.kt"$|\1|p' "$MUTATION")
[ "${#seams[@]}" -gt 0 ] || fail "found no *_FILE seam in $MUTATION"
for seam in "${seams[@]}"; do
    mkdir -p "$(dirname "$sandbox/android/$seam_rel/$seam")" "$(dirname "$sandbox/originals/$seam")"
    cp "$PROJECT_ROOT/android/$seam_rel/$seam.kt" "$sandbox/android/$seam_rel/$seam.kt"
    cp "$PROJECT_ROOT/android/$seam_rel/$seam.kt" "$sandbox/originals/$seam.kt"
done
# Answer compile calls with FAKE_COMPILE_EXIT and test calls by FAKE_TEST_MODE:
# kill (a failing test), survive (all pass), notests (zero tests ran), or noxml
# (Gradle never wrote results). Every call is logged in order.
cat >"$sandbox/android/gradlew" <<'SH'
#!/bin/bash
printf '%s\n' "$*" >>"$FAKE_GRADLE_LOG"
case " $* " in
    *" :app:compileReleaseKotlin "*) exit "${FAKE_COMPILE_EXIT:-0}" ;;
esac
class=""
previous=""
for arg in "$@"; do
    [ "$previous" = --tests ] && class="$arg"
    previous="$arg"
done
results="app/build/test-results/testReleaseUnitTest"
mkdir -p "$results"
case "$FAKE_TEST_MODE" in
    kill) tests=3 failures=1 ;;
    survive) tests=3 failures=0 ;;
    notests) tests=0 failures=0 ;;
    noxml) exit 1 ;;
esac
printf '<testsuite name="%s" tests="%s" failures="%s" errors="0"/>\n' \
    "$class" "$tests" "$failures" >"$results/TEST-$class.xml"
[ "$failures" = 0 ] && [ "$tests" != 0 ]
SH
chmod +x "$sandbox/android/gradlew"

# run_mutation OUTPUT_FILE TEST_MODE [COMPILE_EXIT]: run the real spot-check in
# the sandbox, return its exit status, and require every seam source restored.
run_mutation() {
    local output="$1" mode="$2" compile_exit="${3:-0}" status=0
    : >"$sandbox/gradle.log"
    R47_MUTATION_ANDROID_DIR="$sandbox/android" FAKE_GRADLE_LOG="$sandbox/gradle.log" \
        FAKE_TEST_MODE="$mode" FAKE_COMPILE_EXIT="$compile_exit" \
        bash "$MUTATION" >"$output" 2>&1 || status=$?
    local seam
    for seam in "${seams[@]}"; do
        cmp -s "$sandbox/originals/$seam.kt" "$sandbox/android/$seam_rel/$seam.kt" ||
            fail "mutation spot-check left $seam.kt mutated (mode $mode)."
    done
    return "$status"
}

run_mutation "$tmp/mut-kill.log" kill ||
    fail "mutation spot-check failed with every mutant killed: $(tail -n 3 "$tmp/mut-kill.log")"
grep -Eq '^Mutation spot-check: ([0-9]+)/\1 mutants killed\.' "$tmp/mut-kill.log" ||
    fail "mutation spot-check did not report every mutant killed."
# Each mutant must compile before its tests run: the log alternates compile,
# test, compile, test, and has a test call for every compile.
awk '
    /:app:compileReleaseKotlin/ { compiled++; if (pending) bad = 1; pending = 1; next }
    /:app:testReleaseUnitTest/ { tested++; if (!pending) bad = 1; pending = 0 }
    END { exit (bad || compiled == 0 || compiled != tested) ? 1 : 0 }
' "$sandbox/gradle.log" ||
    fail "mutation spot-check did not compile each mutant before scoring it."

expect_mutation_failure() {
    local label="$1" pattern="$2"
    shift 2
    if run_mutation "$tmp/mut-case.log" "$@"; then
        fail "mutation spot-check passed $label."
    fi
    grep -q -- "$pattern" "$tmp/mut-case.log" ||
        fail "mutation spot-check failed $label without the expected diagnosis: $(tail -n 2 "$tmp/mut-case.log")"
}

expect_mutation_failure "a surviving mutant" "survived" survive
expect_mutation_failure "a zero-test run" "executed zero tests" notests
expect_mutation_failure "a run with no results XML" "no JUnit results" noxml
expect_mutation_failure "a mutant that does not compile" "did not compile" kill 1

# Both spot-checks apply a mutant through mutation_tools.py replace-once: a text
# found once is replaced, even one that starts with a dash, and a text found
# twice or not at all is refused with the file untouched.
TOOLS="$PROJECT_ROOT/scripts/android/mutation_tools.py"
printf 'a = -1;\nb = 2;\nb = 2;\n' >"$tmp/mutant.c"
python3 -I "$TOOLS" replace-once -- "$tmp/mutant.c" '-1;' '-2;' &&
    [ "$(head -n 1 "$tmp/mutant.c")" = "a = -2;" ] ||
    fail "replace-once did not apply a mutant whose text occurs once."
for text in 'b = 2;' 'c = 3;'; do
    cp "$tmp/mutant.c" "$tmp/mutant.before"
    ! python3 -I "$TOOLS" replace-once -- "$tmp/mutant.c" "$text" 'x' 2>/dev/null ||
        fail "replace-once applied a mutant whose text '$text' does not occur exactly once."
    cmp -s "$tmp/mutant.c" "$tmp/mutant.before" || fail "replace-once changed the file it refused."
done

# --- 4. connected-test selections, run against a sandbox and a fake gradlew --
[ -f "$CONNECTED" ] || fail "missing $CONNECTED"
connected_sandbox="$tmp/connected-sandbox"
connected_results="$connected_sandbox/android/app/build/outputs/androidTest-results"
mkdir -p "$connected_sandbox/android" "$connected_sandbox/bin"
cp "$PROJECT_ROOT/android/r47-defaults.properties" "$connected_sandbox/android/"
# FAKE_API_LEVEL is the device's API level, which adb otherwise does not say.
# FAKE_ADB_LOG, when set, records every call in order; a device log and a bug
# report get a marker line each. The device log holds what the runner logged and
# then FAKE_DEVICE_LOG; FAKE_PACKAGES are the installed packages, none answered
# when unset. A logged line ends in FAKE_MARK_END, a space when unset, as Android
# 7's log tool ends the marker's line. FAKE_LEFT_APP is a file that exists while
# the app a stalled install left is on the device; uninstalling the app removes it.
cat >"$connected_sandbox/bin/adb" <<'SH'
#!/bin/bash
[ -n "${FAKE_ADB_LOG:-}" ] && printf '%s\n' "$*" >>"$FAKE_ADB_LOG"
case "$*" in
    "shell getprop ro.build.version.sdk") printf '%s\r\n' "${FAKE_API_LEVEL:-}" ;;
    "shell log -t "*)
        [ -n "${FAKE_DEVICE_MARKS:-}" ] &&
            printf '12-15 21:04:21.100  4001  4001 I %s: %s%s\r\n' "$4" "$5" "${FAKE_MARK_END- }" >>"$FAKE_DEVICE_MARKS"
        ;;
    "shell pm list packages")
        for package in ${FAKE_PACKAGES:-}; do printf 'package:%s\r\n' "$package"; done
        ;;
    "logcat -d "*)
        echo "fake device log"
        [ -z "${FAKE_DEVICE_MARKS:-}" ] || cat "$FAKE_DEVICE_MARKS"
        [ -z "${FAKE_DEVICE_LOG:-}" ] || printf '%s\r\n' "$FAKE_DEVICE_LOG"
        ;;
    "bugreport "*) echo "fake bug report" >"$2" ;;
    "uninstall "*.dev) [ -z "${FAKE_LEFT_APP:-}" ] || rm -f "$FAKE_LEFT_APP" ;;
esac
exit 0
SH
# A class with an SDK floor, as ClipboardRoundTripInstrumentedTest declares it.
suppressed_source="$connected_sandbox/android/app/src/androidTest/java/io/github/ppigazzini/r47zen/ClipboardRoundTripInstrumentedTest.kt"
mkdir -p "$(dirname "$suppressed_source")"
printf '@SdkSuppress(minSdkVersion = 29)\nclass ClipboardRoundTripInstrumentedTest\n' >"$suppressed_source"
# Run the first class of the filter, as connectedReleaseAndroidTest does with a
# comma-joined list, and write two AGP-shaped results for it. The class that
# FAKE_EMPTY_SELECTION names runs nothing; for the one FAKE_WRONG_SELECTION
# names, the results report another class. Each run prints the line the connected
# task does as it starts, unless FAKE_NO_TASK_LINE is set. Each run of the class
# FAKE_SLOW_SELECTION names is a line in FAKE_SLOW_LOG, and the first
# FAKE_SLOW_TIMES of them, or all, wait FAKE_SLOW_SECONDS before the tests run;
# TERM ends that wait, and the run, at once, as it ends Gradle's. With the app of
# FAKE_LEFT_APP on the device, a run installs nothing, runs nothing, and succeeds, as
# AGP's test engine does.
cat >"$connected_sandbox/android/gradlew" <<'SH'
#!/bin/bash
filter=""
for arg in "$@"; do
    case "$arg" in
        -Pandroid.testInstrumentationRunnerArguments.class=*) filter="${arg#*=}" ;;
    esac
done
ran="${filter%%,*}"
[ -n "${FAKE_NO_TASK_LINE:-}" ] || echo "Running tests on devices: test(AVD) - 16"
if [ -n "${FAKE_LEFT_APP:-}" ] && [ -e "$FAKE_LEFT_APP" ]; then
    echo "Failure [INSTALL_FAILED_ALREADY_EXISTS: Attempt to re-install without first uninstalling.]"
    exit 0
fi
if [[ -n "${FAKE_SLOW_SELECTION:-}" && "$ran" == *".$FAKE_SLOW_SELECTION" ]]; then
    echo "$ran" >>"$FAKE_SLOW_LOG"
    if [ "$(grep -c . "$FAKE_SLOW_LOG")" -le "${FAKE_SLOW_TIMES:-1000}" ]; then
        [ -z "${FAKE_LEFT_APP:-}" ] || : >"$FAKE_LEFT_APP"
        trap 'kill "$sleeper" 2>/dev/null; exit 143' TERM
        sleep "$FAKE_SLOW_SECONDS" &
        sleeper=$!
        wait "$sleeper"
        trap - TERM
    fi
fi
case "$ran" in
    *".${FAKE_EMPTY_SELECTION:-none}") exit 0 ;;
    *".${FAKE_WRONG_SELECTION:-none}") ran="$ran.Other" ;;
esac
results="app/build/outputs/androidTest-results/connected/release"
mkdir -p "$results"
cat >"$results/TEST-test(AVD) - 16.xml" <<XML
<testsuites tests="2"><testsuite name="$ran" tests="2">
<testcase name="t1" classname="$ran" /><testcase name="t2" classname="$ran" />
</testsuite></testsuites>
XML
SH
# Stands in for GNU timeout: records its arguments, and for the selection
# FAKE_HANG_SELECTION names exits as timeout does when it had to stop the command,
# marking the moment in FAKE_ADB_LOG, the first FAKE_HANG_TIMES times, or always.
cat >"$connected_sandbox/bin/fake-timeout" <<'SH'
#!/bin/bash
printf '%s\n' "$*" >>"$FAKE_TIMEOUT_LOG"
while [[ "${1:-}" == --* ]]; do shift; done
shift
if [[ -n "${FAKE_HANG_SELECTION:-}" && "$*" == *"$FAKE_HANG_SELECTION"* ]]; then
    hung="$(grep -c "class=.*$FAKE_HANG_SELECTION" "$FAKE_TIMEOUT_LOG")"
    if [[ "$hung" -le "${FAKE_HANG_TIMES:-$hung}" ]]; then
        [ -n "${FAKE_ADB_LOG:-}" ] && echo "timeout stopped the selection" >>"$FAKE_ADB_LOG"
        [ -z "${FAKE_LEFT_APP:-}" ] || : >"$FAKE_LEFT_APP"
        exit "$FAKE_TIMEOUT_STATUS"
    fi
fi
exec "$@"
SH
chmod +x "$connected_sandbox/bin/adb" "$connected_sandbox/android/gradlew" "$connected_sandbox/bin/fake-timeout"

# run_connected OUTPUT_FILE [NAME=VALUE...]: run the real runner in the sandbox
# with the fake settings that follow, and return its exit status.
run_connected() {
    local output="$1" status=0
    shift
    (
        export PATH="$connected_sandbox/bin:$PATH"
        export R47_CONNECTED_ANDROID_DIR="$connected_sandbox/android"
        export R47_CONNECTED_ANDROID_LOG_DIR="$tmp/connected-logs"
        unset GITHUB_ACTIONS GITHUB_STEP_SUMMARY FAKE_EMPTY_SELECTION FAKE_WRONG_SELECTION FAKE_API_LEVEL \
            FAKE_HANG_SELECTION FAKE_HANG_TIMES FAKE_TIMEOUT_STATUS FAKE_TIMEOUT_LOG FAKE_ADB_LOG \
            FAKE_DEVICE_MARKS FAKE_MARK_END FAKE_DEVICE_LOG FAKE_PACKAGES FAKE_NO_TASK_LINE \
            FAKE_SLOW_SELECTION FAKE_SLOW_TIMES FAKE_SLOW_SECONDS FAKE_SLOW_LOG FAKE_LEFT_APP \
            R47_CONNECTED_ANDROID_TIMEOUT_BIN R47_CONNECTED_ANDROID_INSTALL_WINDOW
        local setting name
        for setting in "$@"; do
            export "${setting?}"
        done
        for name in JOBS NDK_VERSION ABI_FILTERS CORE_COMMIT SOURCE_REPOSITORY_URL SOURCE_COMMIT \
            UPSTREAM_SOURCE_REPOSITORY_URL UPSTREAM_SOURCE_COMMIT XLSXIO_SOURCE_REPOSITORY_URL \
            XLSXIO_SOURCE_COMMIT; do
            export "R47_CONNECTED_ANDROID_TEST_$name=contract"
        done
        bash "$CONNECTED"
    ) >"$output" 2>&1 || status=$?
    return "$status"
}

# expect_connected_failure LABEL PATTERN [NAME=VALUE...]
expect_connected_failure() {
    local label="$1" pattern="$2"
    shift 2
    if run_connected "$tmp/connected-case.log" "$@"; then
        fail "connected runner passed $label."
    fi
    grep -q -- "$pattern" "$tmp/connected-case.log" ||
        fail "connected runner failed $label without the expected diagnosis: $(tail -n 2 "$tmp/connected-case.log")"
}

run_connected "$tmp/connected-all.log" ||
    fail "connected runner failed with every class running: $(tail -n 3 "$tmp/connected-all.log")"
mapfile -t connected_classes < <(sed -n '/^NON_FIXTURE_TEST_CLASSES=(/,/^)/p' "$CONNECTED" |
    sed -n 's/^[[:space:]]*"\(io\.github\.[^"]*\)"$/\1/p')
[ "${#connected_classes[@]}" -gt 0 ] || fail "could not read NON_FIXTURE_TEST_CLASSES from $CONNECTED"
connected_classes+=("io.github.ppigazzini.r47zen.ProgramFixtureInstrumentedTest")
for class in "${connected_classes[@]}"; do
    grep -q "executed 2 test case(s) of $class\$" "$tmp/connected-all.log" ||
        fail "connected runner never ran $class in a selection of its own: $(grep -c 'executed' "$tmp/connected-all.log") selection(s) reported."
done
for selection in "$connected_results"/selections/*/; do
    [ "$(count_androidtest_cases "$selection")" = 2 ] ||
        fail "connected runner did not keep the results of $(basename "$selection") for the artifact upload."
done

expect_connected_failure "a later selection that ran nothing, after earlier ones ran tests" \
    "ProgramFixtureInstrumentation reported success but executed 0 tests" \
    FAKE_EMPTY_SELECTION=ProgramFixtureInstrumentedTest
expect_connected_failure "a selection whose results report another class" \
    "GraphRedrawInstrumentedTest asked for io.github.ppigazzini.r47zen.GraphRedrawInstrumentedTest" \
    FAKE_WRONG_SELECTION=GraphRedrawInstrumentedTest

# A device test that hangs, on a picker or a lock, must fail its own selection at
# the per-selection bound, whichever way timeout ends it, and the bound must be passed.
# Its Gradle log shows nothing of the device, so the runner must keep the device
# log and a bug report, each under a bound, take both before any force-stop ends
# the hung test, and name both in its error.
hung_logs="$tmp/connected-logs/android-connected-graphredrawinstrumentedtest"
for timeout_status in 124 137; do
    : >"$tmp/fake-timeout.log"
    : >"$tmp/fake-adb.log"
    rm -f "$hung_logs-logcat.log" "$hung_logs-bugreport.zip"
    expect_connected_failure "a selection the outer timeout stopped ($timeout_status)" \
        "GraphRedrawInstrumentedTest did not finish within the Android connected-test budget" \
        R47_CONNECTED_ANDROID_TIMEOUT_BIN="$connected_sandbox/bin/fake-timeout" \
        FAKE_TIMEOUT_LOG="$tmp/fake-timeout.log" FAKE_HANG_SELECTION=GraphRedrawInstrumentedTest \
        FAKE_TIMEOUT_STATUS="$timeout_status" FAKE_ADB_LOG="$tmp/fake-adb.log"
    grep -qx "fake device log" "$hung_logs-logcat.log" 2>/dev/null ||
        fail "the runner kept no device log of a selection the outer timeout stopped ($timeout_status)."
    grep -qx "fake bug report" "$hung_logs-bugreport.zip" 2>/dev/null ||
        fail "the runner kept no bug report of a selection the outer timeout stopped ($timeout_status)."
    for capture in "adb logcat -d " "adb bugreport $hung_logs-bugreport.zip"; do
        grep -qF -- "--kill-after=30s 5m $capture" "$tmp/fake-timeout.log" ||
            fail "the runner did not bound the capture \"$capture\" by 5m and a kill-after ($timeout_status)."
    done
    awk '/^timeout stopped the selection$/ { hung = NR }
        hung && NR > hung && /^logcat -d / && !logcat_line { logcat_line = NR }
        hung && NR > hung && /^bugreport / && !report_line { report_line = NR }
        hung && NR > hung && /am force-stop/ && !stop_line { stop_line = NR }
        END { exit !(logcat_line && report_line && stop_line > logcat_line && stop_line > report_line) }' \
        "$tmp/fake-adb.log" ||
        fail "the runner did not keep the device log and the bug report after the hang and before a force-stop ($timeout_status)."
    grep -qF "the device log $hung_logs-logcat.log, and the bug report $hung_logs-bugreport.zip" \
        "$tmp/connected-case.log" ||
        fail "the runner's timeout error does not name the device log and the bug report ($timeout_status)."
done
grep -q -- "--kill-after=30s 10m .*class=io.github.ppigazzini.r47zen.GraphRedrawInstrumentedTest" \
    "$tmp/fake-timeout.log" ||
    fail "the hung selection did not run under its 10m bound and a kill-after: $(grep GraphRedraw "$tmp/fake-timeout.log" | head -n 1)"

# An APK install that stalls on the device hangs a selection before any test starts,
# so the runner runs it once more, says so, and keeps the first run's files. It
# takes a hang for a stall on proof alone: with the app's process started, the test
# package installed, no marker in the device log, or a device that lists no
# package, the selection fails at its first timeout, as a hung test must.
app_id="$(r47_default R47_DEFAULT_ANDROID_APPLICATION_ID "$PROJECT_ROOT/android/r47-defaults.properties").dev"
app_start="12-15 21:04:22.200  1613  2277 I ActivityManager: Start proc 3827:$app_id/u0a70 for added application $app_id"
# run_stall TIMES [NAME=VALUE...]: run with GraphRedrawInstrumentedTest hung the
# first TIMES times, set HUNG_RUNS to how often it ran, and return the runner's status.
run_stall() {
    local times="$1" status=0
    shift
    : >"$tmp/fake-timeout.log"
    : >"$tmp/fake-marks.log"
    rm -f "$hung_logs"*
    run_connected "$tmp/connected-stall.log" \
        R47_CONNECTED_ANDROID_TIMEOUT_BIN="$connected_sandbox/bin/fake-timeout" \
        FAKE_TIMEOUT_LOG="$tmp/fake-timeout.log" FAKE_HANG_SELECTION=GraphRedrawInstrumentedTest \
        FAKE_HANG_TIMES="$times" FAKE_TIMEOUT_STATUS=124 FAKE_DEVICE_MARKS="$tmp/fake-marks.log" \
        FAKE_PACKAGES="android $app_id" "$@" || status=$?
    HUNG_RUNS="$(grep -c 'class=.*GraphRedrawInstrumentedTest' "$tmp/fake-timeout.log")"
    return "$status"
}
run_stall 1 || fail "a selection whose install stalled once failed the run: $(tail -n 2 "$tmp/connected-stall.log")"
[ "$HUNG_RUNS" = 2 ] || fail "a selection whose install stalled once ran $HUNG_RUNS time(s), not twice."
grep -q "WARNING: GraphRedrawInstrumentedTest was stopped .* with its APK install stalled" "$tmp/connected-stall.log" ||
    fail "the runner ran a stalled selection again without a warning."
grep -q 'executed 2 test case(s) of io.github.ppigazzini.r47zen.GraphRedrawInstrumentedTest$' "$tmp/connected-stall.log" ||
    fail "the second run of a stalled selection was not held to the tests it ran."
for kept in -logcat.log -bugreport.zip; do
    [ -s "$hung_logs-install-stall$kept" ] || fail "the runner did not keep the stalled run's $kept."
done
# A marker line that ends at the message, with no trailing space, marks a stall too.
run_stall 1 FAKE_MARK_END= ||
    fail "a stall whose marker line has no trailing space failed the run: $(tail -n 2 "$tmp/connected-stall.log")"
[ "$HUNG_RUNS" = 2 ] || fail "a stall whose marker line has no trailing space ran $HUNG_RUNS time(s), not twice."
# An install that ended on the device after adb lost its answer must not refuse the
# second run's own.
rm -f "$tmp/left-app"
run_stall 1 FAKE_LEFT_APP="$tmp/left-app" ||
    fail "a stall that left the app installed failed the run: $(tail -n 2 "$tmp/connected-stall.log")"
[ "$HUNG_RUNS" = 2 ] || fail "a stall that left the app installed ran $HUNG_RUNS time(s), not twice."
if run_stall 2; then fail "a selection whose install stalled twice passed."; fi
[ "$HUNG_RUNS" = 2 ] || fail "a selection whose install stalls ran $HUNG_RUNS times, not twice."
# expect_no_second_run LABEL [NAME=VALUE...]: that hang fails at its first timeout.
expect_no_second_run() {
    local label="$1"
    shift
    if run_stall 1 "$@"; then fail "the runner ran a selection again $label."; fi
    [ "$HUNG_RUNS" = 1 ] || fail "the runner ran a selection $HUNG_RUNS times $label."
}
expect_no_second_run "whose app process had started" FAKE_DEVICE_LOG="$app_start"
expect_no_second_run "whose test package was installed" FAKE_PACKAGES="android $app_id $app_id.test"
expect_no_second_run "with no marker in the device log" FAKE_DEVICE_MARKS=
expect_no_second_run "on a device that lists no package" FAKE_PACKAGES=

# A stalled install is stopped once it is proven, not at the bound: under the real
# timeout and a 1 s window, the install watch stops a selection held 30 s whose
# stall the device proves, which then runs once more, and fails the run when the
# second run stalls too.
# run_watch TIMES SECONDS [NAME=VALUE...]: run with GraphRedrawInstrumentedTest held
# SECONDS after its task line the first TIMES times, set WATCH_RUNS to how often it
# ran and WATCH_LOOKS to how often the device log was read, and return the
# runner's status.
run_watch() {
    local times="$1" seconds="$2" status=0
    shift 2
    : >"$tmp/fake-slow.log"
    : >"$tmp/fake-marks.log"
    : >"$tmp/fake-adb.log"
    rm -f "$hung_logs"*
    run_connected "$tmp/connected-watch.log" R47_CONNECTED_ANDROID_INSTALL_WINDOW=1 \
        FAKE_SLOW_SELECTION=GraphRedrawInstrumentedTest FAKE_SLOW_TIMES="$times" FAKE_SLOW_SECONDS="$seconds" \
        FAKE_SLOW_LOG="$tmp/fake-slow.log" FAKE_DEVICE_MARKS="$tmp/fake-marks.log" \
        FAKE_ADB_LOG="$tmp/fake-adb.log" FAKE_PACKAGES="android $app_id" "$@" || status=$?
    WATCH_RUNS="$(grep -c . "$tmp/fake-slow.log")"
    WATCH_LOOKS="$(grep -c '^logcat -d ' "$tmp/fake-adb.log")"
    return "$status"
}
run_watch 1 30 || fail "a stall the install watch stopped failed the run: $(tail -n 2 "$tmp/connected-watch.log")"
[ "$WATCH_RUNS" = 2 ] || fail "a stall the install watch should have stopped ran $WATCH_RUNS time(s), not twice."
grep -q "WARNING: GraphRedrawInstrumentedTest was stopped by the install watch with its APK install stalled" \
    "$tmp/connected-watch.log" || fail "the runner did not say the install watch stopped the stalled selection."
for kept in -logcat.log -bugreport.zip; do
    [ -s "$hung_logs-install-stall$kept" ] || fail "the runner did not keep the watch-stopped run's $kept."
done
leftover="$(find "$tmp/connected-logs" -name '*-install-stopped' -o -name '*-install-watch.tmp')"
[ -z "$leftover" ] || fail "the install watch left its files behind: $leftover"
rm -f "$tmp/left-app"
run_watch 1 30 FAKE_LEFT_APP="$tmp/left-app" ||
    fail "a stall the install watch stopped with the app installed failed the run: $(tail -n 2 "$tmp/connected-watch.log")"
if run_watch 2 30; then fail "a selection the install watch stopped twice passed."; fi
[ "$WATCH_RUNS" = 2 ] || fail "a selection whose install stalls ran $WATCH_RUNS times under the watch, not twice."
grep -q "GraphRedrawInstrumentedTest did not finish .*the install watch stopped it with its APK install stalled" \
    "$tmp/connected-watch.log" || fail "the runner's error does not say the install watch stopped the second stall."
# The watch stops a selection on the stall proof alone, the one the cases above
# hold to: a selection held past the window runs to its end when its app process
# started, and the watch never looks when Gradle printed no task line.
# expect_watch_leaves LABEL LOOKS [NAME=VALUE...]
expect_watch_leaves() {
    local label="$1" looks="$2"
    shift 2
    run_watch 1 4 "$@" || fail "the install watch failed a selection $label: $(tail -n 2 "$tmp/connected-watch.log")"
    [ "$WATCH_RUNS" = 1 ] || fail "the install watch stopped a selection $label."
    [ "$WATCH_LOOKS" = "$looks" ] || fail "the install watch read the device log $WATCH_LOOKS time(s) $label, not $looks."
}
expect_watch_leaves "whose app process had started" 1 FAKE_DEVICE_LOG="$app_start"
expect_watch_leaves "when Gradle printed no task line" 0 FAKE_NO_TASK_LINE=1
# Android 7 alone gets the push install.
# expect_push_install LEVEL SELECTIONS: the runner asks for it in SELECTIONS or none.
expect_push_install() {
    local level="$1" want="$2" runs pushed
    : >"$tmp/fake-timeout.log"
    run_connected "$tmp/connected-push.log" FAKE_API_LEVEL="$level" FAKE_TIMEOUT_LOG="$tmp/fake-timeout.log" \
        R47_CONNECTED_ANDROID_TIMEOUT_BIN="$connected_sandbox/bin/fake-timeout" ||
        fail "the runner failed at API ${level:-unknown}: $(tail -n 2 "$tmp/connected-push.log")"
    runs="$(grep -c './gradlew ' "$tmp/fake-timeout.log")"
    pushed="$(grep -c -- ' -Pr47.pushInstall=true' "$tmp/fake-timeout.log" || true)"
    [ "$want" = none ] || want="$runs"
    [ "$pushed" = "${want/none/0}" ] ||
        fail "at API ${level:-unknown}, $pushed of $runs selections asked for the push install."
}
expect_push_install 24 all
expect_push_install 25 all
expect_push_install 26 none
expect_push_install "" none
expect_connected_failure "a window that is no whole number of seconds" \
    "R47_CONNECTED_ANDROID_INSTALL_WINDOW must be a whole number of seconds" R47_CONNECTED_ANDROID_INSTALL_WINDOW=1m

# Below its @SdkSuppress floor a class runs nothing by design, so the runner skips
# it and says why (the minSdk row); at its floor, and for a class with none, a
# selection that runs nothing still fails.
run_connected "$tmp/connected-floor.log" FAKE_API_LEVEL=24 FAKE_EMPTY_SELECTION=ClipboardRoundTripInstrumentedTest ||
    fail "connected runner failed a class below its SDK floor: $(tail -n 2 "$tmp/connected-floor.log")"
grep -q "ClipboardRoundTripInstrumentedTest skipped: .* needs API 29 (@SdkSuppress), the device runs 24" "$tmp/connected-floor.log" ||
    fail "connected runner did not say why it skipped a class below its SDK floor."
expect_connected_failure "a class at its SDK floor that ran nothing" \
    "ClipboardRoundTripInstrumentedTest reported success but executed 0 tests" \
    FAKE_API_LEVEL=29 FAKE_EMPTY_SELECTION=ClipboardRoundTripInstrumentedTest
expect_connected_failure "a class with no SDK floor that ran nothing on an old device" \
    "FactorsInstrumentedTest reported success but executed 0 tests" \
    FAKE_API_LEVEL=24 FAKE_EMPTY_SELECTION=FactorsInstrumentedTest

mkdir -p "$connected_results/connected"
printf '<testsuite name="stale" tests="5"/>\n' >"$connected_results/connected/TEST-stale.xml"
expect_connected_failure "a stale result file for a first selection that ran nothing" \
    "FactorsInstrumentedTest reported success but executed 0 tests" \
    FAKE_EMPTY_SELECTION=FactorsInstrumentedTest

# --- 5. the connected selections are the androidTest classes on disk -----------
# Print, one per line, the class each androidTest file under DIR declares when
# its live code holds a @Test; a helper with no test is not a class to run.
instrumented_classes() {
    local file package live
    while IFS= read -r -d '' file; do
        live="$(strip_c_comments "$file")"
        grep -qE '(^|[^A-Za-z0-9_])@Test([^A-Za-z0-9_]|$)' <<<"$live" || continue
        package="$(sed -n 's/^package[[:space:]]\{1,\}\([A-Za-z0-9_.]*\).*/\1/p' <<<"$live" | head -n 1)"
        [ -n "$package" ] || fail "$file declares a @Test but no package."
        printf '%s.%s\n' "$package" "$(basename "$file" .kt)"
    done < <(find "$1" -type f -name '*.kt' -print0) | sort
}

# Print, one per line, every class the connected runner FILE selects.
connected_selections() {
    {
        sed -n '/^NON_FIXTURE_TEST_CLASSES=(/,/^)/p' "$1" |
            sed -n 's/^[[:space:]]*"\(io\.github\.[^"]*\)"$/\1/p'
        sed -n 's/^PROGRAM_FIXTURE_TEST_CLASS="\([^"]*\)"$/\1/p' "$1"
    } | sort
}

# Print why the selections in RUNNER and the classes under DIR differ, or
# nothing when they match.
selection_mismatch() {
    local on_disk selected
    on_disk="$(instrumented_classes "$2")"
    selected="$(connected_selections "$1")"
    [ -n "$on_disk" ] || {
        echo "no androidTest class declares a @Test under $2"
        return
    }
    comm -23 <(printf '%s\n' "$on_disk") <(printf '%s\n' "$selected") |
        sed 's/^/never selected: /'
    comm -13 <(printf '%s\n' "$on_disk") <(printf '%s\n' "$selected") |
        sed 's/^/selected, not on disk: /'
}

android_test_dir="$PROJECT_ROOT/android/app/src/androidTest"
seeded_tests="$tmp/seeded-androidTest"
cp -R "$android_test_dir" "$seeded_tests"
seeded_dir="$(dirname "$(find "$seeded_tests" -name 'FactorsInstrumentedTest.kt' -print -quit)")"
printf 'package io.github.ppigazzini.r47zen\n\nclass NewInstrumentedTest {\n    @Test\n    fun runs() {}\n}\n' \
    >"$seeded_dir/NewInstrumentedTest.kt"
grep -q 'never selected: io.github.ppigazzini.r47zen.NewInstrumentedTest' <<<"$(selection_mismatch "$CONNECTED" "$seeded_tests")" ||
    fail "the selection check accepted an androidTest class the connected runner never selects."
rm "$seeded_dir/NewInstrumentedTest.kt" "$seeded_dir/FactorsInstrumentedTest.kt"
grep -q 'selected, not on disk: io.github.ppigazzini.r47zen.FactorsInstrumentedTest' <<<"$(selection_mismatch "$CONNECTED" "$seeded_tests")" ||
    fail "the selection check accepted a selection with no androidTest class on disk."

mismatch="$(selection_mismatch "$CONNECTED" "$android_test_dir")"
[ -z "$mismatch" ] ||
    fail "run_connected_android_tests.sh and the androidTest classes disagree: $mismatch"

# 6. The coverage gate on seeded Kover reports.
GATE="$PROJECT_ROOT/scripts/android/coverage_gate.sh"
kover_report() {
    local total="$1" flusher="$2" gate_seam="$3"
    printf '<report name="seeded">\n'
    [ -z "$total" ] || printf '  <counter type="LINE" %s/>\n' "$total"
    printf '  <package name="io/github/ppigazzini/r47zen">\n'
    [ -z "$flusher" ] ||
        printf '    <class name="io/github/ppigazzini/r47zen/core/model/GraphGestureFlusher"><counter type="LINE" %s/></class>\n' "$flusher"
    [ -z "$gate_seam" ] ||
        printf '    <class name="io/github/ppigazzini/r47zen/NativeFileRequestGate"><counter type="LINE" %s/></class>\n' "$gate_seam"
    printf '  </package>\n</report>\n'
}
expect_gate() {
    local want="$1" name="$2" report="$3" status=0
    R47_COVERAGE_REPORT_XML="$report" R47_COVERAGE_MIN_TOTAL_LINE_PERCENT=80 \
        bash "$GATE" >"$tmp/gate.out" 2>&1 || status=$?
    [ "$status" -eq "$want" ] ||
        fail "coverage_gate.sh on $name exited $status, not $want: $(tail -2 "$tmp/gate.out")"
}
full='missed="0" covered="12"'
kover_report 'missed="10" covered="90"' "$full" "$full" >"$tmp/pass.xml"
kover_report 'missed="30" covered="70"' "$full" "$full" >"$tmp/low.xml"
kover_report 'missed="10" covered="90"' 'missed="1" covered="11"' "$full" >"$tmp/seam-missed.xml"
kover_report 'missed="10" covered="90"' "$full" '' >"$tmp/seam-gone.xml"
kover_report 'missed="10" covered="90"' 'missed="0" covered="0"' "$full" >"$tmp/seam-empty.xml"
kover_report '' "$full" "$full" >"$tmp/no-total.xml"
kover_report 'covered="90"' "$full" "$full" >"$tmp/no-count.xml"
expect_gate 0 "a report above the floor" "$tmp/pass.xml"
expect_gate 1 "a total below the floor" "$tmp/low.xml"
expect_gate 1 "a seam with a missed line" "$tmp/seam-missed.xml"
expect_gate 1 "a report without a seam" "$tmp/seam-gone.xml"
expect_gate 1 "a seam with no covered line" "$tmp/seam-empty.xml"
expect_gate 1 "a report with no LINE counter" "$tmp/no-total.xml"
expect_gate 1 "a LINE counter without its missed count" "$tmp/no-count.xml"
expect_gate 2 "a missing report" "$tmp/no-such-report.xml"

# 7. The upstream suite's verdict on seeded logs.
SUITE_CHECK="$PROJECT_ROOT/scripts/workload-regressions/run_upstream_suite_android_config.py"
suite_root="$tmp/suite-root"
mkdir -p "$suite_root/src/testSuite/tests"
printf 'algdep_cov\n' >"$suite_root/src/testSuite/tests/testSuiteList.txt"
printf 'IN: SD=6\nOUT: EC=0\nIN: SD=6\nOUT: EC=0\nIN: SD=6\nOUT: EC=0\n' \
    >"$suite_root/src/testSuite/tests/algdep_cov.txt"
# suite_file_log [CURRENT]: what testSuite prints for the test file, with one
# failure record for an ALGDEP case when CURRENT, the value it printed, is given.
suite_file_log() {
    local current="${1:-}"
    printf 'Performing tests from file src/testSuite/tests/algdep_cov.txt ...\n'
    if [ -n "$current" ]; then
        printf 'Register Y value should be 10\nbut it is %s  \n\n' "$current"
        printf 'IN: SD=6 FARG=0 RX=REAL:"9876543.000000101250002151561507749"\n'
        printf 'OUT: EC=0 SD=6 RX=REMA:"M1,3[1,-9876543,-1]" RY=REAL:"10"\n'
        printf 'in file algdep_cov.txt line 270\n%s\n' "$(printf -- '-%.0s' {1..40})"
    fi
}
# suite_log TOTAL PASSED FAILED [CURRENT] [ENDED] [GMP]: a log shaped as upstream's
# tools/runTestSuite.py prints it: the file's output, the file again under the way
# its process ended when ENDED names one, and the combined count.
suite_log() {
    local total="$1" passed="$2" failed="$3" current="${4:-}" ended="${5:-}" gmp="${6:-0}"
    printf 'Running 1 test files in 1 processes\n'
    suite_file_log "$current"
    if [ -n "$ended" ]; then
        printf '\nalgdep_cov: %s\n' "$ended"
        suite_file_log "$current"
        printf '\nEnd of testsuite\nC47 owns  85300 bytes and GMP owns %6d bytes\n' "$gmp"
    fi
    printf '\n* NUMBER OF TESTS %6d *\n* %6d TESTS PASSED SUCCESSFULLY *\n* %6d TESTS FAILED *\n' \
        "$total" "$passed" "$failed"
    printf 'Finished in 0.1 s\n'
}
expect_suite() {
    local want="$1" name="$2" log="$3" exit_status="$4" status=0
    python3 -I "$SUITE_CHECK" --root "$suite_root" --log "$log" --status "$exit_status" \
        >"$tmp/suite.out" 2>&1 || status=$?
    [ "$status" -eq "$want" ] ||
        fail "the upstream suite's check on $name exited $status, not $want: $(tail -2 "$tmp/suite.out")"
}
suite_log 3 3 0 >"$tmp/clean.log"
suite_log 3 2 1 'real34 13 none' 'exit code 1' >"$tmp/failed.log"
sed '/NUMBER OF TESTS/d' "$tmp/clean.log" >"$tmp/no-summary.log"
suite_log 2 2 0 >"$tmp/short.log"
suite_log 0 0 0 '' 'stopped by signal 11' >"$tmp/crashed.log"
suite_log 3 3 0 '' 'exit code 1' 64 >"$tmp/gmp-left.log"
suite_log 3 1 2 'real34 13 none' 'exit code 1' >"$tmp/unbacked.log"
expect_suite 0 "a log with no failure" "$tmp/clean.log" 0
expect_suite 1 "a log with one failure" "$tmp/failed.log" 1
expect_suite 1 "a signal's exit status" "$tmp/clean.log" 139
expect_suite 1 "a log with no summary" "$tmp/no-summary.log" 0
expect_suite 1 "fewer cases than the test files hold" "$tmp/short.log" 0
expect_suite 1 "a process stopped by a signal" "$tmp/crashed.log" 1
grep -q 'ended badly: algdep_cov: stopped by signal 11' "$tmp/suite.out" ||
    fail "the upstream suite's check does not name the test file whose process a signal stopped: $(tail -2 "$tmp/suite.out")"
expect_suite 1 "GMP memory left over" "$tmp/gmp-left.log" 1
expect_suite 1 "a failed count no record backs" "$tmp/unbacked.log" 1

# An entry that names no file: every case there is passes, and its process exits.
suite_list="$suite_root/src/testSuite/tests/testSuiteList.txt"
printf 'gone_cov\n' >>"$suite_list"
sed 's/^Finished in/\ngone_cov: exit code 255\n&/' "$tmp/clean.log" >"$tmp/gone.log"
expect_suite 1 "a list entry that names no file" "$tmp/gone.log" 1
grep -q 'ended badly: gone_cov: exit code 255' "$tmp/suite.out" ||
    fail "the upstream suite's check does not name the list entry that names no file: $(tail -2 "$tmp/suite.out")"
printf 'algdep_cov\n' >"$suite_list"

# A stand-in for upstream's runner that prints the clean log and records how it
# was called.
mkdir -p "$suite_root/tools" "$suite_root/res/testPgms" "$suite_root/src/c47"
touch "$suite_root/res/testPgms/testPgms.bin" "$suite_root/src/c47/items.h" "$suite_root/testSuite"
cat >"$suite_root/tools/runTestSuite.py" <<'PY'
import os
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[1]
called = [os.environ.get("TESTSUITE_PROCESSES", "unset"), *sys.argv[1:]]
(root / "called.txt").write_text("\n".join(called))
sys.stdout.write((root.parent / "clean.log").read_text())
PY
TESTSUITE_PROCESSES=1 python3 -I "$SUITE_CHECK" --root "$suite_root" --run "$suite_root/testSuite" \
    >"$tmp/suite.out" 2>&1 || fail "a clean run through upstream's runner failed: $(tail -2 "$tmp/suite.out")"
mapfile -t called <"$suite_root/called.txt"
[ "${called[0]}" -ge 2 ] || fail "the suite ran with TESTSUITE_PROCESSES=${called[0]}, one process for the whole list."
[ "${called[*]:1}" = "$suite_root/testSuite $suite_list" ] ||
    fail "upstream's runner got '${called[*]:1}', not the suite and its whole list."
rm "$suite_root/tools/runTestSuite.py"
! python3 -I "$SUITE_CHECK" --root "$suite_root" --run "$suite_root/testSuite" >"$tmp/suite.out" 2>&1 ||
    fail "a run without upstream's runner passed."

echo "OK: test-integrity guards hold when run: androidTest count, workload fixture-exit policy, mutation spot-check scoring, one connected selection per class, every androidTest class selected, the coverage gate's verdicts on seeded reports, and the upstream suite's verdicts on seeded logs."
