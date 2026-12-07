#!/bin/bash
# scripts/android/build_android.sh
#
# The canonical Android debug build, from a checkout that may hold no upstream
# core yet to android/app/build/outputs/apk/debug/app-debug.apk.
#
# It resolves one upstream commit through scripts/upstream-sync/upstream.sh and
# hydrates it when the root inputs are missing, builds build.sim, stages the
# native inputs into android/.staged-native/cpp, and runs Gradle through the
# tracked wrapper, every stage from that one commit. What it holds to:
#
#   * --android-only skips this script's resolve, hydration, ninja sim, and
#     clean, and builds only while android/.staged-native/cpp/
#     STAGED-INPUTS.properties still matches the canonical sources, the
#     generated outputs, the mini-gmp fallback, and the fonts; a stale staged
#     tree is refused. Gradle's prepareStagedNativeInputs still runs Meson and
#     re-stages before the native build, as in every lane.
#   * A missing Gradle wrapper is a repo-integrity failure, never a reason to
#     run a host gradle.
#   * --doctor reports the host toolchain and the staged tree, and exits
#     before any build step.
#   * A combination of flags it would not honor is refused before anything is
#     resolved: --doctor stands alone, --android-only takes neither the
#     simulator tests nor PGO, and --pgo-profile-only verifies no packaging.
#
#   * R47_RELEASE_CHANNEL=dev builds the dev release APK and bundle, as
#     android-ci does, and R47_RELEASE_CHANNEL=prod the production ones, as
#     android-release.yml does, both unsigned unless signing inputs are set.
#   * --collect-host-pgo collects the host-core profile before Gradle runs and
#     builds with it, so the release library this script packages is the
#     profile-guided one a release ships, and the script fails unless the
#     release compile database records that profile. A build given
#     R47_PGO_PROFILE_PATH instead builds with that file and makes the same
#     check.
#   * --pgo-profile-only stops after the collection, before Gradle: the CI
#     job that collects the profile for both its build and its test job.
#   * A release build fails unless its ART profile holds rules for the app's
#     own classes and ProfileInstaller ships to install it: check_art_profile.py.
#
# Environment, each optional:
#
#   * R47_BUILD_JOBS, else CMAKE_BUILD_PARALLEL_LEVEL, else the host's count:
#     the jobs of every step that runs in parallel.
#   * R47_GRADLE_ARGS: whole Gradle arguments, split on blanks.
#   * R47_PGO_OUTPUT_DIR: where --collect-host-pgo writes the profile, as
#     --host-pgo-output-dir does without implying the collection.
#   * R47_VERIFY_PACKAGING and R47_VERIFY_PACKAGING_DIR: as --verify-packaging
#     and --verify-packaging-dir.
#   * R47_NDK_VERSION: the NDK the build must find; unset, a local build may
#     take the newest one installed. R47_CMAKE_VERSION: the SDK CMake, in place
#     of android/r47-defaults.properties' pin.
#   * R47_XLSXIO_URL, R47_XLSXIO_COMMIT, and R47_XLSXIO_PREFIX: the xlsxio
#     source the build installs and stamps, and the prefix it installs to.
#   * R47_CORE_VERSION: the core commit an --android-only build stamps, in place
#     of the staged tree's.
#   * Each of these sets a Gradle property: R47_COMPILE_SDK r47.compileSdk,
#     R47_VERSION_CODE r47.versionCode, R47_VERSION_NAME r47.versionName,
#     R47_RELEASE_CHANNEL_BUILD_TOKEN r47.releaseChannelBuildToken,
#     R47_SOURCE_REPOSITORY_URL r47.sourceRepositoryUrl, R47_SOURCE_COMMIT
#     r47.sourceCommit, and R47_UPSTREAM_SOURCE_REPOSITORY_URL and
#     R47_UPSTREAM_SOURCE_COMMIT the r47.upstreamSource pair, which otherwise
#     comes from the resolved upstream.
#
# NOT done here: Android lint.
# android/docs/dev/01-build-and-source-layout.md owns each flag; --help lists
# them.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
# shellcheck source=scripts/lib/android_abis.sh
source "$SCRIPT_DIR/../lib/android_abis.sh"
ANDROID_PROJECT_DIR="$PROJECT_ROOT/android"
SCRIPTS_DIR="$PROJECT_ROOT/scripts"
ANDROID_SCRIPTS_DIR="$SCRIPTS_DIR/android"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
DEFAULTS_FILE="$ANDROID_PROJECT_DIR/r47-defaults.properties"
STAGED_INPUTS_FILE="$STAGED_CPP_DIR/STAGED-INPUTS.properties"
MINI_GMP_FALLBACK_DIR="$ANDROID_PROJECT_DIR/compat/mini-gmp-fallback"
mapfile -t FONT_ASSET_FILES < <(r47_font_asset_files)
mapfile -t APP_MODULE_CORE_PATHS < <(r47_app_module_core_paths | sed "s|^|$PROJECT_ROOT/|")

# full, android-only, doctor, or pgo-profile-only; parse_args sets it.
MODE=full
RUN_SIM_TESTS=false
VERIFY_PACKAGING=false
VERIFY_PACKAGING_DIR=""
COLLECT_HOST_PGO=false
HOST_PGO_OUTPUT_DIR="${R47_PGO_OUTPUT_DIR-}"
DEFAULT_HOST_PGO_OUTPUT_DIR="$ANDROID_PROJECT_DIR/build/host-pgo"
COLLECTED_HOST_PGO_PROFILE_PATH=""

usage() {
    cat <<'EOF'
Usage: ./scripts/android/build_android.sh [--android-only] [--doctor] [--run-sim-tests] [--collect-host-pgo] [--pgo-profile-only] [--host-pgo-output-dir <dir>] [--verify-packaging] [--verify-packaging-dir <dir>]

Modes:
    --android-only         Skip this script's native steps; refuse stale staged inputs, then run Gradle.
    --doctor               Report the JDK, SDK, NDK, CMake, host tools and libraries, xlsxio,
                           upstream lock, and staged inputs; exit 1 on what the build cannot provide.
    --run-sim-tests        Run the simulator/native Meson test suite from the Android full-build path.
    --collect-host-pgo     Collect a host-core PGO profile, then build the app with it.
    --pgo-profile-only     Stage and collect the profile, then stop before Gradle.

Options:
    --host-pgo-output-dir <dir>   Write the collected profile to <dir>; implies --collect-host-pgo.
    --verify-packaging            Write the packaging evidence CI publishes for an APK.
    --verify-packaging-dir <dir>  Write that evidence to <dir>; implies --verify-packaging.
EOF
}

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

