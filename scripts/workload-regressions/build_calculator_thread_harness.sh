#!/bin/bash
# Build and run the calculator thread harness under AddressSanitizer and
# UndefinedBehaviorSanitizer. It runs upstream's main loop on a thread of its own,
# as the app does, and proves what that model promises: a key during a computation
# never re-enters the core, EXIT and R/S stop one, a save waits for rest or a pause
# unless the host has stopped, and OFF saves and keeps the calculator alive.
# Each case in calculator_thread_harness.c's cases[] table says what it holds.
#
# Before it links, the script compiles the glue again with a section per definition
# and runs jni_core_reach.py over it, for the reach and the direction checks
# (android/docs/dev/native-core-and-jni.md#direction), and fails on a definition in
# hal/ that no object refers to but those USED_OUTSIDE_THIS_HARNESS names; each check
# is proven on a seed first. The link wraps the up-calls, the disk calls, the
# waits the cases control, and a poll's key_pop_all, which a case pushes a key just
# ahead of (the --wrap list below), so no JVM is involved, a draw from
# the graph window, which the graph-touch cases record instead of plotting, the save,
# which records the graph window it writes, and a redraw asked for outside screen.c,
# which a case counts.
# UndefinedBehaviorSanitizer does not recover, so undefined behavior in the glue or
# the core fails a case. linux-ci.yml's host-workload-regressions runs the --coverage
# build. It proves nothing about ART, bionic, or arm64.
#
# --coverage builds the same harness with gcov's counters in upstream's key-path files
# and the glue, in a directory of its own, runs every case, and writes coverage.txt
# there: the share of lines the cases run in each. Its numbers fail nothing, since an
# upstream commit alone moves them; a gcc without its own gcov (GCOV overrides the
# name) fails before the build.
set -Eeuo pipefail

COVERAGE=false
if [ "${1:-}" = "--coverage" ]; then
    COVERAGE=true
elif [ "$#" -gt 0 ]; then
    echo "usage: $0 [--coverage]" >&2
    exit 2
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
TRACKED_CPP_DIR="$PROJECT_ROOT/android/app/src/main/cpp"
BUILD_DIR="$PROJECT_ROOT/android/build/calculator-thread-harness"
COVERAGE_FLAGS=()
if [ "$COVERAGE" = true ]; then
    BUILD_DIR="$BUILD_DIR-coverage"
    # -u: link gcov's dump on purpose; the harness calls it before each case's _exit.
    COVERAGE_FLAGS=(--coverage -Xlinker -u -Xlinker __gcov_dump)
fi
CC_BIN="${CC:-cc}"
GCOV_BIN="${GCOV:-gcov}"

# gcov reads only the counters of the gcc that wrote them; check before building.
if [ "$COVERAGE" = true ]; then
    compiler_version="$("$CC_BIN" -dumpfullversion 2>/dev/null || true)"
    gcov_version="$({ "$GCOV_BIN" --version 2>/dev/null || true; } | sed -n '1s/.* \([0-9][0-9.]*\)$/\1/p')"
    [ -n "$compiler_version" ] && [ "$compiler_version" = "$gcov_version" ] || {
        echo "ERROR: --coverage needs gcc and its own gcov (GCOV overrides it); $CC_BIN is ${compiler_version:-not gcc}, $GCOV_BIN ${gcov_version:-missing or unreadable}." >&2
        exit 1
    }
fi
mkdir -p "$BUILD_DIR"

JDK_HOME="$(resolve_jdk_home)"

# The app's compile flags and C files, read from its CMakeLists.txt, and GMP.
gmp_prefix="$(r47_host_gmp "$CC_BIN")"
host_flags="$(r47_host_core_flags "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR" "$JDK_HOME" "$gmp_prefix")"
mapfile -t CORE_FLAGS <<<"$host_flags"
host_sources="$(r47_host_core_sources "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR")"
mapfile -t CORE_SOURCES <<<"$host_sources"
# The glue alone, for the reach and direction checks below.
glue_list="$(r47_glue_sources "$TRACKED_CPP_DIR")"
mapfile -t ANDROID_BRIDGE_SOURCES <<<"$glue_list"

# The device lanes run a release build, NDEBUG, with the program-load test bridge: the
# calculator thread check must stay in that build and leave only the one users get.
thread_check_kept() {
    local expanded
    expanded="$(printf '#include "host_services.h"\nR47_CALCULATOR_THREAD_ONLY();\n' |
        "$CC_BIN" -E -P "$@" -I"$TRACKED_CPP_DIR/r47zen" -x c -)"
    grep -q r47_assert_calculator_thread <<<"$expanded"
}
thread_check_kept -DNDEBUG -DR47_TEST_BRIDGE || {
    echo "ERROR: the release build the device lanes run compiles the calculator thread check out." >&2
    exit 1
}
if thread_check_kept -DNDEBUG; then
    echo "ERROR: the release build users get keeps the calculator thread check." >&2
    exit 1
