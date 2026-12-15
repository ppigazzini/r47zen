#!/bin/bash
# Collect the host PGO profile the Android release library is built with, from
# upstream's testSuite under the pinned NDK Clang; --help says how and lists the
# training corpus. It runs the program fixtures to profile them, not to judge them:
# run_workload_regressions.sh is what verifies what they do.
#
# R47_BUILD_JOBS sets the build's jobs. R47_HOST_PGO_TRAINING_WORKLOAD is
# --training-workload's default, full unset.
# R47_HOST_PGO_INCLUDE_PROGRAM_FIXTURES, a boolean, says whether the program
# fixtures train too; unset, full and broad-ci take them.
# R47_HOST_PROFILE_RUNTIME_PATH names the host profile runtime archive, in place
# of the one looked up for the host's architecture.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
ANDROID_DIR="$PROJECT_ROOT/android"
DEFAULTS_FILE="$ANDROID_DIR/r47-defaults.properties"
TESTSUITE_TESTS_DIR="$PROJECT_ROOT/src/testSuite/tests"
DEFAULT_OUTPUT_DIR="$ANDROID_DIR/build/host-pgo"
PROFILE_NAME="r47-host-core.profdata"
RAW_PROFILE_SUBDIR="raw"
HOST_BUILD_SUBDIR="build"
PROGRAM_FIXTURE_BUILD_SUBDIR="workload-build"
PROGRAM_FIXTURE_STAGE_SUBDIR="program-fixtures"
RESOURCE_SHIM_SUBDIR="resource-dir"
INPUT_SUBDIR="inputs"
PKG_CONFIG_SUBDIR="pkgconfig"
LOG_SUBDIR="logs"
RUNTIME_SUBDIR="runtime"
MATRIX_WORKLOAD_SOURCE="$TESTSUITE_TESTS_DIR/matrix.txt"
DEFAULT_TRAINING_WORKLOAD="full"
TESTSUITE_FULL_LIST="$TESTSUITE_TESTS_DIR/testSuiteList.txt"
TESTSUITE_RUNNER="$PROJECT_ROOT/tools/runTestSuite.py"
MESON_BUILD_TYPE="release"
EXPECTED_RELEASE_OPT_FLAG="-O3"
PROGRAM_FIXTURE_OUTPUT_NAME="r47-workload-regression-pgo"
PROGRAM_FIXTURE_STAGING_SCRIPT="$PROJECT_ROOT/scripts/android/stage_program_fixture_assets.sh"
PROGRAM_FIXTURE_UPSTREAM_ROOT="$PROJECT_ROOT/res/PROGRAMS"
GMP_TRAINING_SOURCE="$SCRIPT_DIR/gmp_pgo_training.c"
GMP_TRAINING_BINARY_NAME="gmp-pgo-training"
# The steps that read or time something: the matrix slice, the flag check, and
# the timed training runs.
PGO_STEPS="$SCRIPT_DIR/host_pgo_steps.py"

OUTPUT_DIR="$DEFAULT_OUTPUT_DIR"
TRAINING_WORKLOAD_RAW="${R47_HOST_PGO_TRAINING_WORKLOAD:-$DEFAULT_TRAINING_WORKLOAD}"
PROGRAM_ROOT_OVERRIDE="${PROGRAM_ROOT:-}"
NDK_ROOT="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
HOST_PROFILE_RUNTIME_PATH="${R47_HOST_PROFILE_RUNTIME_PATH:-}"

usage() {
    cat <<'EOF'
Usage: scripts/workload-regressions/collect_host_pgo_profile.sh [--output-dir <dir>] [--ndk-root <dir>] [--training-workload <full|broad-ci|matrix|matrix-prefix-N>] [--program-root <dir>]

Builds the upstream testSuite target with the pinned NDK Clang and llvm-profdata
pair, collects raw LLVM IRPGO profiles from a representative multi-family
workload, and merges them into an indexed .profdata file that can be fed back
into the Android Release native build.

The maintained CI default is the full corpus: upstream's own
src/testSuite/tests/testSuiteList.txt, every file its `ninja test` runs, read
in place so the paths a file names resolve as they do upstream, and run by
upstream's own tools/runTestSuite.py, each file in its own process. broad-ci is a
slice of it for a quick local run: programs, tvm, jacobi_audit, normal_i,
gamma, trig, prime, factorial, and an upstream-derived matrix-prefix-85 slice.
The testSuite links the instrumented GMP through a gmp.pc in the output
directory, and gmp_pgo_training.c then runs the core's GMP calls at sizes up
to its 3328-bit cap, which the testSuite's mostly small numbers leave cold.

The Android NDK does not ship the host Linux profiling runtime archive needed
to link -fprofile-generate binaries. This script therefore synthesizes a
temporary Clang resource-dir shim that reuses a host-installed
libclang_rt.profile archive. Override that archive explicitly with
R47_HOST_PROFILE_RUNTIME_PATH when needed.

Supported --training-workload values:

- full
- broad-ci
- matrix
- matrix-prefix-N

--program-root is used only for the program-fixture overlay collected through
run_workload_regressions.sh. It does not affect the upstream testSuite files.
When the overlay is enabled and no explicit program root is supplied, the
collector prefers a synced workspace PROGRAMS tree, and otherwise stages
canonical PROGRAMS fixtures into its own output directory.
EOF
}

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

