#!/bin/bash
# Prepare the staged native inputs a direct Gradle build compiles, the task
# prepareStagedNativeInputs runs: resolve the upstream commit, hydrate the
# upstream paths the build needs that are missing, refuse a hydrated tree of
# another commit, build build.sim, and stage the native sources. R47_BUILD_JOBS,
# else CMAKE_BUILD_PARALLEL_LEVEL, else the host's count, sets the jobs.
# R47_UPSTREAM_SOURCE_REPOSITORY_URL and R47_UPSTREAM_SOURCE_COMMIT, set
# together, name the upstream in place of the resolve.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
ANDROID_PROJECT_DIR="$PROJECT_ROOT/android"
DEFAULTS_FILE="$ANDROID_PROJECT_DIR/r47-defaults.properties"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
mapfile -t FONT_ASSET_FILES < <(r47_font_asset_files)
SIM_REQUIRED_SUBDIRS=(
    "src/c47"
    "src/ttf2RasterFonts"
    "src/generateConstants"
    "src/generateCatalogs"
    "src/generateTestPgms"
    "src/testSuite"
    "src/c47-gtk"
)
SIM_REQUIRED_SOURCE_DIRS=(
    "src/generated"
)
SIM_REQUIRED_ROOT_FILES=(
    "meson.build"
    "meson_options.txt"
    "dep/meson.build"
    "dep/forcecrc32.c"
    "docs/code/meson.build"
)

RESOLVED_UPSTREAM_URL=""
RESOLVED_UPSTREAM_COMMIT=""
RESOLVED_UPSTREAM_SHORT_COMMIT=""
UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE="${R47_UPSTREAM_SOURCE_REPOSITORY_URL:-}"
UPSTREAM_SOURCE_COMMIT_OVERRIDE="${R47_UPSTREAM_SOURCE_COMMIT:-}"

usage() {
    cat <<'EOF'
Usage:
    scripts/android/prepare_native_build_inputs.sh
EOF
}

fail() {
    echo "ERROR: $*" >&2
    exit 1
}