fi

# Every entry that checks its thread is called off it by the harness case that proves the
# check, but the static ones, which a checked entry reaches.
checked_entries="$(grep -rn -B3 'R47_CALCULATOR_THREAD_ONLY();' "$TRACKED_CPP_DIR/r47zen" --include='*.c' |
    sed -nE 's/^[^ ]+-[0-9]+-([a-z_]+[ *]+)+([A-Za-z_0-9]+)\(.*\) \{$/\2/p' | LC_ALL=C sort -u)"
checked_static="$(grep -rn -B3 'R47_CALCULATOR_THREAD_ONLY();' "$TRACKED_CPP_DIR/r47zen" --include='*.c' |
    sed -nE 's/^[^ ]+-[0-9]+-static ([a-z_]+[ *]+)+([A-Za-z_0-9]+)\(.*\) \{$/\2/p' | LC_ALL=C sort -u)"
[ -n "$checked_entries" ] || {
    echo "ERROR: found no entry that checks its thread." >&2
    exit 1
}
for entry in $checked_entries; do
    grep -qx "$entry" <<<"$checked_static" && continue
    grep -q "{\"$entry\", " "$SCRIPT_DIR/calculator_thread_harness.c" || {
        echo "ERROR: $entry checks its thread, and no harness case calls it off that thread." >&2
        exit 1
    }
done

COMPILE_FLAGS=(
    "${CORE_FLAGS[@]}" -O1 -g -pthread
    "-fsanitize=address,undefined" -fno-sanitize=alignment -fno-sanitize-recover=undefined
    -fno-omit-frame-pointer -w
    -DHOST_TOOL_BUILD
)

OBJECT_DIR="$BUILD_DIR/objects"
rm -rf "$OBJECT_DIR"
mkdir -p "$OBJECT_DIR"
printf '"%s"\n' "${COMPILE_FLAGS[@]}" >"$BUILD_DIR/compile.rsp"