warn() {
    echo "WARNING: $*" >&2
}

absolutize_path() {
    case "$1" in
        /*)
            printf '%s\n' "$1"
            ;;
        *)
            printf '%s/%s\n' "$PROJECT_ROOT" "$1"
            ;;
    esac
}

join_with_delimiter() {
    local delimiter="$1"
    shift
    local joined=""
    local element=""

    for element in "$@"; do
        if [[ -z "$joined" ]]; then
            joined="$element"
        else
            joined+="$delimiter$element"
        fi
    done

    printf '%s\n' "$joined"
}

validate_positive_integer() {
    case "$1" in
        '' | *[!0-9]* | 0)
            fail "$2 must be a positive integer."
            ;;
    esac
}

require_command() {
    command -v "$1" >/dev/null 2>&1 || fail "Required command '$1' is not available on PATH."
}

resolve_android_ndk_root() {
    local sdk_root=""
    local ndk_version=""

    if [[ -n "$NDK_ROOT" ]]; then
        printf '%s\n' "$NDK_ROOT"
        return 0
    fi

    sdk_root=$(r47_android_sdk_root) ||
        fail "Set ANDROID_HOME, or write android/local.properties, before collecting host PGO profiles."
    ndk_version=$(r47_default R47_DEFAULT_ANDROID_NDK_VERSION "$DEFAULTS_FILE")
    NDK_ROOT="$sdk_root/ndk/$ndk_version"

    [[ -d "$NDK_ROOT" ]] || fail "Pinned NDK not found at $NDK_ROOT"
    printf '%s\n' "$NDK_ROOT"
}

ensure_xlsxio_tool() {
    local xlsxio_commit=""
    local cache_bin_dir=""
    local temp_bin_dir=""

    if command -v xlsxio_xlsx2csv >/dev/null 2>&1; then
        return 0
    fi

    xlsxio_commit=$(r47_default R47_DEFAULT_XLSXIO_COMMIT "$DEFAULTS_FILE")
    cache_bin_dir="$HOME/.cache/r47/xlsxio/$xlsxio_commit/bin"

    if [ -x "$cache_bin_dir/xlsxio_xlsx2csv" ]; then
        export PATH="$cache_bin_dir:$PATH"
    fi

    temp_bin_dir="${TMPDIR:-}/bin"
    if [ -n "${TMPDIR:-}" ] && [ -x "$temp_bin_dir/xlsxio_xlsx2csv" ]; then
        export PATH="$temp_bin_dir:$PATH"
    fi

    command -v xlsxio_xlsx2csv >/dev/null 2>&1 || fail "xlsxio_xlsx2csv is required on PATH before collecting host PGO profiles."
}

resolve_llvm_tool() {
    local tool_name="$1"
    local ndk_root="$2"
    local tool_path="$ndk_root/toolchains/llvm/prebuilt/linux-x86_64/bin/$tool_name"

    [[ -x "$tool_path" ]] || fail "Missing LLVM tool $tool_path"
    printf '%s\n' "$tool_path"
}

resolve_ndk_llvm_major_version() {
    local version_text=""

    version_text="$($CLANG_BIN --version | head -n1)"
    sed -nE 's/.*clang version ([0-9]+).*/\1/p' <<<"$version_text"
}

resolve_host_profile_runtime_suffix() {
    case "$(uname -m)" in
        x86_64 | amd64)
            printf '%s\n' "x86_64"
            ;;
        aarch64 | arm64)
            printf '%s\n' "aarch64"
            ;;
        i386 | i686)
            printf '%s\n' "i386"
            ;;
        *)
            fail "Unsupported host architecture $(uname -m) for host profile runtime lookup. Set R47_HOST_PROFILE_RUNTIME_PATH explicitly."
            ;;
    esac
}

resolve_host_profile_runtime_path() {
    local llvm_major="$1"
    local runtime_suffix=""
    local runtime_path=""
    local resource_dir=""
    local versioned_clang=""

    if [[ -n "$HOST_PROFILE_RUNTIME_PATH" ]]; then
        [[ -f "$HOST_PROFILE_RUNTIME_PATH" ]] || fail "Host profile runtime archive $HOST_PROFILE_RUNTIME_PATH does not exist."
        printf '%s\n' "$HOST_PROFILE_RUNTIME_PATH"
        return 0
    fi

    runtime_suffix=$(resolve_host_profile_runtime_suffix)

    [[ -n "$llvm_major" ]] || fail "Missing LLVM major version for host profile runtime lookup."

    versioned_clang="$(command -v "clang-$llvm_major" 2>/dev/null || true)"
    if [[ -n "$versioned_clang" ]]; then
        resource_dir="$($versioned_clang --print-resource-dir 2>/dev/null || true)"
    elif command -v clang >/dev/null 2>&1; then
        resource_dir="$(clang --print-resource-dir 2>/dev/null || true)"
        if [[ "$resource_dir" != *"/$llvm_major"* ]]; then
            resource_dir=""
        fi
    fi

    if [[ -n "$resource_dir" ]]; then
        runtime_path="$resource_dir/lib/linux/libclang_rt.profile-${runtime_suffix}.a"
        if [[ -f "$runtime_path" ]]; then
            printf '%s\n' "$runtime_path"
            return 0
        fi
    fi

    runtime_path="$({ find /usr/lib -path "*/lib/clang/${llvm_major}*/lib/linux/libclang_rt.profile-${runtime_suffix}.a" 2>/dev/null || true; } | LC_ALL=C sort -V | tail -n 1)"
    [[ -n "$runtime_path" ]] || fail "Could not locate a host LLVM profiling runtime archive matching LLVM ${llvm_major} for ${runtime_suffix}. Install clang-${llvm_major} and libclang-rt-${llvm_major}-dev, or set R47_HOST_PROFILE_RUNTIME_PATH explicitly."
    printf '%s\n' "$runtime_path"
}

