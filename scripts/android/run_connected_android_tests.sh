#!/bin/bash
# scripts/android/run_connected_android_tests.sh
#
# Run the instrumented tests on the connected device or emulator, through
# Gradle's connected task, one class to a selection, each under a timeout of its
# own. A selection must run at least one test, and exactly the class it names; a
# class whose @SdkSuppress floor is above the device's API level is skipped. A
# selection the timeout stops keeps the device log and a bug report, and fails
# the run, except that one whose APK install stalled, so that no test had started,
# runs once more, with whatever the stalled install left removed first. Such a
# stall is stopped as soon as it is proven, without waiting for the timeout. On
# Android 7, where installs stall, adb pushes each APK instead of streaming it.
#
# Required, each set by the CI job that runs it: R47_CONNECTED_ANDROID_TEST_JOBS,
# R47_CONNECTED_ANDROID_TEST_NDK_VERSION, R47_CONNECTED_ANDROID_TEST_ABI_FILTERS,
# R47_CONNECTED_ANDROID_TEST_CORE_COMMIT, and the source, upstream, and xlsxio
# _REPOSITORY_URL and _COMMIT pairs under R47_CONNECTED_ANDROID_TEST_, each the
# Gradle property of the build it tests.
#
# Optional: R47_CONNECTED_ANDROID_TEST_RELEASE_CHANNEL (dev),
# R47_CONNECTED_ANDROID_TEST_BUILD_TYPE (release on dev, else debug),
# R47_CONNECTED_ANDROID_TEST_RELEASE_MINIFY and
# R47_CONNECTED_ANDROID_TEST_RELEASE_SHRINK_RESOURCES (false), the build under
# test; R47_CONNECTED_ANDROID_SELECTION_TIMEOUT (10m) a class's bound,
# R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT (6m) the program fixtures',
# R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT (5m) each capture's, and
# R47_CONNECTED_ANDROID_INSTALL_WINDOW (60), in seconds, how long after its
# connected task starts a selection may show no app process before a proven
# install stall stops it;
# R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT_SIGNAL (TERM) the signal a timeout
# sends, and R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER (30s) the wait before it
# kills; R47_CONNECTED_ANDROID_TIMEOUT_BIN the timeout binary, else timeout or
# gtimeout; R47_CONNECTED_ANDROID_USE_DAEMON and
# R47_CONNECTED_ANDROID_ENABLE_CONFIGURATION_CACHE, Gradle's daemon and its
# configuration cache. R47_CONNECTED_ANDROID_DIR and
# R47_CONNECTED_ANDROID_LOG_DIR move the Android project and the logs, so
# run_test_integrity_contract.sh can run it in a sandbox.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
ANDROID_DIR="${R47_CONNECTED_ANDROID_DIR:-$PROJECT_ROOT/android}"
DEFAULTS_PATH="$ANDROID_DIR/r47-defaults.properties"
LOG_DIR="${R47_CONNECTED_ANDROID_LOG_DIR:-$PROJECT_ROOT/ci-artifacts/logs}"
CONNECTED_RESULTS_DIR="$ANDROID_DIR/app/build/outputs/androidTest-results/connected"
SELECTION_RESULTS_ROOT="$ANDROID_DIR/app/build/outputs/androidTest-results/selections"
DEVICE_LOG_TAG="R47ConnectedTest"
PROGRAM_FIXTURE_TEST_CLASS="io.github.ppigazzini.r47zen.ProgramFixtureInstrumentedTest"
R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT="${R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT:-6m}"
R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER="${R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER:-30s}"
R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT_SIGNAL="${R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT_SIGNAL:-TERM}"
# A device test that hangs, on a picker or a lock, fails its own selection at
# this bound, with its log, instead of the job's.
R47_CONNECTED_ANDROID_SELECTION_TIMEOUT="${R47_CONNECTED_ANDROID_SELECTION_TIMEOUT:-10m}"
# Each capture a timed-out selection keeps gets a bound of its own: a device
# wedged enough to hang a test can stall adb and dumpstate too.
R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT="${R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT:-5m}"
# Gradle installs both APKs and starts the app's process within seconds of the
# connected task's start, so a minute with no app process is a stall, not a slow
# install. watch_install reads it.
R47_CONNECTED_ANDROID_INSTALL_WINDOW="${R47_CONNECTED_ANDROID_INSTALL_WINDOW:-60}"
SELECTION_STOPPED_IN_INSTALL=false
# Each class runs as a selection of its own. A comma-joined -e class list ran
# only its first class under connectedReleaseAndroidTest, so one filter names
# one class, and each selection must report results for exactly that class.
NON_FIXTURE_TEST_CLASSES=(
    "io.github.ppigazzini.r47zen.FactorsInstrumentedTest"
    "io.github.ppigazzini.r47zen.ClipboardRoundTripInstrumentedTest"
    "io.github.ppigazzini.r47zen.DisplayDescriptionInstrumentedTest"
    "io.github.ppigazzini.r47zen.DisplayLifecycleInstrumentedTest"
    "io.github.ppigazzini.r47zen.DocumentLoopInstrumentedTest"
    "io.github.ppigazzini.r47zen.GraphRedrawInstrumentedTest"
    "io.github.ppigazzini.r47zen.GraphTouchStressInstrumentedTest"
    "io.github.ppigazzini.r47zen.KeypadTouchInstrumentedTest"
    "io.github.ppigazzini.r47zen.StorageAccessCoordinatorInstrumentedTest"
    "io.github.ppigazzini.r47zen.SystemBarInsetsInstrumentedTest"
    "io.github.ppigazzini.r47zen.AccessibilityChecksInstrumentedTest"
)
# Every connected selection is required: a timeout in any one fails the Android
# lane, never downgrades to a warning. The list is filled from the selection
# specs below. emit_fixture_timeout_warning is intentionally retained for any
# future non-required, timed selection.
REQUIRED_CONNECTED_ANDROID_SELECTIONS=()

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