load_android_defaults() {
    [ -f "$DEFAULTS_FILE" ] || fail "Missing Android defaults file at $DEFAULTS_FILE"

    # shellcheck disable=SC1090
    . "$DEFAULTS_FILE"
}

find_present_app_module_core_paths() {
    local path=""

    for path in "${APP_MODULE_CORE_PATHS[@]}"; do
        if [ -e "$path" ]; then
            printf '%s\n' "$path"
        fi
    done
}

ensure_app_module_core_paths_absent() {
    local present_paths=""

    present_paths=$(find_present_app_module_core_paths)
    if [ -n "$present_paths" ]; then
        echo "ERROR: app-module copies of the core or its staging metadata are present:" >&2
        printf '%s\n' "$present_paths" >&2
        fail "These app-module paths must stay absent. Use $STAGED_CPP_DIR for staged Android inputs, $ANDROID_PROJECT_DIR/app/src/main/cpp/r47zen for Android-owned glue, and $MINI_GMP_FALLBACK_DIR for the tracked Android mini-gmp staging source."
    fi
}

font_source_dir_has_required_fonts() {
    local candidate_dir="$1"
    local font_file=""

    [ -d "$candidate_dir" ] || return 1

    for font_file in "${FONT_ASSET_FILES[@]}"; do
        [ -f "$candidate_dir/$font_file" ] || return 1
    done

    return 0
}

resolve_font_source_dir() {
    local candidate_dir="$PROJECT_ROOT/res/fonts"

    if font_source_dir_has_required_fonts "$candidate_dir"; then
        printf '%s\n' "$candidate_dir"
        return 0
    fi

    return 1
}

upstream_sim_inputs_are_hydrated() {
    [ -d "$PROJECT_ROOT/src/c47" ] || return 1
    [ -f "$PROJECT_ROOT/src/c47/meson.build" ] || return 1
    [ -f "$PROJECT_ROOT/meson.build" ] || return 1
    [ -f "$PROJECT_ROOT/meson_options.txt" ] || return 1
    [ -f "$PROJECT_ROOT/dep/meson.build" ] || return 1
    [ -d "$PROJECT_ROOT/dep/decNumberICU" ] || return 1
    [ -f "$PROJECT_ROOT/dep/decNumberICU/ICU-license.html" ] || return 1
    resolve_font_source_dir >/dev/null 2>&1
}

# Read the arguments into MODE and the options beside it, and refuse a
# combination the build would not honor before anything is resolved: --doctor
# builds nothing, so it stands alone; --android-only skips the native steps
# that the simulator tests and the PGO collection run in; --pgo-profile-only
# builds no APK to verify.
parse_args() {
    local argc="$#" android_only=false doctor=false pgo_profile_only=false

    while [ "$#" -gt 0 ]; do
        case "$1" in
            --android-only)
                android_only=true
                shift
                ;;
            --doctor)
                doctor=true
                shift
                ;;
            --run-sim-tests)
                RUN_SIM_TESTS=true
                shift
                ;;
            --pgo-profile-only)
                pgo_profile_only=true
                COLLECT_HOST_PGO=true
                shift
                ;;
            --collect-host-pgo)
                COLLECT_HOST_PGO=true
                shift
                ;;
            --host-pgo-output-dir)
                COLLECT_HOST_PGO=true
                [ "$#" -ge 2 ] || fail "Missing value for --host-pgo-output-dir"
                HOST_PGO_OUTPUT_DIR="$2"
                shift 2
                ;;
            --verify-packaging)
                VERIFY_PACKAGING=true
                shift
                ;;
            --verify-packaging-dir)
                VERIFY_PACKAGING=true
                [ "$#" -ge 2 ] || fail "Missing value for --verify-packaging-dir"
                VERIFY_PACKAGING_DIR="$2"
                shift 2
                ;;
            --help | -h)
                usage
                exit 0
                ;;
            *)
                echo "Unknown argument: $1" >&2
                usage >&2
                exit 1
                ;;
        esac
    done

    if [ "$doctor" = true ]; then
        [ "$argc" -eq 1 ] || fail "--doctor reports on the host and builds nothing; run it alone."
        MODE=doctor
    elif [ "$android_only" = true ]; then
        [ "$RUN_SIM_TESTS" = false ] ||
            fail "--run-sim-tests requires the full Android build path. Run without --android-only."
        [ "$COLLECT_HOST_PGO" = false ] ||
            fail "--collect-host-pgo and --pgo-profile-only require the full Android build path. Run without --android-only."
        MODE=android-only
    elif [ "$pgo_profile_only" = true ]; then
        if [ "$VERIFY_PACKAGING" = true ] || is_truthy "${R47_VERIFY_PACKAGING-}"; then
            fail "--pgo-profile-only builds no APK, so it has no packaging to verify."
        fi
        MODE=pgo-profile-only
    fi
}

# main's ERR trap calls it.
# shellcheck disable=SC2329
on_error() {
    local exit_code="$?"
    local line_no="${1:-${BASH_LINENO[0]:-$LINENO}}"

    echo "ERROR: scripts/android/build_android.sh failed with exit code ${exit_code} at line ${line_no} while running: ${BASH_COMMAND}" >&2
    exit "$exit_code"
}

