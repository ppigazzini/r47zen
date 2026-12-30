#!/bin/bash
# Build the staged core and the Android bridge for the host, in HOST_TOOL_BUILD and
# PC_BUILD, and run the imported .p47 fixtures REQUIRED_PROGRAM_FIXTURE_SPECS lists,
# the one list of them. host_workload_regression.c is the harness: it has no
# calculator thread and no main loop, but runs each program on a worker thread
# while it pushes keys and watches, and each fixture's entry in its
# kProgramFixtureScenarios table says what that fixture proves. Every fixture runs
# in its own process under an outer timeout and kill. A name with a colon is a
# second scenario on the file before it: MANSLV2.p47 runs to its root, and
# MANSLV2.p47:stop is stopped mid-solve.
#
# A fixture fails the run when it ends with a calculator error in lastErrorCode, but
# the solver abort the harness's own R/S raises in MANSLV2.p47:stop; with
# gmpMemInBytes not at 0, the invariant upstream's items.c self-check holds; on a
# wrong value or display hash; or on the outer timeout, unless a tolerate setting
# below names it.
# R47_WORKLOAD_SEED_GMP_LEAK=1 leaks one long integer per fixture, to prove the GMP
# check fires. The runner's list, the harness's table, and the fixtures
# ProgramFixtureInstrumentedTest runs must be one set, or the runner fails before
# it builds.
#
# linux-ci.yml's host-workload-regressions job runs it. It proves the shared core
# starts the fixtures, computes the verified results, and stops MANSLV2.p47:stop
# on a pushed R/S within a bound; it proves nothing about Android's stop delivery
# or the UI thread, and adds nothing to the emulator's fixtures.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
BUILD_DIR="${HOST_WORKLOAD_BUILD_DIR:-$PROJECT_ROOT/android/build/workload-regressions-host}"
TRACKED_CPP_DIR="$PROJECT_ROOT/android/app/src/main/cpp"
DEFAULT_UPSTREAM_PROGRAM_ROOT="$PROJECT_ROOT/res/PROGRAMS"
PROGRAM_ROOT="${PROGRAM_ROOT:-}"
PREPARE_NATIVE_INPUTS_SCRIPT="$PROJECT_ROOT/scripts/android/prepare_native_build_inputs.sh"
HOST_WORKLOAD_OUTPUT_NAME="${HOST_WORKLOAD_OUTPUT_NAME:-r47-workload-regression}"
CC_BIN="${CC:-cc}"
HOST_WORKLOAD_STOP_TIMEOUT_EXIT_CODE="${HOST_WORKLOAD_STOP_TIMEOUT_EXIT_CODE:-3}"
HOST_WORKLOAD_FIXTURE_TIMEOUT="${HOST_WORKLOAD_FIXTURE_TIMEOUT:-25s}"
HOST_WORKLOAD_FIXTURE_KILL_AFTER="${HOST_WORKLOAD_FIXTURE_KILL_AFTER:-5s}"
HOST_WORKLOAD_FIXTURE_TIMEOUT_SIGNAL="${HOST_WORKLOAD_FIXTURE_TIMEOUT_SIGNAL:-TERM}"
# When true, a fixture that runs but exits non-zero (e.g. a value-oracle
# mismatch or a crash) is recorded as degraded coverage instead of failing the
# run. The PGO training overlay sets this so a fixture whose output drifts under
# a new upstream cannot break the Android build; the dedicated correctness lane
# leaves it false so the oracle still gates. Compile and setup failures stay
# fatal regardless -- this only affects a fixture's own runtime exit.
HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE="${HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE:-false}"
# Narrower than the flag above: when true, only an OUTER wall-clock timeout
# (exit 124/137) is recorded as degraded coverage instead of failing the run; a
# fixture that runs to a wrong result (oracle mismatch) or crashes (e.g. an ASan
# abort, exit 134) still fails. The plain correctness lane leaves it false so a
# genuine hang still fails.
HOST_WORKLOAD_TOLERATE_TIMEOUT="${HOST_WORKLOAD_TOLERATE_TIMEOUT:-false}"
# Narrower still: a space/comma-separated allowlist of fixture names whose OUTER
# wall-clock timeout is tolerated as degraded coverage, leaving every other
# fixture's timeout fatal. No lane sets it: every fixture ends within its bound
# under each sanitizer too, so a timeout fails each lane but the PGO overlay. It
# is for a local run on a machine too slow for a bound.
HOST_WORKLOAD_TOLERATE_TIMEOUT_FIXTURES="${HOST_WORKLOAD_TOLERATE_TIMEOUT_FIXTURES:-}"
REQUIRED_PROGRAM_FIXTURE_SPECS=(
    "BinetV4.p47|$HOST_WORKLOAD_FIXTURE_TIMEOUT|$HOST_WORKLOAD_FIXTURE_KILL_AFTER"
    "GudrmPL.p47|$HOST_WORKLOAD_FIXTURE_TIMEOUT|$HOST_WORKLOAD_FIXTURE_KILL_AFTER"
    "MANSLV2.p47|$HOST_WORKLOAD_FIXTURE_TIMEOUT|$HOST_WORKLOAD_FIXTURE_KILL_AFTER"
    "MANSLV2.p47:stop|$HOST_WORKLOAD_FIXTURE_TIMEOUT|$HOST_WORKLOAD_FIXTURE_KILL_AFTER"
    "NQueens.p47|$HOST_WORKLOAD_FIXTURE_TIMEOUT|$HOST_WORKLOAD_FIXTURE_KILL_AFTER"
    "SPIRALk.p47|$HOST_WORKLOAD_FIXTURE_TIMEOUT|$HOST_WORKLOAD_FIXTURE_KILL_AFTER"
)