resolve_job_count() {
    local detected_jobs=""

    if detected_jobs=$(normalize_job_count "${R47_BUILD_JOBS-}"); then
        printf '%s\n' "$detected_jobs"
        return 0
    fi

    if detected_jobs=$(normalize_job_count "${CMAKE_BUILD_PARALLEL_LEVEL-}"); then
        printf '%s\n' "$detected_jobs"
        return 0
    fi

    detected_jobs=$(detect_job_count)
    normalize_job_count "$detected_jobs" || printf '1\n'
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

resolve_upstream_state() {
    local resolved_env=""

    if [[ -n "$UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE" || -n "$UPSTREAM_SOURCE_COMMIT_OVERRIDE" ]]; then
        [[ -n "$UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE" ]] || fail "R47_UPSTREAM_SOURCE_REPOSITORY_URL is required when R47_UPSTREAM_SOURCE_COMMIT is provided"
        [[ -n "$UPSTREAM_SOURCE_COMMIT_OVERRIDE" ]] || fail "R47_UPSTREAM_SOURCE_COMMIT is required when R47_UPSTREAM_SOURCE_REPOSITORY_URL is provided"
        RESOLVED_UPSTREAM_URL="$UPSTREAM_SOURCE_REPOSITORY_URL_OVERRIDE"
        RESOLVED_UPSTREAM_COMMIT="$UPSTREAM_SOURCE_COMMIT_OVERRIDE"
        RESOLVED_UPSTREAM_SHORT_COMMIT=$(printf '%.8s\n' "$RESOLVED_UPSTREAM_COMMIT")
        return
    fi

    resolved_env=$(bash "$PROJECT_ROOT/scripts/upstream-sync/upstream.sh" resolve --auto --write-lock)
    eval "$resolved_env"

    RESOLVED_UPSTREAM_URL="$R47_RESOLVED_UPSTREAM_URL"
    RESOLVED_UPSTREAM_COMMIT="$R47_RESOLVED_UPSTREAM_COMMIT"
    RESOLVED_UPSTREAM_SHORT_COMMIT=$(printf '%.8s\n' "$RESOLVED_UPSTREAM_COMMIT")
}

hydrate_missing_upstream_paths() {
    local need_fonts="false"
    local -a archive_paths=()
    local sim_subdir=""
    local required_dir=""
    local required_file=""

    for sim_subdir in "${SIM_REQUIRED_SUBDIRS[@]}"; do
        if [ ! -d "$PROJECT_ROOT/$sim_subdir" ]; then
            archive_paths+=("$sim_subdir")
            continue
        fi

        if [ ! -f "$PROJECT_ROOT/$sim_subdir/meson.build" ]; then
            archive_paths+=("$sim_subdir/meson.build")
        fi
    done

    for required_dir in "${SIM_REQUIRED_SOURCE_DIRS[@]}"; do
        if [ ! -d "$PROJECT_ROOT/$required_dir" ]; then
            archive_paths+=("$required_dir")
        fi
    done

    for required_file in "${SIM_REQUIRED_ROOT_FILES[@]}"; do
        if [ ! -f "$PROJECT_ROOT/$required_file" ]; then
            archive_paths+=("$required_file")
        fi
    done

    if [ ! -d "$PROJECT_ROOT/dep/decNumberICU" ] || [ ! -f "$PROJECT_ROOT/dep/decNumberICU/ICU-license.html" ]; then
        archive_paths+=("dep/decNumberICU")
    fi

    if ! font_source_dir_has_required_fonts "$PROJECT_ROOT/res/fonts"; then
        need_fonts="true"
        archive_paths+=(res/fonts)
    fi

    if [ "${#archive_paths[@]}" -eq 0 ] && [ "$need_fonts" = "false" ]; then
        return 0
    fi

    # Through the sync, never a partial archive of the missing paths: the sync
    # writes the whole commit and records it, so `upstream.sh hydrated-commit`
    # names the commit the tree holds, and it refuses to overwrite a hydrated
    # file edited since. --if-missing would trust a record this tree no longer
    # matches.
    echo "--- Missing upstream paths for a direct Gradle build (${archive_paths[*]}); syncing $RESOLVED_UPSTREAM_COMMIT ---"
    bash "$PROJECT_ROOT/scripts/upstream-sync/upstream.sh" sync \
        --url "$RESOLVED_UPSTREAM_URL" --commit "$RESOLVED_UPSTREAM_COMMIT"

    for sim_subdir in "${SIM_REQUIRED_SUBDIRS[@]}"; do
        [ -f "$PROJECT_ROOT/$sim_subdir/meson.build" ] || fail "Missing simulator Meson entrypoint at $PROJECT_ROOT/$sim_subdir/meson.build after targeted hydration."
    done
    for required_dir in "${SIM_REQUIRED_SOURCE_DIRS[@]}"; do
        [ -d "$PROJECT_ROOT/$required_dir" ] || fail "Missing required upstream source directory at $PROJECT_ROOT/$required_dir after targeted hydration."
    done
    for required_file in "${SIM_REQUIRED_ROOT_FILES[@]}"; do
        [ -f "$PROJECT_ROOT/$required_file" ] || fail "Missing required upstream build input at $PROJECT_ROOT/$required_file after targeted hydration."
    done
    [ -d "$PROJECT_ROOT/dep/decNumberICU" ] || fail "Missing decNumberICU source tree at $PROJECT_ROOT/dep/decNumberICU after targeted hydration."
    [ -f "$PROJECT_ROOT/dep/decNumberICU/ICU-license.html" ] || fail "Missing decNumberICU notice file at $PROJECT_ROOT/dep/decNumberICU/ICU-license.html after targeted hydration."
    font_source_dir_has_required_fonts "$PROJECT_ROOT/res/fonts" || fail "Missing canonical calculator fonts at $PROJECT_ROOT/res/fonts after targeted hydration."
}

ensure_xlsxio_on_path() {
    local xlsxio_commit=""
    local cache_bin_dir=""

    if command -v xlsxio_xlsx2csv >/dev/null 2>&1; then
        return 0
    fi

    xlsxio_commit=$(r47_default R47_DEFAULT_XLSXIO_COMMIT "$DEFAULTS_FILE")
    cache_bin_dir="$HOME/.cache/r47/xlsxio/$xlsxio_commit/bin"

    if [ -x "$cache_bin_dir/xlsxio_xlsx2csv" ]; then
        export PATH="$cache_bin_dir:$PATH"
    fi
}

prepare_build_sim() {
    local job_count="$1"

    ensure_xlsxio_on_path

    # Only the generated tables are staged; building the simulator too would
    # recompile all of it on every Gradle native build.
    bash "$SCRIPT_DIR/build_sim_assets.sh" --build-dir "$PROJECT_ROOT/build.sim" \
        --jobs "$job_count" --generated-only
}

stage_native_inputs() {
    echo "--- Staging Android native inputs into $STAGED_CPP_DIR ---"
    R47_CORE_HASH="$RESOLVED_UPSTREAM_SHORT_COMMIT" bash "$SCRIPT_DIR/stage_native_sources.sh" --cpp-dir "$STAGED_CPP_DIR"
}

# The staged core is labeled with the resolved commit, so the tree must hold it.
# An override, or a lock moved since the last sync, would otherwise label the
# staged tree, and every APK built from it, with a commit it does not hold. A
# tree no sync recorded is left to the hydration checks above.
require_hydrated_commit() {
    local hydrated
    hydrated="$(bash "$PROJECT_ROOT/scripts/upstream-sync/upstream.sh" hydrated-commit)" ||
        fail "upstream.sh cannot read the hydrated commit."
    [ -z "$hydrated" ] || [ "$hydrated" = "$RESOLVED_UPSTREAM_COMMIT" ] ||
        fail "The hydrated tree holds upstream $hydrated, but this build resolved $RESOLVED_UPSTREAM_COMMIT and would label the staged core with it. Run scripts/upstream-sync/upstream.sh sync, or drop the override."
}

main() {
    local job_count=""

    while [ "$#" -gt 0 ]; do
        case "$1" in
            -h | --help)
                usage
                exit 0
                ;;
            *)
                fail "Unknown option: $1"
                ;;
        esac
    done

    job_count=$(resolve_job_count)
    resolve_upstream_state
    hydrate_missing_upstream_paths
    require_hydrated_commit
    prepare_build_sim "$job_count"
    stage_native_inputs
}

# Sourced by run_upstream_sync_contract.sh, which drives the hydration alone.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    main "$@"
fi