is_truthy() {
    case "${1:-}" in
        1 | true | TRUE | yes | YES | on | ON)
            return 0
            ;;
        *)
            return 1
            ;;
    esac
}

require_env() {
    local name="$1"

    if [[ -z "${!name:-}" ]]; then
        fail "Missing required environment variable $name"
    fi
}

resolve_timeout_bin() {
    local requested_bin="${R47_CONNECTED_ANDROID_TIMEOUT_BIN:-}"

    if [[ -n "$requested_bin" ]]; then
        printf '%s\n' "$requested_bin"
        return 0
    fi

    if command -v timeout >/dev/null 2>&1; then
        printf '%s\n' timeout
        return 0
    fi

    if command -v gtimeout >/dev/null 2>&1; then
        printf '%s\n' gtimeout
        return 0
    fi

    return 1
}

sanitize_label() {
    printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | tr -c 'a-z0-9' '-'
}

# The connected device's API level, or nothing when adb does not say.
device_api_level() {
    adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r' | grep -E '^[0-9]+$' || true
}

# The minSdkVersion a test class's @SdkSuppress sets, or nothing. On a device below
# it AndroidJUnitRunner runs none of the class's tests, which is no broken filter,
# as on the minSdk row for a class whose floor is above it.
class_sdk_floor() {
    local source="$ANDROID_DIR/app/src/androidTest/java/${1//.//}.kt"
    [[ -f "$source" ]] || return 0
    sed -n 's/^@SdkSuppress(minSdkVersion = \([0-9]\{1,\}\))$/\1/p' "$source" | head -n 1
}

selection_requires_timeout_failure() {
    local selection_name="$1"
    local required_selection

    for required_selection in "${REQUIRED_CONNECTED_ANDROID_SELECTIONS[@]}"; do
        if [[ "$selection_name" == "$required_selection" ]]; then
            return 0
        fi
    done

    return 1
}

emit_fixture_timeout_warning() {
    local selection="$1"
    local reason="$2"
    local message="$selection did not finish within the Android connected-test budget (${reason}); the connected-test safety net killed that grouped selection and continued with degraded coverage."

    echo "WARNING: $message" >&2

    if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
        echo "::warning title=Android connected-test selection timeout::$message"
    fi

    if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
        printf '%s\n' "- Warning: $message" >>"$GITHUB_STEP_SUMMARY"
    fi
}

emit_required_fixture_timeout_error() {
    local selection="$1"
    local reason="$2"
    local log_file="$3"
    local device_log="$4"
    local bug_report="$5"
    local message="$selection did not finish within the Android connected-test budget (${reason}); this required connected-test selection now fails the Android lane. See $log_file, the device log $device_log, and the bug report $bug_report."

    echo "ERROR: $message" >&2

    if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
        echo "::error title=Required Android connected-test selection timeout::$message"
    fi

    if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
        printf '%s\n' "- Error: $message" >>"$GITHUB_STEP_SUMMARY"
    fi
}