resolve_ndk_resource_dir() {
    local resource_dir=""

    resource_dir="$($CLANG_BIN --print-resource-dir)"
    [[ -d "$resource_dir" ]] || fail "NDK Clang resource dir $resource_dir does not exist."
    printf '%s\n' "$resource_dir"
}

prepare_resource_dir_shim() {
    local ndk_resource_dir="$1"
    local host_profile_runtime="$2"
    local shim_dir="$OUTPUT_DIR/$RESOURCE_SHIM_SUBDIR"
    local target_triple=""
    local entry=""
    local base_name=""

    target_triple="$($CLANG_BIN -print-target-triple)"
    [[ -n "$target_triple" ]] || fail "Failed to resolve host target triple from $CLANG_BIN"

    rm -rf "$shim_dir"
    mkdir -p "$shim_dir/lib"

    while IFS= read -r entry; do
        base_name="$(basename "$entry")"
        if [[ "$base_name" != "lib" ]]; then
            ln -s "$entry" "$shim_dir/$base_name"
        fi
    done < <(find "$ndk_resource_dir" -mindepth 1 -maxdepth 1 -print | LC_ALL=C sort)

    while IFS= read -r entry; do
        base_name="$(basename "$entry")"
        ln -s "$entry" "$shim_dir/lib/$base_name"
    done < <(find "$ndk_resource_dir/lib" -mindepth 1 -maxdepth 1 -print | LC_ALL=C sort)

    mkdir -p "$shim_dir/lib/$target_triple"
    ln -s "$host_profile_runtime" "$shim_dir/lib/$target_triple/libclang_rt.profile.a"

    printf '%s\n' "$shim_dir"
}

# shellcheck disable=SC2034  # workload_*_ref are nameref out-params; writes update the caller's variables
resolve_training_workload_descriptor() {
    local raw_workload="$1"
    local -n workload_id_ref="$2"
    local -n workload_name_ref="$3"
    local -n workload_limit_ref="$4"
    local derived_limit=""

    case "$raw_workload" in
        full)
            workload_id_ref="full"
            workload_name_ref="full"
            workload_limit_ref=""
            ;;
        broad-ci)
            workload_id_ref="broad-ci"
            workload_name_ref="broad_ci"
            workload_limit_ref=""
            ;;
        matrix)
            workload_id_ref="matrix"
            workload_name_ref="matrix"
            workload_limit_ref=""
            ;;
        matrix-prefix-*)
            derived_limit="${raw_workload#matrix-prefix-}"
            validate_positive_integer "$derived_limit" "matrix-prefix workload limit"
            workload_id_ref="matrix-prefix-$derived_limit"
            workload_name_ref="matrix_prefix_$derived_limit"
            workload_limit_ref="$derived_limit"
            ;;
        *)
            fail "Unknown training workload '$raw_workload'. Use full, broad-ci, matrix, or matrix-prefix-N."
            ;;
    esac
}

stage_upstream_test_input() {
    local input_name="$1"
    local source_path="$TESTSUITE_TESTS_DIR/$input_name.txt"
    local staged_path="$INPUT_ROOT/$input_name.txt"

    [ -f "$source_path" ] || fail "Missing upstream testSuite input at $source_path"
    ln -sfn "$source_path" "$staged_path"
}

stage_matrix_prefix_input() {
    local output_name="$1"
    local out_limit="$2"
    local staged_path="$INPUT_ROOT/$output_name.txt"

    [ -f "$MATRIX_WORKLOAD_SOURCE" ] || fail "Missing matrix workload source at $MATRIX_WORKLOAD_SOURCE"

    python3 -I "$PGO_STEPS" slice-matrix "$MATRIX_WORKLOAD_SOURCE" "$staged_path" "$out_limit"

    GENERATED_TRAINING_INPUTS+=("$output_name")
}