resolve_path() {
    local target="$1"
    local dir

    while [ -L "$target" ]; do
        dir=$(cd -P "$(dirname "$target")" && pwd)
        target=$(readlink "$target")
        case "$target" in
            /*) ;;
            *) target="$dir/$target" ;;
        esac
    done

    dir=$(cd -P "$(dirname "$target")" && pwd)
    printf '%s/%s\n' "$dir" "$(basename "$target")"
}

# Point JAVA_HOME at an installed JDK when it names none, for Gradle's launcher;
# the Gradle toolchain still resolves the pinned build JDK itself.
detect_java_home() {
    local java_bin="" candidate="" jvm=""

    if [ -n "${JAVA_HOME-}" ] && [ ! -d "$JAVA_HOME" ]; then
        unset JAVA_HOME
    fi

    if [ -z "${JAVA_HOME-}" ]; then
        if [ "$(uname -s)" = "Darwin" ] && [ -x /usr/libexec/java_home ]; then
            candidate=$(/usr/libexec/java_home 2>/dev/null || true)
            if [ -d "$candidate" ]; then
                export JAVA_HOME="$candidate"
                echo "Detected JAVA_HOME from /usr/libexec/java_home: $JAVA_HOME"
            fi
        fi
    fi

    if [ -z "${JAVA_HOME-}" ]; then
        java_bin=$(command -v java 2>/dev/null || true)
        if [ -n "$java_bin" ]; then
            candidate=$(dirname "$(dirname "$(resolve_path "$java_bin")")")
            if [ -d "$candidate" ]; then
                export JAVA_HOME="$candidate"
                echo "Detected JAVA_HOME from PATH: $JAVA_HOME"
            fi
        fi
    fi

    if [ -z "${JAVA_HOME-}" ] && [ -d /usr/lib/jvm ]; then
        for jvm in /usr/lib/jvm/default-java /usr/lib/jvm/*; do
            if [ -d "$jvm" ] && [ -x "$jvm/bin/java" ]; then
                export JAVA_HOME="$jvm"
                echo "Detected JAVA_HOME from /usr/lib/jvm: $JAVA_HOME"
                break
            fi
        done
    fi

    if [ -n "${JAVA_HOME-}" ]; then
        export PATH="$JAVA_HOME/bin:$PATH"
    else
        echo "WARNING: No local Java installation detected. The Gradle build resolves a Java toolchain pinned to JDK $(read_property_value "$DEFAULTS_FILE" R47_DEFAULT_ANDROID_BUILD_JDK_VERSION) in $DEFAULTS_FILE."
    fi
}

R47_GRADLE_RUNNER_NOTICE_EMITTED=false

ensure_repo_gradle_wrapper() {
    [ -x "$ANDROID_PROJECT_DIR/gradlew" ] ||
        fail "Missing repo Gradle wrapper launcher at $ANDROID_PROJECT_DIR/gradlew. Restore the tracked wrapper files for Gradle $R47_DEFAULT_ANDROID_GRADLE_VERSION instead of using a host gradle command."
}

run_gradle() {
    ensure_repo_gradle_wrapper

    if [ "$R47_GRADLE_RUNNER_NOTICE_EMITTED" = false ]; then
        echo "--- Using repo Gradle wrapper launcher: $ANDROID_PROJECT_DIR/gradlew ---"
        R47_GRADLE_RUNNER_NOTICE_EMITTED=true
    fi

    "$ANDROID_PROJECT_DIR/gradlew" "$@"
}

run_host_pgo_collector() {
    local collector_args=()

    echo "--- Collecting host-core PGO profile ---"

    # Gradle resolves a relative profile path against android/, the collector
    # against the repository root; one absolute path means the same file to both.
    case "$HOST_PGO_OUTPUT_DIR" in
        "" | /*) ;;
        *) HOST_PGO_OUTPUT_DIR="$PROJECT_ROOT/$HOST_PGO_OUTPUT_DIR" ;;
    esac
    if [ -n "$HOST_PGO_OUTPUT_DIR" ]; then
        collector_args+=(--output-dir "$HOST_PGO_OUTPUT_DIR")
        COLLECTED_HOST_PGO_PROFILE_PATH="$HOST_PGO_OUTPUT_DIR/r47-host-core.profdata"
    else
        COLLECTED_HOST_PGO_PROFILE_PATH="$DEFAULT_HOST_PGO_OUTPUT_DIR/r47-host-core.profdata"
    fi

    (
        cd "$PROJECT_ROOT"
        bash "$SCRIPTS_DIR/workload-regressions/collect_host_pgo_profile.sh" "${collector_args[@]}"
    )

    [ -f "$COLLECTED_HOST_PGO_PROFILE_PATH" ] ||
        fail "Host-core PGO collection did not produce $COLLECTED_HOST_PGO_PROFILE_PATH"
}

# Fail unless the release library of every packaged ABI was compiled with the
# profile: CMake applies -fprofile-use only to its Release and RelWithDebInfo
# configs (android/app/src/main/cpp/CMakeLists.txt), and the compile database it
# writes for each ABI is the record of the flags the compiler got. The newest
# database per ABI is this build's: a reconfigure rewrites it, and a build with
# unchanged inputs keeps the one the same flags wrote.
ensure_release_native_used_profile() {
    local profile_path="$1" abi db
    local abis
    abis=$(resolve_packaging_expected_abis "$DEFAULTS_FILE")
    profile_path=$(cd "$(dirname "$profile_path")" && pwd -P)/$(basename "$profile_path")

    for abi in ${abis//,/ }; do
        # shellcheck disable=SC2012 # the paths are Gradle's hash folders, no blanks
        db=$(ls -t "$ANDROID_PROJECT_DIR"/app/.cxx/RelWithDebInfo/*/"$abi"/compile_commands.json 2>/dev/null | head -n 1 || true)
        [ -n "$db" ] || fail "No release compile database for $abi under $ANDROID_PROJECT_DIR/app/.cxx/RelWithDebInfo."
        grep -qF -- "-fprofile-use=$profile_path" "$db" ||
            fail "The $abi release library was not compiled with -fprofile-use=$profile_path ($db)."
        echo "--- The $abi release library was compiled with the PGO profile ---"
    done
}

# R47_BUILD_JOBS, else CMAKE_BUILD_PARALLEL_LEVEL, else the host's count, for
# every step that runs in parallel.
resolve_build_jobs() {
    if ! R47_BUILD_JOBS=$(normalize_job_count "${R47_BUILD_JOBS-}"); then
        if ! R47_BUILD_JOBS=$(normalize_job_count "${CMAKE_BUILD_PARALLEL_LEVEL-}"); then
            R47_BUILD_JOBS=$(detect_job_count)
        fi
    fi

    export R47_BUILD_JOBS
    export CMAKE_BUILD_PARALLEL_LEVEL="$R47_BUILD_JOBS"
}