# Print each fixture that REQUIRED_PROGRAM_FIXTURE_SPECS, the harness's
# kProgramFixtureScenarios table, and ProgramFixtureInstrumentedTest's test
# methods do not all name, with the lists that do; nothing when they agree. A
# fixture in the table alone never runs; one in the specs alone has no oracle;
# one the Android class leaves out is never run on Android.
program_fixture_list_gaps() {
    local harness="$SCRIPT_DIR/host_workload_regression.c"
    local android_test="$PROJECT_ROOT/android/app/src/androidTest/java/io/github/ppigazzini/r47zen/ProgramFixtureInstrumentedTest.kt"
    {
        printf '%s\tREQUIRED_PROGRAM_FIXTURE_SPECS\n' "${REQUIRED_PROGRAM_FIXTURE_SPECS[@]%%|*}"
        sed -n 's/^[[:space:]]*{\.program_name = "\([^"]*\)".*/\1\tkProgramFixtureScenarios/p' "$harness"
        sed -n 's/^[[:space:]]*runRequestedProgramFixture("\([^"]*\)").*/\1\tProgramFixtureInstrumentedTest/p' \
            "$android_test"
    } | LC_ALL=C sort -u | awk -F'\t' '
        { lists[$1] = lists[$1] (lists[$1] == "" ? "" : ", ") $2; count[$1]++ }
        END { for (name in count) if (count[name] != 3) print name ": in " lists[name] " only" }
    ' | LC_ALL=C sort
}

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