prepare_training_input() {
    WORKLOAD_LIST_PATH="$INPUT_ROOT/${TRAINING_WORKLOAD_NAME}_list.txt"
    TRAINING_INPUTS_DIR="$INPUT_ROOT"
    TRAINING_WORKLOAD_ENTRIES=()
    GENERATED_TRAINING_INPUTS=()
    TRAINING_WORKLOAD_ENTRIES_CSV=""
    TRAINING_GENERATED_INPUTS_CSV=""

    mkdir -p "$INPUT_ROOT"
    rm -f "$WORKLOAD_LIST_PATH"
    find "$INPUT_ROOT" -mindepth 1 -maxdepth 1 -type l -delete
    find "$INPUT_ROOT" -mindepth 1 -maxdepth 1 -type f -name '*.txt' -delete

    case "$TRAINING_WORKLOAD_ID" in
        full)
            # Upstream's list stays where it is: an entry names its file
            # relative to the list, and a few name upstream sources by a path
            # relative to it too.
            [ -f "$TESTSUITE_FULL_LIST" ] || fail "Missing upstream testSuite list at $TESTSUITE_FULL_LIST"
            WORKLOAD_LIST_PATH="$TESTSUITE_FULL_LIST"
            TRAINING_INPUTS_DIR="$TESTSUITE_TESTS_DIR"
            mapfile -t TRAINING_WORKLOAD_ENTRIES < <(sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' \
                -e '/^;/d' -e '/^$/d' "$TESTSUITE_FULL_LIST")
            [[ ${#TRAINING_WORKLOAD_ENTRIES[@]} -gt 0 ]] || fail "$TESTSUITE_FULL_LIST names no test file."
            ;;
        broad-ci)
            TRAINING_WORKLOAD_ENTRIES=(
                programs
                tvm
                jacobi_audit
                normal_i
                gamma
                trig
                prime
                factorial
                matrix_prefix_85
            )

            stage_upstream_test_input programs
            stage_upstream_test_input tvm
            stage_upstream_test_input jacobi_audit
            stage_upstream_test_input normal_i
            stage_upstream_test_input gamma
            stage_upstream_test_input trig
            stage_upstream_test_input prime
            stage_upstream_test_input factorial
            stage_matrix_prefix_input matrix_prefix_85 85
            ;;
        matrix)
            TRAINING_WORKLOAD_ENTRIES=(matrix)
            stage_upstream_test_input matrix
            ;;
        matrix-prefix-*)
            TRAINING_WORKLOAD_ENTRIES=("$TRAINING_WORKLOAD_NAME")
            stage_matrix_prefix_input "$TRAINING_WORKLOAD_NAME" "$TRAINING_WORKLOAD_LIMIT"
            ;;
        *)
            fail "Unsupported training workload id '$TRAINING_WORKLOAD_ID' while preparing inputs."
            ;;
    esac

    [[ "$TRAINING_WORKLOAD_ID" == "full" ]] ||
        printf '%s\n' "${TRAINING_WORKLOAD_ENTRIES[@]}" >"$WORKLOAD_LIST_PATH"
    TRAINING_WORKLOAD_ENTRIES_CSV=$(join_with_delimiter ',' "${TRAINING_WORKLOAD_ENTRIES[@]}")
    TRAINING_GENERATED_INPUTS_CSV=$(join_with_delimiter ',' "${GENERATED_TRAINING_INPUTS[@]}")
}

ensure_runtime_root() {
    local entry=""
    local base_name=""

    rm -rf "$RUNTIME_ROOT/res"
    mkdir -p "$RUNTIME_ROOT/res"

    if [[ -d "$PROJECT_ROOT/res" ]]; then
        while IFS= read -r entry; do
            base_name="$(basename "$entry")"
            if [[ "$base_name" == "testPgms" ]]; then
                continue
            fi
            ln -sfn "$entry" "$RUNTIME_ROOT/res/$base_name"
        done < <(find "$PROJECT_ROOT/res" -mindepth 1 -maxdepth 1 -print | LC_ALL=C sort)
    fi
}

prepare_program_workload_runtime() {
    local testpgms_path="$HOST_BUILD_DIR/src/generateTestPgms/testPgms.bin"

    ensure_runtime_root
    ninja -C "$HOST_BUILD_DIR" -j "$JOBS" testPgms >&2

    mkdir -p "$RUNTIME_ROOT/res/testPgms"
    ln -sfn "$testpgms_path" "$RUNTIME_ROOT/res/testPgms/testPgms.bin"
}

# Upstream's runner copies the test programs from res/testPgms into the folder of
# each process it starts.
stage_training_test_programs() {
    [ -f "$TESTSUITE_RUNNER" ] ||
        fail "Missing upstream's suite runner at $TESTSUITE_RUNNER; sync an upstream core that has it."
    ninja -C "$HOST_BUILD_DIR" -j "$JOBS" testPgms >&2
    mkdir -p "$PROJECT_ROOT/res/testPgms"
    cp "$HOST_BUILD_DIR/src/generateTestPgms/testPgms.bin" "$PROJECT_ROOT/res/testPgms/"
}

should_collect_program_fixture_overlay() {
    local requested_state="${R47_HOST_PGO_INCLUDE_PROGRAM_FIXTURES:-}"

    if [[ -n "$requested_state" ]]; then
        case "$requested_state" in
            1 | true | TRUE | yes | YES | on | ON)
                return 0
                ;;
            0 | false | FALSE | no | NO | off | OFF)
                return 1
                ;;
            *)
                fail "R47_HOST_PGO_INCLUDE_PROGRAM_FIXTURES must be a boolean when set."
                ;;
        esac
    fi

    [[ "$TRAINING_WORKLOAD_ID" == "full" || "$TRAINING_WORKLOAD_ID" == "broad-ci" ]]
}