resolve_upstream_state() {
    local resolved_env=""

    resolved_env=$(bash "$SCRIPTS_DIR/upstream-sync/upstream.sh" resolve --auto --write-lock)
    eval "$resolved_env"

    RESOLVED_UPSTREAM_URL="$R47_RESOLVED_UPSTREAM_URL"
    RESOLVED_UPSTREAM_COMMIT="$R47_RESOLVED_UPSTREAM_COMMIT"
    RESOLVED_UPSTREAM_SHORT_COMMIT=$(printf '%.8s\n' "$RESOLVED_UPSTREAM_COMMIT")
}

# The build stamps RESOLVED_UPSTREAM_COMMIT on what it builds, so the tree must be
# that commit: the sync skips only when the last complete sync wrote it, and
# otherwise writes it, refusing hydrated edits.
ensure_upstream_core_hydrated() {
    bash "$SCRIPTS_DIR/upstream-sync/upstream.sh" sync --if-missing \
        --url "$RESOLVED_UPSTREAM_URL" --commit "$RESOLVED_UPSTREAM_COMMIT"
    bash "$SCRIPTS_DIR/upstream-sync/hydrate_submodules.sh" \
        "$RESOLVED_UPSTREAM_COMMIT" "$RESOLVED_UPSTREAM_URL"

    upstream_sim_inputs_are_hydrated ||
        fail "Incomplete upstream core or shared root build inputs after sync. Run ./scripts/upstream-sync/upstream.sh sync --auto --write-lock before running ./scripts/android/build_android.sh."
}

ensure_xlsxio_toolchain() {
    local xlsxio_prefix="$R47_XLSXIO_PREFIX"

    if command -v xlsxio_xlsx2csv >/dev/null 2>&1; then
        return 0
    fi

    if [ -x "$xlsxio_prefix/bin/xlsxio_xlsx2csv" ]; then
        export PATH="$xlsxio_prefix/bin:$PATH"
        return 0
    fi

    pkg-config --exists minizip 2>/dev/null ||
        fail "Building xlsxio needs minizip, which pkg-config does not find; on Debian or Ubuntu, bash scripts/android/install_linux_build_deps.sh installs it."
    echo "--- Bootstrapping pinned xlsxio toolchain ---"
    bash "$SCRIPT_DIR/build_xlsxio.sh" --url "$R47_XLSXIO_URL" --commit "$R47_XLSXIO_COMMIT" \
        --prefix "$xlsxio_prefix" --jobs "$R47_BUILD_JOBS" --cmake "$R47_CMAKE_BIN" || return 1

    export PATH="$xlsxio_prefix/bin:$PATH"
    command -v xlsxio_xlsx2csv >/dev/null 2>&1
}