resolve_timeout_bin() {
    local requested_bin="${HOST_WORKLOAD_TIMEOUT_BIN:-}"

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

emit_fixture_timeout_warning() {
    local fixture="$1"
    local reason="$2"
    local message="$fixture did not finish within the host workload budget (${reason}); the host safety net kept the lane moving, so this run only records degraded coverage for that fixture."

    echo "WARNING: $message" >&2

    if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
        echo "::warning title=Host workload timeout::$message"
    fi

    if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
        printf '%s\n' "- Warning: $message" >>"$GITHUB_STEP_SUMMARY"
    fi
}

emit_fixture_failure_warning() {
    local fixture="$1"
    local status="$2"
    local message="$fixture exited with status ${status} (a value-oracle mismatch or a crash); tolerated as degraded PGO training coverage. The dedicated host-workload-regressions lane gates this as a correctness failure."

    echo "WARNING: $message" >&2

    if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
        echo "::warning title=Host workload fixture failure tolerated::$message"
    fi

    if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
        printf '%s\n' "- Warning: $message" >>"$GITHUB_STEP_SUMMARY"
    fi
}

fixture_timeout_tolerated() {
    # An outer wall-clock timeout (exit 124/137) is tolerated as degraded
    # coverage when the broad PGO flag is set, when the timeout-only flag is set,
    # or when this specific fixture is on the per-fixture timeout allowlist.
    local fixture="$1"

    if [[ "$HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE" == "true" ||
        "$HOST_WORKLOAD_TOLERATE_TIMEOUT" == "true" ]]; then
        return 0
    fi

    local entry
    for entry in ${HOST_WORKLOAD_TOLERATE_TIMEOUT_FIXTURES//,/ }; do
        if [[ "$entry" == "$fixture" ]]; then
            return 0
        fi
    done

    return 1
}

run_host_workload_fixture() {
    local fixture="$1"
    local timeout_bin="$2"
    local timeout_duration="$3"
    local kill_after="$4"
    local status=0

    echo "INFO: Running host workload $fixture" >&2

    set +e
    "$timeout_bin" \
        --verbose \
        --signal="$HOST_WORKLOAD_FIXTURE_TIMEOUT_SIGNAL" \
        --kill-after="$kill_after" \
        "$timeout_duration" \
        "$BUILD_DIR/$HOST_WORKLOAD_OUTPUT_NAME" \
        --program-root "$PROGRAM_ROOT" \
        --program-name "$fixture"
    status=$?
    set -e

    case "$status" in
        0)
            return 0
            ;;
        "$HOST_WORKLOAD_STOP_TIMEOUT_EXIT_CODE")
            # Exit 3 (WORKLOAD_RESULT_STOP_TIMEOUT) is NOT a benign report: the
            # harness returns it only when a direct-stop fixture (MANSLV2.p47:stop)
            # was asked to stop and the worker still had not finished within the
            # bounded deadline -- i.e. the stop plumbing this fixture exists to
            # guard failed. A successful bounded interrupt exits 0 through the
            # PASS path. Treat it as a fixture failure: the correctness lane must
            # fail, and only the broad PGO training flag tolerates it as degraded
            # coverage. The timeout flags do not apply -- a stop that never
            # completes is not an outer wall-clock timeout.
            if [[ "$HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE" == "true" ]]; then
                emit_fixture_failure_warning "$fixture" "$status"
                return 0
            fi
            echo "ERROR: $fixture bounded stop never completed (exit $status); the direct-stop plumbing regressed." >&2
            return "$status"
            ;;
        124 | 137)
            emit_fixture_timeout_warning "$fixture" "the outer timeout had to kill the hung workload process"
            # The OUTER timeout had to kill a process that hung past the harness's
            # own deadline (e.g. in r47_init_runtime / fnLoadProgram before the
            # deadline loop). The PGO training lane tolerates any fixture failure;
            # a run that sets HOST_WORKLOAD_TOLERATE_TIMEOUT_FIXTURES tolerates it
            # for the fixtures that names; every correctness lane fails on it.
            if fixture_timeout_tolerated "$fixture"; then
                return 0
            fi
            return "$status"
            ;;
        *)
            if [[ "$HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE" == "true" ]]; then
                emit_fixture_failure_warning "$fixture" "$status"
                return 0
            fi
            return "$status"
            ;;
    esac
}

resolve_program_root() {
    if [[ -n "$PROGRAM_ROOT" ]]; then
        printf '%s\n' "$PROGRAM_ROOT"
        return 0
    fi

    printf '%s\n' "$DEFAULT_UPSTREAM_PROGRAM_ROOT"
}

