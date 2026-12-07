#!/bin/bash
# Configure upstream's Meson build in build.sim for the Android core and build
# it: the simulator, upstream's suite with --run-tests, or with --generated-only
# just the generated tables the core stages. --jobs, else R47_BUILD_JOBS, else
# CMAKE_BUILD_PARALLEL_LEVEL, else the host's count, sets the jobs.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
BUILD_DIR="$PROJECT_ROOT/build.sim"
JOB_COUNT=""
RUN_TESTS=false
GENERATED_ONLY=false
TEST_PGMS_STAGE_DIR="$PROJECT_ROOT/res/testPgms"
TEST_PGMS_OUTPUT_REL="src/generateTestPgms/testPgms.bin"

usage() {
    cat <<'EOF'
Usage:
    scripts/android/build_sim_assets.sh [--build-dir <dir>] [--jobs <count>] [--run-tests | --generated-only]

--generated-only builds just the generated tables the Android core stages
(r47_sim_generated_files), not the simulator: a no-op when they are current.
EOF
}

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

resolve_job_count() {
    if [ -n "$JOB_COUNT" ]; then
        normalize_job_count "$JOB_COUNT" || fail "Invalid --jobs value: $JOB_COUNT"
        return 0
    fi

    if JOB_COUNT=$(normalize_job_count "${R47_BUILD_JOBS-}"); then
        printf '%s\n' "$JOB_COUNT"
        return 0
    fi

    if JOB_COUNT=$(normalize_job_count "${CMAKE_BUILD_PARALLEL_LEVEL-}"); then
        printf '%s\n' "$JOB_COUNT"
        return 0
    fi

    JOB_COUNT=$(detect_job_count)
    printf '%s\n' "$JOB_COUNT"
}

ensure_required_tools() {
    command -v meson >/dev/null 2>&1 || fail "meson is required on PATH."
    command -v ninja >/dev/null 2>&1 || fail "ninja is required on PATH."
    command -v xlsxio_xlsx2csv >/dev/null 2>&1 || fail "xlsxio_xlsx2csv is required on PATH before generating Android core assets."
}

configure_build_dir() {
    if [ -d "$BUILD_DIR" ] && [ ! -f "$BUILD_DIR/build.ninja" ]; then
        rm -rf "$BUILD_DIR"
    fi

    if [ -f "$BUILD_DIR/build.ninja" ]; then
        meson setup "$BUILD_DIR" "$PROJECT_ROOT" \
            --reconfigure \
            --buildtype=custom \
            -DRASPBERRY=false \
            -DDECNUMBER_FASTMUL=true
        return 0
    fi

    meson setup "$BUILD_DIR" "$PROJECT_ROOT" \
        --buildtype=custom \
        -DRASPBERRY=false \
        -DDECNUMBER_FASTMUL=true
}

stage_test_programs() {
    local generated_test_pgms="$BUILD_DIR/$TEST_PGMS_OUTPUT_REL"

    [ -f "$generated_test_pgms" ] || fail "Missing generated test programs at $generated_test_pgms after ninja testPgms."

    mkdir -p "$TEST_PGMS_STAGE_DIR"
    cp "$generated_test_pgms" "$TEST_PGMS_STAGE_DIR/"
}

main() {
    while [ "$#" -gt 0 ]; do
        case "$1" in
            --build-dir)
                shift
                [ "$#" -gt 0 ] || fail "Missing value for --build-dir"
                BUILD_DIR="$1"
                ;;
            --jobs)
                shift
                [ "$#" -gt 0 ] || fail "Missing value for --jobs"
                JOB_COUNT="$1"
                ;;
            --run-tests)
                RUN_TESTS=true
                ;;
            --generated-only)
                GENERATED_ONLY=true
                ;;
            -h | --help)
                usage
                exit 0
                ;;
            *)
                fail "Unknown option: $1"
                ;;
        esac
        shift
    done

    JOB_COUNT=$(resolve_job_count)
    ensure_required_tools

    echo "--- Generating core assets (Meson/Ninja sim target) ---"
    configure_build_dir

    [ "$RUN_TESTS" = false ] || [ "$GENERATED_ONLY" = false ] ||
        fail "--run-tests needs the simulator; drop --generated-only."
    ninja_targets=(sim)
    if [ "$GENERATED_ONLY" = true ]; then
        # Meson writes version.h at configure time, so in a fresh build
        # directory it is a file, not a rule: ask ninja only for the rules.
        ninja_targets=()
        while read -r generated; do
            if ninja -C "$BUILD_DIR" -t query "$generated" >/dev/null 2>&1; then
                ninja_targets+=("$generated")
            fi
        done < <(r47_sim_generated_files)
        [ "${#ninja_targets[@]}" -gt 0 ] || fail "No generated table is a ninja target in $BUILD_DIR."
    fi
    if [ "$RUN_TESTS" = true ]; then
        ninja_targets+=(testPgms src/testSuite/testSuite)
    fi
    ninja -C "$BUILD_DIR" -j "$JOB_COUNT" "${ninja_targets[@]}"

    if [ "$GENERATED_ONLY" = true ]; then
        while read -r generated; do
            [ -f "$BUILD_DIR/$generated" ] || fail "Missing generated table $BUILD_DIR/$generated after the build."
        done < <(r47_sim_generated_files)
    fi

    if [ "$RUN_TESTS" = true ]; then
        echo "--- Staging simulator test programs for Meson testSuite ---"
        stage_test_programs
        echo "--- Running simulator tests (Meson testSuite target) ---"
        meson test -C "$BUILD_DIR" --print-errorlogs
    fi
}

main "$@"