# shellcheck disable=SC2034  # out_*_ref are nameref out-params; writes update the caller's variables
resolve_program_fixture_overlay_root() {
    local -n out_root_ref="$1"
    local -n out_source_ref="$2"
    local staged_root="$OUTPUT_DIR/$PROGRAM_FIXTURE_STAGE_SUBDIR"

    if [[ -n "$PROGRAM_ROOT_OVERRIDE" ]]; then
        out_root_ref="$PROGRAM_ROOT_OVERRIDE"
        out_source_ref="override"
        return 0
    fi

    if [[ -d "$PROGRAM_FIXTURE_UPSTREAM_ROOT" ]]; then
        out_root_ref="$PROGRAM_FIXTURE_UPSTREAM_ROOT"
        out_source_ref="workspace-upstream"
        return 0
    fi

    warn "Program fixture root is not already staged; collecting canonical PROGRAMS fixtures into $staged_root"
    bash "$PROGRAM_FIXTURE_STAGING_SCRIPT" --output-dir "$staged_root" >&2

    [[ -d "$staged_root/PROGRAMS" ]] ||
        fail "Program fixture staging did not produce $staged_root/PROGRAMS"

    out_root_ref="$staged_root/PROGRAMS"
    out_source_ref="collector-staged"
}

resolve_program_fixture_runtime_cwd() {
    prepare_program_workload_runtime
    printf '%s\n' "$RUNTIME_ROOT"
}

run_program_fixture_profile_overlay() {
    local runtime_cwd="$1"

    mkdir -p "$(dirname "$PROGRAM_FIXTURE_LOG_PATH")"

    # PGO training only needs the fixtures to execute so their profiles can be
    # collected; correctness is gated by the dedicated host-workload-regressions
    # lane, not here. Tolerate a fixture's own runtime failure (e.g. a value
    # oracle that drifted under a new upstream) as degraded coverage so it cannot
    # break the Android build. Compile and setup failures still propagate. The
    # toggles are scoped to this overlay subprocess only.
    # HOST_WORKLOAD_RUN_TO_COMPLETION runs a fixture the correctness lane stops
    # after a time window, MANSLV2, to its own end instead, under its timeout:
    # a window holds as much work as the runner does in it, so the profile
    # would change with the runner's speed.
    HOST_WORKLOAD_TOLERATE_FIXTURE_FAILURE=true \
        HOST_WORKLOAD_RUN_TO_COMPLETION=true \
        python3 -I "$PGO_STEPS" timed-run --name "program-fixture overlay" \
        --log "$PROGRAM_FIXTURE_LOG_PATH" --cwd "$runtime_cwd" --warn-degraded \
        -- bash "$SCRIPT_DIR/run_workload_regressions.sh"
}

validate_effective_cflags() {
    local build_dir="$1"
    local required_cflags="$2"
    local compile_commands_path="$build_dir/compile_commands.json"

    [ -f "$compile_commands_path" ] || fail "Missing compile_commands.json in $build_dir"

    python3 -I "$PGO_STEPS" check-cflags -- \
        "$compile_commands_path" "$EXPECTED_RELEASE_OPT_FLAG" "$required_cflags"
}

configure_instrumented_build() {
    require_command meson
    require_command ninja
    ensure_xlsxio_tool

    rm -rf "$HOST_BUILD_DIR"

    # -fsigned-char and -fno-strict-aliasing as the app compiles the core, so the profile
    # describes the code the release runs (run_core_language_flags_contract.sh).
    INSTRUMENT_CFLAGS="-fsigned-char -fno-strict-aliasing -flto=thin -fprofile-generate=$RAW_PROFILE_DIR -fprofile-update=atomic -resource-dir=$RESOURCE_DIR_SHIM"
    INSTRUMENT_LDFLAGS="-flto=thin -fuse-ld=lld -fprofile-generate=$RAW_PROFILE_DIR -resource-dir=$RESOURCE_DIR_SHIM"

    # Upstream's meson.build takes GMP from pkg-config, which names the host's
    # own, built without instrumentation: the testSuite's long-integer cases
    # would then train the core and never GMP. gmp.pc here names the
    # instrumented GMP of build_gmp.sh instead, with the flags the program
    # fixture overlay builds it with, so both share one build.
    local gmp_version pkg_config_dir="$OUTPUT_DIR/$PKG_CONFIG_SUBDIR"
    INSTRUMENTED_GMP_PREFIX="$(r47_host_gmp "$CLANG_BIN" "-O2 -O3 -DNDEBUG $INSTRUMENT_CFLAGS" "$INSTRUMENT_LDFLAGS")" ||
        fail "Could not build the instrumented GMP."
    gmp_version="$(r47_default R47_DEFAULT_GMP_VERSION "$DEFAULTS_FILE")"
    mkdir -p "$pkg_config_dir"
    printf '%s\n' "prefix=$INSTRUMENTED_GMP_PREFIX" "Name: GMP" \
        "Description: the instrumented GMP build_gmp.sh built for PGO training" \
        "Version: $gmp_version" "Cflags: -I\${prefix}/include" \
        "Libs: \${prefix}/lib/libgmp.a" >"$pkg_config_dir/gmp.pc"

    env \
        -u CC \
        -u AR \
        -u RANLIB \
        -u CPPFLAGS \
        -u CFLAGS \
        -u LDFLAGS \
        CC="$CLANG_BIN" \
        AR="$LLVM_AR_BIN" \
        RANLIB="$LLVM_RANLIB_BIN" \
        CFLAGS="$INSTRUMENT_CFLAGS" \
        LDFLAGS="$INSTRUMENT_LDFLAGS" \
        PKG_CONFIG_PATH="$pkg_config_dir${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}" \
        meson setup "$HOST_BUILD_DIR" \
        --buildtype="$MESON_BUILD_TYPE" \
        -DRASPBERRY=false \
        -DDECNUMBER_FASTMUL=true

    validate_effective_cflags "$HOST_BUILD_DIR" "-fsigned-char -fno-strict-aliasing -flto=thin -fprofile-generate=$RAW_PROFILE_DIR"
    grep -qF -- "$INSTRUMENTED_GMP_PREFIX/lib/libgmp.a" "$HOST_BUILD_DIR/build.ninja" ||
        fail "The testSuite build does not link the instrumented GMP $INSTRUMENTED_GMP_PREFIX/lib/libgmp.a; meson took another, and the testSuite would train no GMP code."

    ninja -C "$HOST_BUILD_DIR" -j "$JOBS" src/c47/vcs.h
    ninja -C "$HOST_BUILD_DIR" -j "$JOBS" src/testSuite/testSuite

    INSTRUMENTED_BINARY_PATH="$HOST_BUILD_DIR/src/testSuite/testSuite"
    [ -x "$INSTRUMENTED_BINARY_PATH" ] || fail "Missing instrumented testSuite binary at $INSTRUMENTED_BINARY_PATH"
}