emit_install_stall_warning() {
    local selection="$1"
    local device_log="$2"
    local stopper="$3"
    local message="$selection was stopped by $stopper with its APK install stalled and no test started; it runs once more. See the device log $device_log."

    echo "WARNING: $message" >&2

    if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
        echo "::warning title=Android connected-test install stall::$message"
    fi

    if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
        printf '%s\n' "- Warning: $message" >>"$GITHUB_STEP_SUMMARY"
    fi
}

cleanup_connected_test_processes() {
    if ! command -v adb >/dev/null 2>&1; then
        return 0
    fi

    adb shell am force-stop "$R47_CONNECTED_ANDROID_TEST_APPLICATION_ID" >/dev/null 2>&1 || true
    adb shell am force-stop "$R47_CONNECTED_ANDROID_APPLICATION_ID" >/dev/null 2>&1 || true
}

# Remove the app and the test package before a stalled selection runs again. The
# device can finish an install whose answer never reached adb, and Gradle installs
# without -r, so the second run would end at INSTALL_FAILED_ALREADY_EXISTS.
uninstall_connected_test_packages() {
    local package

    for package in "$R47_CONNECTED_ANDROID_TEST_APPLICATION_ID" "$R47_CONNECTED_ANDROID_APPLICATION_ID"; do
        "$TIMEOUT_BIN" --kill-after="$R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER" "$R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT" \
            adb uninstall "$package" >/dev/null 2>&1 || true
    done
}

# Keep the device log and a bug report of a selection the outer timeout stopped,
# before the force-stop ends a hung test that still runs: the selection's own
# results can hold no device log and never a thread's stack
# (android/docs/dev/tests-and-contracts.md says what UTP keeps).
capture_hung_selection_state() {
    local selection_name="$1"
    local device_log="$2"
    local bug_report="$3"

    echo "INFO: keeping the device log and a bug report of the hung selection $selection_name" >&2
    "$TIMEOUT_BIN" --kill-after="$R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER" "$R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT" \
        adb logcat -d -v threadtime >"$device_log" 2>&1 || true
    "$TIMEOUT_BIN" --kill-after="$R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER" "$R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT" \
        adb bugreport "$bug_report" >&2 || true
}

# Whether a hung selection never got past its install: on the Android 7 emulator
# an adb install can stall until its connection closes. Gradle installs the app,
# then the test package, and only then starts the app's process, which every test
# runs in. So both must hold: the device log has this selection's marker and no
# start of that process after it, and the device lists its packages without the
# test package. Anything less is no proof, and the selection fails as a hung test
# does. Android 7's log tool ends the marker's line with a space, so a line's
# trailing blanks are dropped before the match.
selection_stalled_in_install() {
    local selection_name="$1"
    local device_log="$2"
    local packages

    awk -v marker=" $DEVICE_LOG_TAG: $selection_name" -v app=":$R47_CONNECTED_ANDROID_APPLICATION_ID/" '
        { sub(/[ \r]+$/, "") }
        substr($0, length($0) - length(marker) + 1) == marker { marked = 1; started = 0 }
        / Start proc [0-9]+:/ && index($0, app) { started = 1 }
        END { exit !(marked && !started) }' "$device_log" || return 1
    packages="$("$TIMEOUT_BIN" --kill-after="$R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER" "$R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT" \
        adb shell pm list packages 2>/dev/null | tr -d '\r')" || return 1
    grep -q '^package:' <<<"$packages" &&
        ! grep -qxF "package:$R47_CONNECTED_ANDROID_TEST_APPLICATION_ID" <<<"$packages"
}

# The file watch_install creates when it stops a selection, so the caller can tell
# that stop from the outer timeout's, and the device log it reads to decide.
install_stop_flag() {
    printf '%s\n' "${1%.log}-install-stopped"
}
install_watch_log() {
    printf '%s\n' "${1%.log}-install-watch.tmp"
}