resolve_cmake_bin() {
    local candidate=""
    local sdk_root="${ANDROID_SDK_ROOT-}"

    if command -v cmake >/dev/null 2>&1; then
        command -v cmake
        return 0
    fi

    if [ -n "$sdk_root" ]; then
        for candidate in "$sdk_root/cmake/$R47_CMAKE_VERSION/bin/cmake" "$sdk_root"/cmake/*/bin/cmake; do
            if [ -x "$candidate" ]; then
                printf '%s\n' "$candidate"
                return 0
            fi
        done
    fi

    return 1
}

ensure_canonical_font_assets_available() {
    local source_dir=""

    source_dir=$(resolve_font_source_dir) || fail "Missing canonical calculator font assets at $PROJECT_ROOT/res/fonts. Run ./scripts/upstream-sync/upstream.sh sync --auto --write-lock or ./scripts/android/build_android.sh in full mode in a clean worktree before building."
    echo "--- Using canonical calculator fonts from $source_dir ---"
}

write_local_properties() {
    echo "sdk.dir=$ANDROID_SDK_ROOT" >"$ANDROID_PROJECT_DIR/local.properties"
}

compute_current_staged_inputs() {
    local output_path="$1"

    bash "$ANDROID_SCRIPTS_DIR/compute_staged_native_inputs.sh" --output "$output_path"
}

ensure_staged_inputs_current() {
    local current_inputs_file=""
    local current_fingerprint=""
    local staged_fingerprint=""

    [ -f "$STAGED_INPUTS_FILE" ] || fail "Missing staged native input fingerprint at $STAGED_INPUTS_FILE. Run ./scripts/android/build_android.sh without --android-only first."
    [ -f "$STAGED_CPP_DIR/staged_native_sources.cmake" ] || fail "Missing staged native source list under $STAGED_CPP_DIR. Run ./scripts/android/build_android.sh without --android-only first."
    [ -f "$STAGED_CPP_DIR/STAGED-SOURCE-MANIFEST.txt" ] || fail "Missing staged native manifest under $STAGED_CPP_DIR. Run ./scripts/android/build_android.sh without --android-only first."

    current_inputs_file=$(mktemp)
    if ! compute_current_staged_inputs "$current_inputs_file" >/dev/null 2>&1; then
        rm -f "$current_inputs_file"
        fail "Unable to compute current native input fingerprints. Run ./scripts/android/build_android.sh without --android-only to regenerate build.sim outputs and refresh $STAGED_CPP_DIR."
    fi

    staged_fingerprint=$(read_property_value "$STAGED_INPUTS_FILE" R47_STAGED_INPUTS_COMBINED_FINGERPRINT || true)
    current_fingerprint=$(read_property_value "$current_inputs_file" R47_STAGED_INPUTS_COMBINED_FINGERPRINT || true)
    rm -f "$current_inputs_file"

    [ -n "$staged_fingerprint" ] || fail "Staged native fingerprint file at $STAGED_INPUTS_FILE is invalid."
    [ -n "$current_fingerprint" ] || fail "Current native fingerprint computation returned no result."

    if [ "$staged_fingerprint" != "$current_fingerprint" ]; then
        fail "Android build-only staging is stale. Run ./scripts/android/build_android.sh without --android-only to refresh $STAGED_CPP_DIR."
    fi
}

# Load the defaults and resolve the SDK, the NDK, CMake, and the xlsxio pins
# the build uses and the doctor reports on.
resolve_toolchain() {
    load_android_defaults

    # An unresolved SDK still names a path, so --doctor can report it missing.
    ANDROID_SDK_ROOT="$(r47_android_sdk_root)" || ANDROID_SDK_ROOT="$HOME/Android/Sdk"
    export ANDROID_SDK_ROOT

    R47_CMAKE_VERSION=${R47_CMAKE_VERSION:-$R47_DEFAULT_ANDROID_CMAKE_VERSION}

    # --- NDK Version Selection ---
    # A pinned NDK (R47_NDK_VERSION, always set by CI and the release lane) must be
    # present: resolve_android_ndk_version.sh fails rather than silently falling back
    # to a different installed toolchain, which would build a release against an
    # unpinned NDK. Unpinned local builds may still fall back to the newest NDK.
    # The doctor reports a missing NDK on its row instead of stopping here.
    if ! IF_NDK_VERSION="$(bash "$ANDROID_SCRIPTS_DIR/resolve_android_ndk_version.sh")"; then
        [ "$MODE" = doctor ] || fail "Unable to resolve a usable Android NDK (see the message above)."
        IF_NDK_VERSION=""
    fi
    [ -z "$IF_NDK_VERSION" ] || echo "Using NDK version: $IF_NDK_VERSION"
    export ANDROID_NDK_ROOT="$ANDROID_SDK_ROOT/ndk/$IF_NDK_VERSION"

    export ANDROID_HOME="$ANDROID_SDK_ROOT"
    export ANDROID_NDK_HOME="$ANDROID_NDK_ROOT"

    R47_XLSXIO_URL=${R47_XLSXIO_URL:-$R47_DEFAULT_XLSXIO_URL}
    R47_XLSXIO_COMMIT=${R47_XLSXIO_COMMIT:-$R47_DEFAULT_XLSXIO_COMMIT}
    R47_XLSXIO_PREFIX=${R47_XLSXIO_PREFIX:-$HOME/.cache/r47/xlsxio/$R47_XLSXIO_COMMIT}
    if R47_CMAKE_BIN=$(resolve_cmake_bin); then
        R47_CMAKE_BIN_DIR=$(dirname "$R47_CMAKE_BIN")
        export PATH="$R47_CMAKE_BIN_DIR:$PATH"
    else
        R47_CMAKE_BIN=""
    fi
}

# The doctor reads the host against what this script resolved above, as a build
# would use it. It runs on python3, one of the tools it reports: say so first.
run_doctor() {
    command -v python3 >/dev/null 2>&1 ||
        fail "python3 is missing, and the doctor runs on it; on Debian or Ubuntu, bash scripts/android/install_linux_build_deps.sh installs it."
    local font_file="" core_path="" doctor_args=()
    doctor_args=(
        --root "$PROJECT_ROOT"
        --defaults "$DEFAULTS_FILE"
        --jdk "$R47_DEFAULT_ANDROID_BUILD_JDK_VERSION"
        --sdk-root "$ANDROID_SDK_ROOT"
        --compile-sdk "$R47_DEFAULT_ANDROID_COMPILE_SDK"
        --compile-sdk-minor "${R47_DEFAULT_ANDROID_COMPILE_SDK_MINOR:-}"
        --build-tools "$R47_DEFAULT_ANDROID_BUILD_TOOLS_VERSION"
        --ndk "$IF_NDK_VERSION"
        --ndk-pin "${R47_NDK_VERSION:-$R47_DEFAULT_ANDROID_NDK_VERSION}"
        --cmake "$R47_CMAKE_VERSION"
        --xlsxio-url "$R47_XLSXIO_URL"
        --xlsxio-commit "$R47_XLSXIO_COMMIT"
        --xlsxio-prefix "$R47_XLSXIO_PREFIX"
        --staged-inputs "$STAGED_INPUTS_FILE"
    )
    for font_file in "${FONT_ASSET_FILES[@]}"; do doctor_args+=(--font "$font_file"); done
    for core_path in "${APP_MODULE_CORE_PATHS[@]}"; do doctor_args+=(--absent "$core_path"); done
    exec python3 -I "$ANDROID_SCRIPTS_DIR/build_doctor.py" "${doctor_args[@]}"
}

# Check the toolchain, then resolve, hydrate, build build.sim, and stage, or,
# in android-only mode, refuse a stale staged tree.
prepare_native_inputs() {
    [ -n "$R47_CMAKE_BIN" ] || fail "No usable cmake executable found. Install cmake or Android SDK CMake $R47_CMAKE_VERSION."
    ensure_app_module_core_paths_absent

    if [ "$MODE" != android-only ]; then
        resolve_upstream_state
        ensure_upstream_core_hydrated
        if ! ensure_xlsxio_toolchain; then
            echo "ERROR: Failed to provision xlsxio_xlsx2csv."
            exit 1
        fi
    fi

    echo "======================================================="
    echo "R47 Android Builder"
    echo "Mode: $([ "$MODE" = android-only ] && printf 'android-only' || printf 'full')"
    echo "SDK: $ANDROID_SDK_ROOT"
    echo "NDK: $ANDROID_NDK_ROOT"
    echo "Jobs: $R47_BUILD_JOBS"
    echo "Simulator tests: $([ "$RUN_SIM_TESTS" = true ] && printf 'enabled' || printf 'disabled')"
    echo "Host-core PGO collection: $([ "$COLLECT_HOST_PGO" = true ] && printf 'enabled' || printf 'disabled')"
    if [ "$COLLECT_HOST_PGO" = true ]; then
        echo "Host-core PGO output dir: ${HOST_PGO_OUTPUT_DIR:-$DEFAULT_HOST_PGO_OUTPUT_DIR}"
    fi
    echo "======================================================="

    # Track the staged native input fingerprint across the staging step so a full
    # rebuild whose inputs are unchanged can preserve incremental build state.
    PREVIOUS_STAGED_FINGERPRINT=""
    CURRENT_STAGED_FINGERPRINT=""

    if [ "$MODE" = android-only ]; then
        ensure_staged_inputs_current
        COMMIT_HASH=${R47_CORE_VERSION:-$(read_property_value "$STAGED_INPUTS_FILE" R47_STAGED_CORE_VERSION || true)}
        RESOLVED_UPSTREAM_URL=${R47_UPSTREAM_SOURCE_REPOSITORY_URL:-$(read_property_value "$PROJECT_ROOT/upstream.lock" upstream_url || read_property_value "$PROJECT_ROOT/upstream.source" upstream_url || true)}
        RESOLVED_UPSTREAM_COMMIT=${R47_UPSTREAM_SOURCE_COMMIT:-$(read_property_value "$PROJECT_ROOT/upstream.lock" upstream_commit || true)}
        [ -n "$COMMIT_HASH" ] || COMMIT_HASH="unknown"
        # The upstream commit the build stamps comes from the environment or the
        # lock, not from the staged tree, so it can name a commit the tree does not
        # hold: refuse one that does not start with the staged core version.
        if [ "$COMMIT_HASH" != unknown ] && [ -n "$RESOLVED_UPSTREAM_COMMIT" ] &&
            [[ "$RESOLVED_UPSTREAM_COMMIT" != "$COMMIT_HASH"* ]]; then
            fail "The staged tree holds core $COMMIT_HASH, but this build would stamp upstream commit $RESOLVED_UPSTREAM_COMMIT. Run without --android-only to restage, or drop the override."
        fi
        echo "--- Reusing current staged native inputs from $STAGED_CPP_DIR ---"
    else
        COMMIT_HASH="$RESOLVED_UPSTREAM_SHORT_COMMIT"
        echo "--- SwissMicros Core Version (resolved): $COMMIT_HASH ---"

        # Read the fingerprint left by the previous build before staging rewrites it.
        PREVIOUS_STAGED_FINGERPRINT=$(read_property_value "$STAGED_INPUTS_FILE" R47_STAGED_INPUTS_COMBINED_FINGERPRINT 2>/dev/null || true)

        sim_asset_args=(--build-dir "$PROJECT_ROOT/build.sim" --jobs "$R47_BUILD_JOBS")
        if [ "$RUN_SIM_TESTS" = true ]; then
            sim_asset_args+=(--run-tests)
        fi
        bash "$ANDROID_SCRIPTS_DIR/build_sim_assets.sh" "${sim_asset_args[@]}"

        if ! R47_CORE_HASH="$COMMIT_HASH" bash "$ANDROID_SCRIPTS_DIR/stage_native_sources.sh" --cpp-dir "$STAGED_CPP_DIR"; then
            echo "ERROR: Android native staging failed."
            exit 1
        fi

        CURRENT_STAGED_FINGERPRINT=$(read_property_value "$STAGED_INPUTS_FILE" R47_STAGED_INPUTS_COMBINED_FINGERPRINT 2>/dev/null || true)
    fi

    ensure_canonical_font_assets_available
}

# The collector needs only the staged tree: it builds upstream's testSuite with
# the NDK's clang and renames its keys to the staged paths the app compiles.
collect_profile_only() {
    run_host_pgo_collector
    sha256sum "$COLLECTED_HOST_PGO_PROFILE_PATH"
    echo "SUCCESS: PGO profile collected at: $COLLECTED_HOST_PGO_PROFILE_PATH"
}

# Write local.properties, then gather the Gradle properties, the tasks, and the
# artifact names the build channel asks for.
configure_gradle_build() {
    write_local_properties

    cd "$ANDROID_PROJECT_DIR"

    echo "--- Building APK ---"

    # Pass detected NDK/SDK versions as Project Properties to override build.gradle defaults
    GRADLE_PROPS=("-Pr47.ndkVersion=$IF_NDK_VERSION")
    GRADLE_PROPS+=("-Pr47.coreVersion=$COMMIT_HASH")
    # The About line names the core by its release when the core commit is that
    # release's tag, and as a custom build otherwise; read the release from the
    # staged copy, which is what this build compiles.
    UPSTREAM_VERSION_VALUE=$(bash "$ANDROID_SCRIPTS_DIR/read_upstream_version.sh" "$STAGED_CPP_DIR/c47/defines.h" \
        "${RESOLVED_UPSTREAM_URL-}" "${RESOLVED_UPSTREAM_COMMIT-}")
    if [ -n "$UPSTREAM_VERSION_VALUE" ]; then GRADLE_PROPS+=("-Pr47.upstreamVersion=$UPSTREAM_VERSION_VALUE"); fi
    RELEASE_CHANNEL_OVERRIDE=${R47_RELEASE_CHANNEL-}
    RELEASE_CHANNEL_BUILD_TOKEN_OVERRIDE=${R47_RELEASE_CHANNEL_BUILD_TOKEN-}
    COMPILE_SDK_OVERRIDE=${R47_COMPILE_SDK-}
    VERSION_CODE_OVERRIDE=${R47_VERSION_CODE-}
    VERSION_NAME_OVERRIDE=${R47_VERSION_NAME-}
    SOURCE_REPOSITORY_URL_OVERRIDE=${R47_SOURCE_REPOSITORY_URL-}
    SOURCE_COMMIT_OVERRIDE=${R47_SOURCE_COMMIT-}
    PGO_PROFILE_PATH_OVERRIDE=${R47_PGO_PROFILE_PATH-}
    UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE=${R47_UPSTREAM_SOURCE_REPOSITORY_URL-}
    UPSTREAM_SOURCE_COMMIT_OVERRIDE=${R47_UPSTREAM_SOURCE_COMMIT-}
    XLSXIO_SOURCE_REPOSITORY_URL_VALUE=${R47_XLSXIO_URL-}
    XLSXIO_SOURCE_COMMIT_VALUE=${R47_XLSXIO_COMMIT-}

    case "$RELEASE_CHANNEL_OVERRIDE" in
        "" | dev | prod) ;;
        *) fail "R47_RELEASE_CHANNEL must be dev or prod, not $RELEASE_CHANNEL_OVERRIDE." ;;
    esac

    if [ -z "$UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE" ]; then
        UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE="$RESOLVED_UPSTREAM_URL"
    fi
    if [ -z "$UPSTREAM_SOURCE_COMMIT_OVERRIDE" ]; then
        UPSTREAM_SOURCE_COMMIT_OVERRIDE="$RESOLVED_UPSTREAM_COMMIT"
    fi

    if [ -n "$COMPILE_SDK_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.compileSdk=$COMPILE_SDK_OVERRIDE"); fi
    if [ -n "$VERSION_CODE_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.versionCode=$VERSION_CODE_OVERRIDE"); fi
    if [ -n "$VERSION_NAME_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.versionName=$VERSION_NAME_OVERRIDE"); fi
    if [ -n "$RELEASE_CHANNEL_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.releaseChannel=$RELEASE_CHANNEL_OVERRIDE"); fi
    if [ -n "$RELEASE_CHANNEL_BUILD_TOKEN_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.releaseChannelBuildToken=$RELEASE_CHANNEL_BUILD_TOKEN_OVERRIDE"); fi
    if [ -n "$SOURCE_REPOSITORY_URL_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.sourceRepositoryUrl=$SOURCE_REPOSITORY_URL_OVERRIDE"); fi
    if [ -n "$SOURCE_COMMIT_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.sourceCommit=$SOURCE_COMMIT_OVERRIDE"); fi
    # A collected profile replaces R47_PGO_PROFILE_PATH; the build adds it below.
    if [ -n "$PGO_PROFILE_PATH_OVERRIDE" ] && [ "$COLLECT_HOST_PGO" = false ]; then GRADLE_PROPS+=("-Pr47.pgoProfilePath=$PGO_PROFILE_PATH_OVERRIDE"); fi
    if [ -n "$UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.upstreamSourceRepositoryUrl=$UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE"); fi
    if [ -n "$UPSTREAM_SOURCE_COMMIT_OVERRIDE" ]; then GRADLE_PROPS+=("-Pr47.upstreamSourceCommit=$UPSTREAM_SOURCE_COMMIT_OVERRIDE"); fi
    if [ -n "$XLSXIO_SOURCE_REPOSITORY_URL_VALUE" ]; then GRADLE_PROPS+=("-Pr47.xlsxioSourceRepositoryUrl=$XLSXIO_SOURCE_REPOSITORY_URL_VALUE"); fi
    if [ -n "$XLSXIO_SOURCE_COMMIT_VALUE" ]; then GRADLE_PROPS+=("-Pr47.xlsxioSourceCommit=$XLSXIO_SOURCE_COMMIT_VALUE"); fi
    # R47_GRADLE_ARGS holds whole Gradle arguments separated by blanks; split it here,
    # once, so every other argument stays one word whatever it holds.
    read -r -a GRADLE_EXTRA_ARGS <<<"${R47_GRADLE_ARGS-}"

    if [ -z "$SOURCE_REPOSITORY_URL_OVERRIDE" ]; then
        SOURCE_REPOSITORY_URL_OVERRIDE=$(git -C "$PROJECT_ROOT" config --get remote.origin.url 2>/dev/null || true)
    fi
    if [ -z "$SOURCE_COMMIT_OVERRIDE" ]; then
        SOURCE_COMMIT_OVERRIDE=$(git -C "$PROJECT_ROOT" rev-parse HEAD 2>/dev/null || true)
    fi
    artifact_metadata_args=(
        --upstream-commit "${UPSTREAM_SOURCE_COMMIT_OVERRIDE:-}"
        --android-commit "${SOURCE_COMMIT_OVERRIDE:-}"
    )
    if [ "$RELEASE_CHANNEL_OVERRIDE" = "dev" ]; then
        # The same <version>-<token> Gradle builds: the token is the CI run, or the
        # core commit when none is given, normalized as android/app/build.gradle does.
        DEV_VERSION_TOKEN=$(printf '%s' "${RELEASE_CHANNEL_BUILD_TOKEN_OVERRIDE:-${COMMIT_HASH:-unknown}}" | sed 's/[^0-9A-Za-z.-]/-/g')
        artifact_metadata_args+=(--version "${VERSION_NAME_OVERRIDE:-$R47_DEFAULT_ANDROID_VERSION_NAME}-${DEV_VERSION_TOKEN}")
    elif [ "$RELEASE_CHANNEL_OVERRIDE" = "prod" ]; then
        artifact_metadata_args+=(--version "${VERSION_NAME_OVERRIDE:-$R47_DEFAULT_ANDROID_VERSION_NAME}")
    fi
    eval "$(bash "$ANDROID_SCRIPTS_DIR/resolve_android_artifact_metadata.sh" "${artifact_metadata_args[@]}")"
    COMPILE_SDK_VALUE=${COMPILE_SDK_OVERRIDE:-$R47_DEFAULT_ANDROID_COMPILE_SDK}
    BUILD_TASKS=(assembleDebug)
    APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
    BUNDLE_PATH=""
    PACKAGED_APK_NAME="$R47_ANDROID_DEBUG_APK_NAME"
    PACKAGING_VARIANT="debug"
    PACKAGING_SIGNING_MODE="debug"

    if [ -n "$RELEASE_CHANNEL_OVERRIDE" ]; then
        # Both channels build the APK and the bundle Play takes from one Gradle run,
        # so a dev build exercises the bundle a release uploads.
        BUILD_TASKS=(assembleRelease bundleRelease)
        # Resolved after the build from output-metadata.json: AGP writes
        # app-release.apk when the signing inputs are complete and
        # app-release-unsigned.apk when they are absent, which is how CI builds it.
        APK_PATH=""
        BUNDLE_PATH="app/build/outputs/bundle/release/app-release.aab"
        PACKAGED_APK_NAME="$R47_ANDROID_DEV_APK_NAME"
        if [ "$RELEASE_CHANNEL_OVERRIDE" = "prod" ]; then PACKAGED_APK_NAME="$R47_ANDROID_RELEASE_APK_NAME"; fi
        PACKAGING_VARIANT="release"
        # A shipped APK is not an instrumentation target, so keep the androidTest
        # program-load bridge out of its library.
        GRADLE_PROPS+=("-Pr47.includeProgramLoadTestBridge=false")
    fi
}

# Clean unless the staged inputs are unchanged, collect the profile when asked,
# run Gradle, and find the APK and bundle it wrote.
run_gradle_build() {
    if [ "$MODE" != android-only ]; then
        # A full build re-stages the native tree and normally cleans to force a CMake
        # reconfigure and discard stale outputs. When the staged input fingerprint is
        # unchanged from the previous build and a prior native build dir exists, the
        # source list and contents are identical, so skip the clean to preserve
        # incremental build state. Fresh checkouts (CI, release) have no prior
        # fingerprint or app/.cxx and always take the clean path.
        if [ -n "$PREVIOUS_STAGED_FINGERPRINT" ] &&
            [ "$PREVIOUS_STAGED_FINGERPRINT" = "$CURRENT_STAGED_FINGERPRINT" ] &&
            [ -d app/.cxx ]; then
            echo "--- Staged native inputs unchanged; preserving incremental build state ---"
        else
            rm -rf app/.cxx
            run_gradle clean "${GRADLE_EXTRA_ARGS[@]}"
        fi
    fi
    # Collect after the clean, which removes android/build and with it the default
    # output folder, and before Gradle, so the library this run packages is the
    # profile-guided one, not a second build beside it.
    PGO_PROFILE_FOR_BUILD=""
    if [ "$COLLECT_HOST_PGO" = true ]; then
        run_host_pgo_collector
        if [ -n "$PGO_PROFILE_PATH_OVERRIDE" ]; then
            echo "--- Ignoring R47_PGO_PROFILE_PATH: this build uses the profile it collected ---"
        fi
        PGO_PROFILE_FOR_BUILD="$COLLECTED_HOST_PGO_PROFILE_PATH"
        GRADLE_PROPS+=("-Pr47.pgoProfilePath=$PGO_PROFILE_FOR_BUILD")
    elif [ -n "$PGO_PROFILE_PATH_OVERRIDE" ]; then
        PGO_PROFILE_FOR_BUILD="$PGO_PROFILE_PATH_OVERRIDE"
    fi
    if [ -n "$PGO_PROFILE_FOR_BUILD" ]; then
        echo "--- Building with PGO profile $PGO_PROFILE_FOR_BUILD ---"
        sha256sum "$PGO_PROFILE_FOR_BUILD"
    fi

    run_gradle --max-workers "$R47_BUILD_JOBS" "${BUILD_TASKS[@]}" "${GRADLE_EXTRA_ARGS[@]}" "${GRADLE_PROPS[@]}"
    ensure_app_module_core_paths_absent

    if [ -n "$RELEASE_CHANNEL_OVERRIDE" ]; then
        # Read the file this build wrote rather than guessing its name: a stale
        # app-release.apk from an earlier signed build can sit beside a fresh
        # app-release-unsigned.apk.
        RELEASE_APK_METADATA="app/build/outputs/apk/release/output-metadata.json"
        [ -f "$RELEASE_APK_METADATA" ] || fail "Missing $ANDROID_PROJECT_DIR/$RELEASE_APK_METADATA after assembleRelease."
        RELEASE_APK_FILE=$(sed -n 's/.*"outputFile": *"\([^"]*\)".*/\1/p' "$RELEASE_APK_METADATA" | head -n 1)
        [ -n "$RELEASE_APK_FILE" ] || fail "$RELEASE_APK_METADATA names no outputFile."
        APK_PATH="app/build/outputs/apk/release/$RELEASE_APK_FILE"
        case "$RELEASE_APK_FILE" in
            *-unsigned.apk) PACKAGING_SIGNING_MODE="unsigned" ;;
            *) PACKAGING_SIGNING_MODE="$([ "$RELEASE_CHANNEL_OVERRIDE" = prod ] && printf release || printf prerelease)" ;;
        esac
        [ -f "$BUNDLE_PATH" ] || fail "Missing $ANDROID_PROJECT_DIR/$BUNDLE_PATH after bundleRelease."
        echo "SUCCESS: bundle created at: $ANDROID_PROJECT_DIR/$BUNDLE_PATH"
        python3 -I "$ANDROID_SCRIPTS_DIR/check_art_profile.py" \
            --build-dir "$ANDROID_PROJECT_DIR/app/build" \
            --package "$R47_DEFAULT_ANDROID_APPLICATION_ID" ||
            fail "The release build's ART profile does not cover the app's own code (see above)."
        if [ -n "$PGO_PROFILE_FOR_BUILD" ]; then
            ensure_release_native_used_profile "$PGO_PROFILE_FOR_BUILD"
        fi
    fi

    if [ -f "$APK_PATH" ]; then
        echo "SUCCESS: APK created at: $ANDROID_PROJECT_DIR/$APK_PATH"
    else
        echo "ERROR: APK build failed."
        exit 1
    fi
}