# Upstream's runner starts each file of the list in its own process, from the
# state fnReset() sets, and upstream records its expected values that way: in one
# process a file starts from the settings the file before it left, and a plot hash
# can fail. With TESTSUITE_PROCESSES=1 the runner uses one process, so it gets at
# least 2. The processes share the raw profiles: -fprofile-generate names them
# default_%m.profraw, which the runtime merges under a file lock.
measure_training_run() {
    local binary_path="$1"
    local list_path="$2"
    local log_path="$3"

    mkdir -p "$(dirname "$log_path")"

    TESTSUITE_PROCESSES="$TRAINING_PROCESSES" \
        python3 -I "$PGO_STEPS" timed-run --name "upstream's suite" --log "$log_path" --cwd "$PROJECT_ROOT" \
        -- python3 -I "$TESTSUITE_RUNNER" "$binary_path" "$list_path"
}

# The trainer compiles without instrumentation, so its own main() adds no
# record; the link's -fprofile-generate brings the profiling runtime, and the
# instrumented GMP writes its counters into the raw directory with the rest.
run_gmp_training() {
    local binary_path="$OUTPUT_DIR/$GMP_TRAINING_BINARY_NAME"

    mkdir -p "$(dirname "$GMP_TRAINING_LOG_PATH")"
    "$CLANG_BIN" -O2 -I"$INSTRUMENTED_GMP_PREFIX/include" -c "$GMP_TRAINING_SOURCE" -o "$binary_path.o" ||
        fail "Could not compile $GMP_TRAINING_SOURCE."
    # shellcheck disable=SC2086 # a flag list, split on purpose
    "$CLANG_BIN" $INSTRUMENT_LDFLAGS "$binary_path.o" "$INSTRUMENTED_GMP_PREFIX/lib/libgmp.a" -o "$binary_path" ||
        fail "Could not link $GMP_TRAINING_BINARY_NAME with the instrumented GMP."
    LLVM_PROFILE_FILE="$RAW_PROFILE_DIR/$GMP_TRAINING_BINARY_NAME-%p.profraw" \
        python3 -I "$PGO_STEPS" timed-run --name "$GMP_TRAINING_BINARY_NAME" --log "$GMP_TRAINING_LOG_PATH" \
        --cwd "$OUTPUT_DIR" -- "$binary_path"
}

while [[ "$#" -gt 0 ]]; do
    case "$1" in
        --output-dir)
            shift
            [[ "$#" -gt 0 ]] || fail "Missing value for --output-dir"
            OUTPUT_DIR="$1"
            ;;
        --program-root)
            shift
            [[ "$#" -gt 0 ]] || fail "Missing value for --program-root"
            PROGRAM_ROOT_OVERRIDE="$1"
            ;;
        --ndk-root)
            shift
            [[ "$#" -gt 0 ]] || fail "Missing value for --ndk-root"
            NDK_ROOT="$1"
            ;;
        --training-workload)
            shift
            [[ "$#" -gt 0 ]] || fail "Missing value for --training-workload"
            TRAINING_WORKLOAD_RAW="$1"
            ;;
        -h | --help)
            usage
            exit 0
            ;;
        *)
            fail "Unknown argument: $1"
            ;;
    esac
    shift
done

OUTPUT_DIR=$(absolutize_path "$OUTPUT_DIR")
TESTSUITE_TESTS_DIR=$(absolutize_path "$TESTSUITE_TESTS_DIR")
MATRIX_WORKLOAD_SOURCE=$(absolutize_path "$MATRIX_WORKLOAD_SOURCE")

if [[ -n "$PROGRAM_ROOT_OVERRIDE" ]]; then
    PROGRAM_ROOT_OVERRIDE=$(absolutize_path "$PROGRAM_ROOT_OVERRIDE")
fi

resolve_training_workload_descriptor \
    "$TRAINING_WORKLOAD_RAW" \
    TRAINING_WORKLOAD_ID \
    TRAINING_WORKLOAD_NAME \
    TRAINING_WORKLOAD_LIMIT