# A coverage build counts only the files the report reads, so the rest of the core,
# where the long computations run, keeps its speed.
compile_unit() {
    local counters=""
    case "$1" in
        */c47/keyboard.c | */c47/bufferize.c | */c47/ui/tam.c | */c47/c47Extensions/keyboardTweak.c | "$TRACKED_CPP_DIR"/r47zen/*.c)
            counters="$COVERAGE_FLAG"
            ;;
    esac
    # shellcheck disable=SC2086 # empty, or the one coverage flag
    "$CC_BIN" "@$BUILD_DIR/compile.rsp" $counters -c "$1" -o "$OBJECT_DIR/$(printf '%s' "$1" | tr '/' '_').o"
}
COVERAGE_FLAG=""
[ "$COVERAGE" = false ] || COVERAGE_FLAG="--coverage"
export CC_BIN BUILD_DIR OBJECT_DIR COVERAGE_FLAG TRACKED_CPP_DIR
export -f compile_unit
printf '%s\0' \
    "$SCRIPT_DIR/calculator_thread_harness.c" \
    "${CORE_SOURCES[@]}" |
    xargs -0 -n 1 -P "$(nproc)" bash -c 'compile_unit "$0"'

# A definition in hal/ that nothing refers to reads as a live seam with upstream.
# Prints each one. The arguments are the HAL's objects, then --, then every object.
# A __wrap_ definition is referred to by the link, which renames the wrapped calls.
unreferenced_hal_definitions() {
    local hal_objects=()
    while [ "$1" != "--" ]; do
        hal_objects+=("$1")
        shift
    done
    shift
    comm -23 \
        <(nm -g --defined-only "${hal_objects[@]}" | awk 'NF == 3 { print $3 }' | grep -v '^__odr_asan\|^__wrap_' | LC_ALL=C sort -u) \
        <(nm -u "$@" | awk '$1 == "U" { print $2 }' | LC_ALL=C sort -u)
}

SEED_DIR="$BUILD_DIR/seed"
mkdir -p "$SEED_DIR"
echo 'void aDefinitionNothingCalls(void) {}' >"$SEED_DIR/seed.c"
"$CC_BIN" -c "$SEED_DIR/seed.c" -o "$SEED_DIR/seed.o"
[ "$(unreferenced_hal_definitions "$SEED_DIR/seed.o" -- "$SEED_DIR/seed.o")" = "aDefinitionNothingCalls" ] || {
    echo "ERROR: the unreferenced HAL definition check did not see its seed." >&2
    exit 1
}

# Each of these has its caller in a build this harness does not link: the program-load
# test bridge for the display buffer and its lock, and the workload harness for the counter,
# for handing the core to its worker thread, and for the copy of the run it watches.
USED_OUTSIDE_THIS_HARNESS='packedDisplayBuffer
packedDisplayMutex
r47_keys_claim_calculator_thread
r47_keys_set_poll_hook
r47_reset_host_lcd_refresh_count'
unreferenced="$(unreferenced_hal_definitions "$OBJECT_DIR"/*_r47zen_hal_*.o -- "$OBJECT_DIR"/*.o)"
unexpected="$(comm -23 <(printf '%s\n' "$unreferenced") <(printf '%s\n' "$USED_OUTSIDE_THIS_HARNESS" | LC_ALL=C sort -u))"
[ -z "$unexpected" ] || {
    echo "ERROR: HAL definitions nothing refers to:" >&2
    echo "$unexpected" >&2
    exit 1
}

# Only the calculator thread runs core code, and a JNI entry runs on its caller's thread,
# so no route from one may name a core symbol. Each glue definition gets its own section,
# so a relocation section names what that definition refers to. The check sees its seed
# first: an entry reaching a core global through a static helper, among the real glue.
core_reach() {
    python3 -I "$SCRIPT_DIR/../r47_contracts/jni_core_reach.py" "$@"
}
REACH_DIR="$BUILD_DIR/reach"
rm -rf "$REACH_DIR"
mkdir -p "$REACH_DIR/glue" "$REACH_DIR/core" "$REACH_DIR/seeded-glue"
REACH_FLAGS=(-fno-sanitize=all -O0 -g0 -ffunction-sections -fdata-sections)
for source in "${ANDROID_BRIDGE_SOURCES[@]}"; do
    "$CC_BIN" "@$BUILD_DIR/compile.rsp" "${REACH_FLAGS[@]}" -c "$source" \
        -o "$REACH_DIR/glue/$(printf '%s' "$source" | tr '/' '_').o"
done
# The core is what the staged tree compiled; an object name is its source path.
find "$OBJECT_DIR" -name '*_.staged-native_cpp_*.o' -exec ln -s {} "$REACH_DIR/core/" \;
cp "$REACH_DIR"/glue/*.o "$REACH_DIR/seeded-glue/"
cat >"$REACH_DIR/seed.c" <<'C'
extern int programRunStop;
static int helper(void) { return programRunStop; }
int Java_seed_entry(void) { return helper(); }
C
"$CC_BIN" "${REACH_FLAGS[@]}" -c "$REACH_DIR/seed.c" -o "$REACH_DIR/seeded-glue/seed.o"
seed_routes="$(core_reach "$REACH_DIR/seeded-glue" "$REACH_DIR/core" || true)"
[ "$seed_routes" = "Java_seed_entry -> helper -> programRunStop" ] || {
    echo "ERROR: the JNI reach check did not see its seed: $seed_routes" >&2
    exit 1
}
if ! routes="$(core_reach "$REACH_DIR/glue" "$REACH_DIR/core")"; then
    echo "ERROR: a JNI entry reaches core code off the calculator thread:" >&2
    echo "$routes" >&2
    exit 1
fi

# The glue's direction: each call from the HAL up into the rest of the glue is a
# line of the ledger, and the check sees two seeds fail first, a call from
# hal/lcd.c into jni_input.c and a ledger line no call has.
LEDGER="$SCRIPT_DIR/../r47_contracts/data/glue_upward_edges.txt"
mkdir -p "$REACH_DIR/seeded-direction"
cp "$REACH_DIR"/glue/*.o "$REACH_DIR/seeded-direction/"
cat >"$REACH_DIR/seed_r47zen_hal_lcd.c" <<'C'
void r47_apply_graph_gesture(float dxNorm, float dyNorm, float scale);
void seeded_lcd_call(void) { r47_apply_graph_gesture(0.0f, 0.0f, 1.0f); }
C
"$CC_BIN" "${REACH_FLAGS[@]}" -c "$REACH_DIR/seed_r47zen_hal_lcd.c" \
    -o "$REACH_DIR/seeded-direction/seed_r47zen_hal_lcd.c.o"
seed_direction="$(core_reach --direction "$REACH_DIR/seeded-direction" "$LEDGER" || true)"
grep -qxF 'not in the ledger: hal/lcd.c:seeded_lcd_call -> jni_input.c:r47_apply_graph_gesture' \
    <<<"$seed_direction" || {
        echo "ERROR: the direction check did not see its seeded call: $seed_direction" >&2
        exit 1
    }
{
    cat "$LEDGER"
    printf 'hal/keys.c:seeded -> host_services.c:seeded\n'
} >"$REACH_DIR/seeded-ledger.txt"
seed_direction="$(core_reach --direction "$REACH_DIR/glue" "$REACH_DIR/seeded-ledger.txt" || true)"
grep -qxF 'in the ledger, not in the code: hal/keys.c:seeded -> host_services.c:seeded' \
    <<<"$seed_direction" || {
        echo "ERROR: the direction check did not see its seeded ledger line: $seed_direction" >&2
        exit 1
    }
if ! direction="$(core_reach --direction "$REACH_DIR/glue" "$LEDGER")"; then
    echo "ERROR: the HAL's upward calls and $LEDGER disagree:" >&2
    echo "$direction" >&2
    exit 1
fi

"$CC_BIN" "${COVERAGE_FLAGS[@]}" -pthread -fsanitize=address,undefined \
    -Wl,--wrap=exit \
    -Wl,--wrap=remove \
    -Wl,--wrap=r47_upcall_play_tone \
    -Wl,--wrap=r47_upcall_tones_clear \
    -Wl,--wrap=r47_upcall_quit \
    -Wl,--wrap=r47_upcall_paste_result \
    -Wl,--wrap=r47_upcall_warning \
    -Wl,--wrap=r47_upcall_display_text \
    -Wl,--wrap=fsync \
    -Wl,--wrap=key_pop_all \
    -Wl,--wrap=fnEqSolvGraph \
    -Wl,--wrap=saveCalc \
    -Wl,--wrap=fwrite \
    -Wl,--wrap=pthread_cond_timedwait \
    -Wl,--wrap=r47_tones_at_rest \
    -Wl,--wrap=refreshLcd \
    -Wl,--wrap=refreshScreen \
    "$OBJECT_DIR"/*.o \
    "$gmp_prefix/lib/libgmp.a" \
    -lm \
    -o "$BUILD_DIR/calculator-thread-harness"

# The fixtures reach the harness through a directory whose name holds a quote and a
# space, so a path the harness put into a shell command would break the run.
FIXTURES_DIR="$BUILD_DIR/fixtures with a ' quote"
rm -rf "$FIXTURES_DIR"
mkdir -p "$FIXTURES_DIR"
cp "$SCRIPT_DIR"/fixtures/*.cfg.gz "$FIXTURES_DIR/"

echo "Built: $BUILD_DIR/calculator-thread-harness"
echo "Running under ASan/UBSan..."
rm -rf "${BUILD_DIR:?}/run"
ASAN_OPTIONS="abort_on_error=1:halt_on_error=1:detect_leaks=0" \
    UBSAN_OPTIONS="print_stacktrace=1:halt_on_error=1" \
    R47_STATE_FIXTURES="$FIXTURES_DIR" \
    "$BUILD_DIR/calculator-thread-harness" "$BUILD_DIR/run" "$PROJECT_ROOT/res/PROGRAMS"

[ "$COVERAGE" = true ] || exit 0

# Lines each file ran, as "<percent> <lines> <path>". An object's name is its source
# path with / as _, so each .gcda names its file.
shopt -s nullglob
counts=("$OBJECT_DIR"/*.gcda)
shopt -u nullglob
[ "${#counts[@]}" -gt 0 ] || {
    echo "ERROR: the cases wrote no gcov counters under $OBJECT_DIR." >&2
    exit 1
}
measured="$(cd "$OBJECT_DIR" && for data in "${counts[@]}"; do "$GCOV_BIN" -n "$data" 2>/dev/null || true; done |
    awk '/^File / { file = substr($2, 2, length($2) - 2) }
         /^Lines executed:/ && file != "" { split($2, a, ":"); sub("%", "", a[2]); print a[2], $4, file; file = "" }')"
[ -n "$measured" ] || {
    echo "ERROR: $GCOV_BIN reported no file under $OBJECT_DIR." >&2
    exit 1
}
report="$BUILD_DIR/coverage.txt"
{
    echo "Upstream's key path, which upstream's suite never presses a key into: percent of lines run, lines"
    awk -v p="$STAGED_CPP_DIR/c47/" 'index($3, p) == 1 && $3 ~ /\.c$/ { $3 = "src/c47/" substr($3, length(p) + 1); print }' <<<"$measured" |
        LC_ALL=C sort -k3
    echo
    echo "Glue (android/app/src/main/cpp/r47zen): percent of lines run, lines"
    awk -v p="$TRACKED_CPP_DIR/r47zen/" 'index($3, p) == 1 && $3 ~ /\.c$/ { $3 = "r47zen/" substr($3, length(p) + 1); print }' <<<"$measured" |
        LC_ALL=C sort -k3
} >"$report"
cat "$report"