main() {
    local fixture_gaps
    fixture_gaps="$(program_fixture_list_gaps)"
    [[ -z "$fixture_gaps" ]] || fail "the runner, the harness, and the Android test name different fixtures: $fixture_gaps"

    PROGRAM_ROOT="$(resolve_program_root)"

    if [[ ! -d "$PROGRAM_ROOT" ]]; then
        fail "Program root $PROGRAM_ROOT does not exist. Run the Android build path that stages program fixtures, run ./scripts/upstream-sync/upstream.sh sync --auto --write-lock, or set PROGRAM_ROOT explicitly."
    fi

    if ! command -v "$CC_BIN" >/dev/null 2>&1; then
        fail "Compiler $CC_BIN is not available on PATH."
    fi

    TIMEOUT_BIN="$(resolve_timeout_bin)" || fail "Neither timeout nor gtimeout is available on PATH. Install GNU coreutils timeout or set HOST_WORKLOAD_TIMEOUT_BIN explicitly."

    if ! command -v "$TIMEOUT_BIN" >/dev/null 2>&1; then
        fail "Timeout helper $TIMEOUT_BIN is not available on PATH."
    fi

    for fixture_spec in "${REQUIRED_PROGRAM_FIXTURE_SPECS[@]}"; do
        IFS='|' read -r fixture _ _ <<<"$fixture_spec"
        if [[ ! -f "$PROGRAM_ROOT/${fixture%%:*}" ]]; then
            fail "Program root $PROGRAM_ROOT is missing ${fixture%%:*}."
        fi
    done

    env \
        -u CC \
        -u CPPFLAGS \
        -u CFLAGS \
        -u LDFLAGS \
        R47_ANDROID_STAGED_CPP_DIR="$STAGED_CPP_DIR" \
        bash "$PREPARE_NATIVE_INPUTS_SCRIPT"

    mkdir -p "$BUILD_DIR"

    JDK_HOME="$(resolve_jdk_home)"

    # The app's compile flags and C files, read from its CMakeLists.txt, and GMP,
    # built with the caller's CFLAGS and LDFLAGS too, so the PGO overlay's
    # instrumentation covers it.
    local host_flags host_sources gmp_prefix
    gmp_prefix="$(r47_host_gmp "$CC_BIN" "-O2 ${CFLAGS:-}" "${LDFLAGS:-}")"
    host_flags="$(r47_host_core_flags "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR" "$JDK_HOME" "$gmp_prefix")"
    mapfile -t CORE_FLAGS <<<"$host_flags"
    host_sources="$(r47_host_core_sources "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR")"
    mapfile -t CORE_SOURCES <<<"$host_sources"

    EXTRA_CPPFLAGS=()
    EXTRA_CFLAGS=()
    EXTRA_LDFLAGS=()

    if [[ -n "${CPPFLAGS:-}" ]]; then
        read -r -a EXTRA_CPPFLAGS <<<"${CPPFLAGS}"
    fi

    if [[ -n "${CFLAGS:-}" ]]; then
        read -r -a EXTRA_CFLAGS <<<"${CFLAGS}"
    fi

    if [[ -n "${LDFLAGS:-}" ]]; then
        read -r -a EXTRA_LDFLAGS <<<"${LDFLAGS}"
    fi

    r47_compile_objects "$BUILD_DIR/objects" "$CC_BIN" "${CORE_FLAGS[@]}" -O0 -g -pthread \
        -DHOST_TOOL_BUILD \
        "${EXTRA_CPPFLAGS[@]}" \
        "${EXTRA_CFLAGS[@]}" \
        -- \
        "$PROJECT_ROOT/scripts/workload-regressions/host_workload_regression.c" \
        "${CORE_SOURCES[@]}"
    # The link takes the caller's CFLAGS too: a sanitizer's runtime comes from
    # them, and under the PGO overlay's ThinLTO they set the code's level.
    "$CC_BIN" -O0 -g -pthread \
        "${EXTRA_CFLAGS[@]}" \
        "$BUILD_DIR/objects"/*.o \
        "$gmp_prefix/lib/libgmp.a" \
        "${EXTRA_LDFLAGS[@]}" \
        -lm \
        -o "$BUILD_DIR/$HOST_WORKLOAD_OUTPUT_NAME"
    # collect-pgo-profile.yml uploads the overlay's build directory whole.
    rm -rf "$BUILD_DIR/objects"

    for fixture_spec in "${REQUIRED_PROGRAM_FIXTURE_SPECS[@]}"; do
        IFS='|' read -r fixture timeout_duration kill_after <<<"$fixture_spec"
        run_host_workload_fixture "$fixture" "$TIMEOUT_BIN" "$timeout_duration" "$kill_after"
    done
}

# Run only when executed. Sourcing defines the defaults and functions without
# building anything, which is how run_test_integrity_contract.sh drives
# run_host_workload_fixture against a stub timeout.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    main "$@"
fi