NDK_ROOT=$(resolve_android_ndk_root)
CLANG_BIN=$(resolve_llvm_tool clang "$NDK_ROOT")
LLVM_AR_BIN=$(resolve_llvm_tool llvm-ar "$NDK_ROOT")
LLVM_RANLIB_BIN=$(resolve_llvm_tool llvm-ranlib "$NDK_ROOT")
LLVM_PROFDATA_BIN=$(resolve_llvm_tool llvm-profdata "$NDK_ROOT")
NDK_LLVM_MAJOR=$(resolve_ndk_llvm_major_version)
RAW_PROFILE_DIR="$OUTPUT_DIR/$RAW_PROFILE_SUBDIR"
HOST_BUILD_DIR="$OUTPUT_DIR/$HOST_BUILD_SUBDIR"
PROGRAM_FIXTURE_BUILD_DIR="$OUTPUT_DIR/$PROGRAM_FIXTURE_BUILD_SUBDIR"
INPUT_ROOT="$OUTPUT_DIR/$INPUT_SUBDIR"
TRAINING_LOG_PATH="$OUTPUT_DIR/$LOG_SUBDIR/${TRAINING_WORKLOAD_NAME}.log"
PROGRAM_FIXTURE_LOG_PATH="$OUTPUT_DIR/$LOG_SUBDIR/program-fixture-overlay.log"
GMP_TRAINING_LOG_PATH="$OUTPUT_DIR/$LOG_SUBDIR/$GMP_TRAINING_BINARY_NAME.log"
PROFILE_PATH="$OUTPUT_DIR/$PROFILE_NAME"
METADATA_PATH="$OUTPUT_DIR/BUILD-METADATA.txt"
RUNTIME_ROOT="$OUTPUT_DIR/$RUNTIME_SUBDIR"
JOBS="${R47_BUILD_JOBS:-}"

[[ -n "$NDK_LLVM_MAJOR" ]] || fail "Failed to determine LLVM major version from $CLANG_BIN"

if ! JOBS=$(normalize_job_count "$JOBS"); then
    JOBS=$(detect_job_count)
fi

HOST_PROFILE_RUNTIME_PATH=$(resolve_host_profile_runtime_path "$NDK_LLVM_MAJOR")

rm -rf "$OUTPUT_DIR"
mkdir -p "$RAW_PROFILE_DIR"

prepare_training_input

NDK_RESOURCE_DIR=$(resolve_ndk_resource_dir)
RESOURCE_DIR_SHIM=$(prepare_resource_dir_shim "$NDK_RESOURCE_DIR" "$HOST_PROFILE_RUNTIME_PATH")

configure_instrumented_build

# The release build defines NDEBUG, which drops the glue's debug thread checks; a profile
# taken with them in would not match the release functions it is meant for.
PROGRAM_FIXTURE_CFLAGS="-O3 -DNDEBUG $INSTRUMENT_CFLAGS"
PROGRAM_FIXTURE_LDFLAGS="$INSTRUMENT_LDFLAGS"

stage_training_test_programs
TRAINING_PROCESSES=$((JOBS > 1 ? JOBS : 2))

echo "INFO: Collecting host-core PGO profile from $TRAINING_WORKLOAD_ID" >&2
TRAINING_ELAPSED_SECONDS=$(measure_training_run \
    "$INSTRUMENTED_BINARY_PATH" \
    "$WORKLOAD_LIST_PATH" \
    "$TRAINING_LOG_PATH")

echo "INFO: Training GMP at the core's long-integer sizes" >&2
GMP_TRAINING_ELAPSED_SECONDS=$(run_gmp_training)

PROGRAM_FIXTURE_OVERLAY_ENABLED=false
PROGRAM_FIXTURE_OVERLAY_ELAPSED_SECONDS=""
PROGRAM_FIXTURE_OVERLAY_PROGRAM_ROOT=""
PROGRAM_FIXTURE_OVERLAY_PROGRAM_ROOT_SOURCE=""
PROGRAM_FIXTURE_OVERLAY_RUNTIME_CWD=""

if should_collect_program_fixture_overlay; then
    PROGRAM_FIXTURE_OVERLAY_ENABLED=true
    resolve_program_fixture_overlay_root \
        PROGRAM_FIXTURE_OVERLAY_PROGRAM_ROOT \
        PROGRAM_FIXTURE_OVERLAY_PROGRAM_ROOT_SOURCE
    PROGRAM_FIXTURE_OVERLAY_RUNTIME_CWD=$(resolve_program_fixture_runtime_cwd)
    PROGRAM_FIXTURE_OVERLAY_ELAPSED_SECONDS=$(
        CC="$CLANG_BIN" \
            CFLAGS="$PROGRAM_FIXTURE_CFLAGS" \
            LDFLAGS="$PROGRAM_FIXTURE_LDFLAGS" \
            HOST_WORKLOAD_BUILD_DIR="$PROGRAM_FIXTURE_BUILD_DIR" \
            HOST_WORKLOAD_OUTPUT_NAME="$PROGRAM_FIXTURE_OUTPUT_NAME" \
            PROGRAM_ROOT="$PROGRAM_FIXTURE_OVERLAY_PROGRAM_ROOT" \
            run_program_fixture_profile_overlay "$PROGRAM_FIXTURE_OVERLAY_RUNTIME_CWD"
    )
fi

mapfile -t RAW_PROFILES < <(find "$RAW_PROFILE_DIR" -type f -name '*.profraw' | LC_ALL=C sort)