# Stop a selection whose APK install stalled, without waiting out its bound. Gradle
# prints "Running tests on devices:" as the connected task starts, then installs
# the app and the test package and starts the app's process, which takes seconds.
# So once that line is in the selection's log, a selection still running
# R47_CONNECTED_ANDROID_INSTALL_WINDOW seconds later that selection_stalled_in_install
# proves stalled gets TERM. The signal goes to the timeout that runs Gradle, which
# passes it on as at its bound. The watch looks once: a selection past its install
# is left to the outer timeout. A Gradle that does not print the line arms no
# watch, and the outer timeout stays the only stop.
watch_install() {
    local selection_name="$1"
    local log_file="$2"
    local pid="$3"
    local waited=0
    local device_log
    device_log="$(install_watch_log "$log_file")"

    until grep -q '^Running tests on devices: ' "$log_file" 2>/dev/null; do
        kill -0 "$pid" 2>/dev/null || return 0
        sleep 1
    done
    while [[ "$waited" -lt "$R47_CONNECTED_ANDROID_INSTALL_WINDOW" ]]; do
        kill -0 "$pid" 2>/dev/null || return 0
        sleep 1
        waited=$((waited + 1))
    done
    "$TIMEOUT_BIN" --kill-after="$R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER" "$R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT" \
        adb logcat -d -v threadtime >"$device_log" 2>/dev/null || true
    if selection_stalled_in_install "$selection_name" "$device_log" && kill -0 "$pid" 2>/dev/null; then
        : >"$(install_stop_flag "$log_file")"
        kill -TERM "$pid" 2>/dev/null || true
    fi
    rm -f "$device_log"
}

# Run Gradle, under the selection's bound when it has one, with watch_install
# beside it, and return Gradle's status.
run_watched_gradle() {
    local selection_name="$1"
    local log_file="$2"
    local timeout_duration="$3"
    local kill_after="$4"
    shift 4
    local pid watcher status=0

    if [[ -n "$timeout_duration" ]]; then
        "$TIMEOUT_BIN" \
            --verbose \
            --signal="$R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT_SIGNAL" \
            --kill-after="$kill_after" \
            "$timeout_duration" \
            ./gradlew "$@" &
    else
        ./gradlew "$@" &
    fi
    pid=$!
    # The watch writes nowhere tee reads: the kill below ends it at once, and a
    # child of it still running, a sleep or a capture, must not hold the pipe.
    watch_install "$selection_name" "$log_file" "$pid" >/dev/null 2>&1 &
    watcher=$!
    wait "$pid" || status=$?
    # TERM ends the watch at once, even inside a capture; that capture's file goes.
    kill "$watcher" 2>/dev/null || true
    wait "$watcher" 2>/dev/null || true
    rm -f "$(install_watch_log "$log_file")"
    return "$status"
}