# Write the packaging evidence CI publishes, when asked.
write_packaging_evidence() {
    if [ "$VERIFY_PACKAGING" = true ] || is_truthy "${R47_VERIFY_PACKAGING-}"; then
        PACKAGING_OUTPUT_DIR=${VERIFY_PACKAGING_DIR:-${R47_VERIFY_PACKAGING_DIR:-$ANDROID_PROJECT_DIR/build/outputs/packaging/$PACKAGING_VARIANT}}
        PACKAGING_EXPECTED_ABIS=$(resolve_packaging_expected_abis "$DEFAULTS_FILE")
        bash "$ANDROID_SCRIPTS_DIR/collect_packaging_evidence.sh" \
            --variant "$PACKAGING_VARIANT" \
            --apk "$ANDROID_PROJECT_DIR/$APK_PATH" \
            --output-dir "$PACKAGING_OUTPUT_DIR" \
            --artifact-name "$PACKAGED_APK_NAME" \
            --expected-abis "$PACKAGING_EXPECTED_ABIS" \
            --android-sdk-root "$ANDROID_SDK_ROOT" \
            --ndk-version "$IF_NDK_VERSION" \
            --compile-sdk "$COMPILE_SDK_VALUE" \
            --cmake-version "$R47_CMAKE_VERSION" \
            --android-source-repository-url "$SOURCE_REPOSITORY_URL_OVERRIDE" \
            --android-source-commit "$SOURCE_COMMIT_OVERRIDE" \
            --upstream-source-repository-url "$UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE" \
            --upstream-source-commit "$UPSTREAM_SOURCE_COMMIT_OVERRIDE" \
            --xlsxio-source-repository-url "$XLSXIO_SOURCE_REPOSITORY_URL_VALUE" \
            --xlsxio-source-commit "$XLSXIO_SOURCE_COMMIT_VALUE" \
            --host-tools "$(bash "$ANDROID_SCRIPTS_DIR/describe_host_tools.sh")" \
            --signing-mode "$PACKAGING_SIGNING_MODE"
    fi
}

main() {
    parse_args "$@"
    trap 'on_error "${BASH_LINENO[0]:-$LINENO}"' ERR
    detect_java_home
    resolve_build_jobs
    resolve_toolchain
    if [ "$MODE" = doctor ]; then
        run_doctor
    fi
    prepare_native_inputs
    if [ "$MODE" = pgo-profile-only ]; then
        collect_profile_only
        return 0
    fi
    configure_gradle_build
    run_gradle_build
    write_packaging_evidence
}

# Bash reads a script while it runs it. Every step is in a function read whole
# before main starts, and bash reads this group whole too, so an edit made to
# the file during a build cannot run after main returns.
{
    main "$@"
    exit
}