if [[ ${#RAW_PROFILES[@]} -eq 0 ]]; then
    fail "No raw LLVM profile files were generated in $RAW_PROFILE_DIR. This usually means the host profiling runtime is incompatible with $CLANG_BIN."
fi

# LLVM keys a static function's counters by the path the compiler was given.
# Meson's testSuite build passes upstream sources relative to its build
# directory (../../../src/c47/x.c from ci-artifacts/pgo/build), and the Android
# build passes the absolute staged path, so -fprofile-use found none of the
# broad-ci counters of a static function. Merge to text, rename those keys to
# the staged spelling, and merge again; the fixture overlay already compiles the
# staged path, and records that meet under one key and hash add up. The suite's
# own sources keep their relative keys: the Android build never compiles them.
PROFILE_TEXT_PATH="${PROFILE_PATH%.profdata}.proftext"
STAGED_CPP_ROOT="$(r47_staged_cpp_dir)"
SOURCE_ROOT_FROM_BUILD="$(realpath --relative-to="$HOST_BUILD_DIR" "$PROJECT_ROOT")"
SOURCE_ROOT_PATTERN="${SOURCE_ROOT_FROM_BUILD//./\\.}"
"$LLVM_PROFDATA_BIN" merge --text --output="$PROFILE_TEXT_PATH" "${RAW_PROFILES[@]}"
STATIC_KEYS_RENAMED="$(grep -cE "^$SOURCE_ROOT_PATTERN/(src/c47|dep/decNumberICU)/" "$PROFILE_TEXT_PATH" || true)"
# None found means the testSuite build spells its paths another way now, and
# the rename would miss every key without a word.
[ "$STATIC_KEYS_RENAMED" -gt 0 ] ||
    fail "The profile holds no core function keyed under $SOURCE_ROOT_FROM_BUILD/src/c47 or $SOURCE_ROOT_FROM_BUILD/dep/decNumberICU; the testSuite build's source paths changed, so the staged rename in $(basename "$0") needs updating."
sed -i \
    -e "s|^$SOURCE_ROOT_PATTERN/src/c47/|$STAGED_CPP_ROOT/c47/|" \
    -e "s|^$SOURCE_ROOT_PATTERN/dep/decNumberICU/|$STAGED_CPP_ROOT/decNumberICU/|" \
    "$PROFILE_TEXT_PATH"
echo "Renamed $STATIC_KEYS_RENAMED core function key(s) to the staged path the Android build compiles."
"$LLVM_PROFDATA_BIN" merge --output="$PROFILE_PATH" "$PROFILE_TEXT_PATH"
rm -f "$PROFILE_TEXT_PATH"

cat >"$METADATA_PATH" <<EOF
collector=host-testsuite-pgo
profile_path=$PROFILE_PATH
profile_static_keys_renamed=$STATIC_KEYS_RENAMED
training_workload=$TRAINING_WORKLOAD_ID
training_workload_name=$TRAINING_WORKLOAD_NAME
training_workload_limit=${TRAINING_WORKLOAD_LIMIT:-}
training_workload_entries=$TRAINING_WORKLOAD_ENTRIES_CSV
training_generated_inputs=$TRAINING_GENERATED_INPUTS_CSV
training_workload_source_dir=$TESTSUITE_TESTS_DIR
training_matrix_workload_source=$MATRIX_WORKLOAD_SOURCE
training_input_dir=$TRAINING_INPUTS_DIR
training_runner=$TESTSUITE_RUNNER
training_processes=$TRAINING_PROCESSES
training_list_path=$WORKLOAD_LIST_PATH
training_log_path=$TRAINING_LOG_PATH
training_elapsed_seconds=$TRAINING_ELAPSED_SECONDS
gmp_training_prefix=$INSTRUMENTED_GMP_PREFIX
gmp_training_log_path=$GMP_TRAINING_LOG_PATH
gmp_training_elapsed_seconds=$GMP_TRAINING_ELAPSED_SECONDS
program_fixture_overlay_enabled=$PROGRAM_FIXTURE_OVERLAY_ENABLED
program_fixture_overlay_build_dir=$PROGRAM_FIXTURE_BUILD_DIR
program_fixture_overlay_output_name=$PROGRAM_FIXTURE_OUTPUT_NAME
program_fixture_overlay_program_root=${PROGRAM_FIXTURE_OVERLAY_PROGRAM_ROOT:-}
program_fixture_overlay_program_root_source=${PROGRAM_FIXTURE_OVERLAY_PROGRAM_ROOT_SOURCE:-}
program_fixture_overlay_runtime_cwd=${PROGRAM_FIXTURE_OVERLAY_RUNTIME_CWD:-}
program_fixture_overlay_log_path=$PROGRAM_FIXTURE_LOG_PATH
program_fixture_overlay_elapsed_seconds=${PROGRAM_FIXTURE_OVERLAY_ELAPSED_SECONDS:-}
build_dir=$HOST_BUILD_DIR
build_type=$MESON_BUILD_TYPE
jobs=$JOBS
ndk_root=$NDK_ROOT
ndk_llvm_major=$NDK_LLVM_MAJOR
clang=$CLANG_BIN
llvm_profdata=$LLVM_PROFDATA_BIN
ndk_resource_dir=$NDK_RESOURCE_DIR
resource_dir_shim=$RESOURCE_DIR_SHIM
host_profile_runtime=$HOST_PROFILE_RUNTIME_PATH
instrument_cflags=$INSTRUMENT_CFLAGS
instrument_ldflags=$INSTRUMENT_LDFLAGS
EOF

printf '%s\n' "$PROFILE_PATH"