# Run one selection and return Gradle's status, or 124 when watch_install stopped
# it; SELECTION_STOPPED_IN_INSTALL says which stopped a 124.
run_connected_selection() {
    local selection_name="$1"
    local selection_filter="$2"
    local log_file="$3"
    local timeout_duration="$4"
    local kill_after="$5"
    local status=0
    local gradle_args=(
        --max-workers "$R47_CONNECTED_ANDROID_TEST_JOBS"
        "$R47_CONNECTED_ANDROID_TASK"
    )

    if is_truthy "${R47_CONNECTED_ANDROID_USE_DAEMON:-}"; then
        gradle_args+=(--daemon)
    else
        gradle_args+=(--no-daemon)
    fi

    gradle_args+=(
        --stacktrace
        --console=plain
    )

    if is_truthy "${R47_CONNECTED_ANDROID_ENABLE_CONFIGURATION_CACHE:-}"; then
        gradle_args+=(--configuration-cache)
    fi

    gradle_args+=(
        "-Pr47.ndkVersion=$R47_CONNECTED_ANDROID_TEST_NDK_VERSION"
        "-Pr47.abiFilters=$R47_CONNECTED_ANDROID_TEST_ABI_FILTERS"
        "-Pr47.releaseMinify=$R47_CONNECTED_ANDROID_TEST_RELEASE_MINIFY"
        "-Pr47.releaseShrinkResources=$R47_CONNECTED_ANDROID_TEST_RELEASE_SHRINK_RESOURCES"
        "-Pr47.coreVersion=$R47_CONNECTED_ANDROID_TEST_CORE_VERSION"
        "-Pr47.releaseChannel=$R47_CONNECTED_ANDROID_TEST_RELEASE_CHANNEL"
        "-Pr47.testBuildType=$R47_CONNECTED_ANDROID_TEST_BUILD_TYPE"
        "-Pr47.sourceRepositoryUrl=$R47_CONNECTED_ANDROID_TEST_SOURCE_REPOSITORY_URL"
        "-Pr47.sourceCommit=$R47_CONNECTED_ANDROID_TEST_SOURCE_COMMIT"
        "-Pr47.upstreamSourceRepositoryUrl=$R47_CONNECTED_ANDROID_TEST_UPSTREAM_SOURCE_REPOSITORY_URL"
        "-Pr47.upstreamSourceCommit=$R47_CONNECTED_ANDROID_TEST_UPSTREAM_SOURCE_COMMIT"
        "-Pr47.xlsxioSourceRepositoryUrl=$R47_CONNECTED_ANDROID_TEST_XLSXIO_SOURCE_REPOSITORY_URL"
        "-Pr47.xlsxioSourceCommit=$R47_CONNECTED_ANDROID_TEST_XLSXIO_SOURCE_COMMIT"
        # Instrumentation opt-in: the program-load bridge is excluded by default
        # (it must not ship to users); the connected suite needs its native entry
        # points, so the androidTest build here re-enables it.
        "-Pr47.includeProgramLoadTestBridge=true"
        # The storage tests launch StorageAccessTestActivity and open documents of
        # RecordingDocumentProvider, which join the release manifest only on
        # request; no shipped build declares them.
        "-Pr47.includeInstrumentationHost=true"
        "-Pandroid.testInstrumentationRunnerArguments.class=$selection_filter"
    )
    # Every install stall seen was on Android 7, inside the package manager command
    # adb streams an APK into.
    if [[ -n "$DEVICE_API_LEVEL" && "$DEVICE_API_LEVEL" -lt 26 ]]; then
        gradle_args+=("-Pr47.pushInstall=true")
    fi

    echo "INFO: Running connected Android test selection $selection_name" >&2

    mkdir -p "$LOG_DIR"
    cleanup_connected_test_processes
    # Where this selection starts in the device log, for selection_stalled_in_install.
    adb shell log -t "$DEVICE_LOG_TAG" "$selection_name" >/dev/null 2>&1 || true

    SELECTION_STOPPED_IN_INSTALL=false
    rm -f "$(install_stop_flag "$log_file")"
    # Empty before the watch starts, which could otherwise read a line an earlier
    # run left before tee truncates the file.
    : >"$log_file"
    set +e
    run_watched_gradle "$selection_name" "$log_file" "$timeout_duration" "$kill_after" "${gradle_args[@]}" 2>&1 |
        tee "$log_file"
    status=${PIPESTATUS[0]}
    set -e
    # A selection that ended on its own keeps its status, even if the watch had
    # just decided to stop it.
    if [[ "$status" -ne 0 && -e "$(install_stop_flag "$log_file")" ]]; then
        SELECTION_STOPPED_IN_INSTALL=true
        status=124
    fi
    rm -f "$(install_stop_flag "$log_file")"

    return "$status"
}

require_env R47_CONNECTED_ANDROID_TEST_JOBS
require_env R47_CONNECTED_ANDROID_TEST_NDK_VERSION
require_env R47_CONNECTED_ANDROID_TEST_ABI_FILTERS
require_env R47_CONNECTED_ANDROID_TEST_CORE_COMMIT
require_env R47_CONNECTED_ANDROID_TEST_SOURCE_REPOSITORY_URL
require_env R47_CONNECTED_ANDROID_TEST_SOURCE_COMMIT
require_env R47_CONNECTED_ANDROID_TEST_UPSTREAM_SOURCE_REPOSITORY_URL
require_env R47_CONNECTED_ANDROID_TEST_UPSTREAM_SOURCE_COMMIT
require_env R47_CONNECTED_ANDROID_TEST_XLSXIO_SOURCE_REPOSITORY_URL
require_env R47_CONNECTED_ANDROID_TEST_XLSXIO_SOURCE_COMMIT

TIMEOUT_BIN="$(resolve_timeout_bin)" || fail "Neither timeout nor gtimeout is available on PATH. Install GNU coreutils timeout or set R47_CONNECTED_ANDROID_TIMEOUT_BIN explicitly."
[[ "$R47_CONNECTED_ANDROID_INSTALL_WINDOW" =~ ^[1-9][0-9]*$ ]] ||
    fail "R47_CONNECTED_ANDROID_INSTALL_WINDOW must be a whole number of seconds, not '$R47_CONNECTED_ANDROID_INSTALL_WINDOW'."

if [[ ! -f "$DEFAULTS_PATH" ]]; then
    fail "Missing defaults file at $DEFAULTS_PATH"
fi

R47_CONNECTED_ANDROID_TEST_CORE_VERSION="$(printf '%.8s' "$R47_CONNECTED_ANDROID_TEST_CORE_COMMIT")"
R47_CONNECTED_ANDROID_TEST_RELEASE_CHANNEL="${R47_CONNECTED_ANDROID_TEST_RELEASE_CHANNEL:-dev}"
R47_CONNECTED_ANDROID_TEST_BUILD_TYPE="${R47_CONNECTED_ANDROID_TEST_BUILD_TYPE:-}"
R47_CONNECTED_ANDROID_TEST_RELEASE_MINIFY="${R47_CONNECTED_ANDROID_TEST_RELEASE_MINIFY:-false}"
R47_CONNECTED_ANDROID_TEST_RELEASE_SHRINK_RESOURCES="${R47_CONNECTED_ANDROID_TEST_RELEASE_SHRINK_RESOURCES:-false}"
if [[ -z "$R47_CONNECTED_ANDROID_TEST_BUILD_TYPE" ]]; then
    if [[ "$R47_CONNECTED_ANDROID_TEST_RELEASE_CHANNEL" == "dev" ]]; then
        R47_CONNECTED_ANDROID_TEST_BUILD_TYPE="release"
    else
        R47_CONNECTED_ANDROID_TEST_BUILD_TYPE="debug"
    fi
fi
R47_ANDROID_APPLICATION_ID="$(r47_default R47_DEFAULT_ANDROID_APPLICATION_ID "$DEFAULTS_PATH")"

case "$R47_CONNECTED_ANDROID_TEST_BUILD_TYPE" in
    debug)
        R47_CONNECTED_ANDROID_TASK=":app:connectedDebugAndroidTest"
        R47_CONNECTED_ANDROID_APPLICATION_ID="${R47_ANDROID_APPLICATION_ID}.debug"
        ;;
    release)
        R47_CONNECTED_ANDROID_TASK=":app:connectedReleaseAndroidTest"
        if [[ "$R47_CONNECTED_ANDROID_TEST_RELEASE_CHANNEL" == "dev" ]]; then
            R47_CONNECTED_ANDROID_APPLICATION_ID="${R47_ANDROID_APPLICATION_ID}.dev"
        else
            R47_CONNECTED_ANDROID_APPLICATION_ID="$R47_ANDROID_APPLICATION_ID"
        fi
        ;;
    *)
        fail "Unsupported R47_CONNECTED_ANDROID_TEST_BUILD_TYPE value: $R47_CONNECTED_ANDROID_TEST_BUILD_TYPE"
        ;;
esac

R47_CONNECTED_ANDROID_TEST_APPLICATION_ID="${R47_CONNECTED_ANDROID_APPLICATION_ID}.test"

TEST_SELECTION_SPECS=()
for test_class in "${NON_FIXTURE_TEST_CLASSES[@]}"; do
    TEST_SELECTION_SPECS+=(
        "${test_class##*.}|$test_class|$R47_CONNECTED_ANDROID_SELECTION_TIMEOUT|$R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER"
    )
done
TEST_SELECTION_SPECS+=(
    "ProgramFixtureInstrumentation|${PROGRAM_FIXTURE_TEST_CLASS}|$R47_CONNECTED_ANDROID_FIXTURE_TIMEOUT|$R47_CONNECTED_ANDROID_FIXTURE_KILL_AFTER"
)
for selection_spec in "${TEST_SELECTION_SPECS[@]}"; do
    REQUIRED_CONNECTED_ANDROID_SELECTIONS+=("${selection_spec%%|*}")
done

cd "$ANDROID_DIR"
rm -rf "$SELECTION_RESULTS_ROOT"
DEVICE_API_LEVEL="$(device_api_level)"
# The first app that hides the system bars gets Android's "Viewing full screen"
# window on top, and the system refuses a test's tap that lands on it (Android 7:
# SecurityException, INJECT_EVENTS). Mark it seen, as the user's tap would.
adb shell settings put secure immersive_mode_confirmations confirmed >/dev/null 2>&1 || true

for selection_spec in "${TEST_SELECTION_SPECS[@]}"; do
    IFS='|' read -r selection_name selection_filter timeout_duration kill_after <<<"$selection_spec"
    sdk_floor="$(class_sdk_floor "$selection_filter")"
    if [[ -n "$sdk_floor" && -n "$DEVICE_API_LEVEL" && "$DEVICE_API_LEVEL" -lt "$sdk_floor" ]]; then
        echo "INFO: connected selection $selection_name skipped: $selection_filter needs API $sdk_floor (@SdkSuppress), the device runs $DEVICE_API_LEVEL" >&2
        continue
    fi
    log_file="$LOG_DIR/android-connected-$(sanitize_label "$selection_name").log"
    selection_results="$SELECTION_RESULTS_ROOT/$(sanitize_label "$selection_name")"

    # Each selection starts from an empty results directory and keeps its own
    # copy under selections/, so the zero-test guard counts what this selection
    # ran, never a result file an earlier selection left behind.
    for attempt in 1 2; do
        rm -rf "$CONNECTED_RESULTS_DIR" "$selection_results"
        status=0
        run_connected_selection "$selection_name" "$selection_filter" "$log_file" "$timeout_duration" "$kill_after" ||
            status=$?
        if [[ -d "$CONNECTED_RESULTS_DIR" ]]; then
            mkdir -p "$SELECTION_RESULTS_ROOT"
            mv "$CONNECTED_RESULTS_DIR" "$selection_results"
        fi
        [[ "$status" -eq 124 || "$status" -eq 137 ]] || break

        device_log="${log_file%.log}-logcat.log"
        bug_report="${log_file%.log}-bugreport.zip"
        capture_hung_selection_state "$selection_name" "$device_log" "$bug_report"
        stalled=false
        if [[ "$attempt" -eq 1 ]] && selection_stalled_in_install "$selection_name" "$device_log"; then
            stalled=true
        fi
        cleanup_connected_test_processes
        [[ "$stalled" == true ]] || break
        uninstall_connected_test_packages

        # The second run writes the same three files, so the first's move aside.
        for kept in "$log_file" "$device_log" "$bug_report"; do
            [[ ! -e "$kept" ]] || mv "$kept" "${log_file%.log}-install-stall${kept#"${log_file%.log}"}"
        done
        if [[ "$SELECTION_STOPPED_IN_INSTALL" == true ]]; then
            stopper="the install watch"
        else
            stopper="the outer timeout"
        fi
        emit_install_stall_warning "$selection_name" "${log_file%.log}-install-stall-logcat.log" "$stopper"
    done

    if [[ "$status" -eq 0 ]]; then
        # A passing selection must have executed at least one test. A hardcoded
        # -e class filter whose class was renamed or removed can otherwise report
        # success having run nothing, silently shrinking the suite.
        executed="$(count_androidtest_cases "$selection_results")"
        if [[ "$executed" -eq 0 ]]; then
            fail "Connected Android test selection $selection_name reported success but executed 0 tests (check the class filter in NON_FIXTURE_TEST_CLASSES / PROGRAM_FIXTURE_TEST_CLASS). See $log_file."
        fi
        ran_classes="$(androidtest_classes_run "$selection_results")"
        if [[ "$ran_classes" != "$selection_filter" ]]; then
            fail "Connected Android test selection $selection_name asked for $selection_filter but its results report: ${ran_classes:-no class}. See $log_file."
        fi
        echo "INFO: connected selection $selection_name executed $executed test case(s) of $selection_filter" >&2
        continue
    fi

    case "$status" in
        124 | 137)
            reason="the outer timeout had to stop the hung connected-test selection"
            if [[ "$SELECTION_STOPPED_IN_INSTALL" == true ]]; then
                reason="the install watch stopped it with its APK install stalled and no test started"
            fi
            if selection_requires_timeout_failure "$selection_name"; then
                emit_required_fixture_timeout_error "$selection_name" "$reason" \
                    "$log_file" "$device_log" "$bug_report"
                exit 1
            fi
            emit_fixture_timeout_warning "$selection_name" "$reason"
            ;;
        *)
            fail "Connected Android test selection $selection_name failed with exit status $status. See $log_file."
            ;;
    esac
done
