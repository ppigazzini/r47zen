#!/bin/bash

# Run clang-tidy over the Android-owned native glue with the pinned NDK's
# clang-tidy and android/app/src/main/cpp/r47zen/.clang-tidy, and fail on any
# finding. It reads the compile commands of an earlier native build, so run it
# after ./gradlew assembleDebug (or any build of an arm64-v8a variant). That
# build may leave out the program-load test bridge, so the runner replays its
# recorded CMake configure step with the bridge on, which writes a second
# database and builds nothing; each glue file is checked with that database's
# command, and a tracked glue .c no database compiles fails the run. Each tracked
# glue header must also compile alone, with a glue file's flags and
# android_mocks.h forced as the build forces it, so a header names what it needs;
# a seeded header that names JNIEnv without <jni.h> is seen to fail first. The
# build's -Werror=thread-safety is seen to work with this NDK's clang: a seeded
# write to a guarded variable without its mutex must fail it, and the same write
# under the mutex must compile. And .clang-tidy's call-site swap check is seen
# on: a seeded call that passes width and height in each other's places fails.
# The staged upstream core is not checked: upstream owns it.
#
# Needs the Android SDK with the pinned NDK (ANDROID_SDK_ROOT or ANDROID_HOME).

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"

fail() {
    echo "FAIL: $*" >&2
    exit 1
}

sdk_root="$(r47_android_sdk_root)" || fail "no Android SDK resolves."
ndk_version="$(bash "$SCRIPT_DIR/resolve_android_ndk_version.sh")"
clang_tidy="$sdk_root/ndk/$ndk_version/toolchains/llvm/prebuilt/linux-x86_64/bin/clang-tidy"
[ -x "$clang_tidy" ] || fail "no clang-tidy in NDK $ndk_version: $clang_tidy"

cd "$PROJECT_ROOT"
mapfile -t databases < <(find android/app/.cxx -path '*/arm64-v8a/compile_commands.json' 2>/dev/null | sort)
[ "${#databases[@]}" -gt 0 ] || fail "no arm64-v8a compile_commands.json under android/app/.cxx; build the app first."

scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT

# The app build compiles the program-load test bridge only for an
# instrumentation lane, and R47_TEST_BRIDGE also guards code in other glue
# files. AGP records each database's configure command beside it: replay the
# first one's with the bridge on and the outputs in scratch. The defines then
# differ only by the bridge, which only ever adds code, so its database goes
# first and each glue file is checked with the bridge compiled in.
record="$(dirname "${databases[0]}")/metadata_generation_command.txt"
[ -f "$record" ] || fail "no CMake configure record beside ${databases[0]}"
mapfile -t configure < <(sed -E 's/^[[:space:]]+//' "$record" | grep -E '^-' | sed -E \
    -e "s#^-B.*#-B$scratch/bridge#" \
    -e "s#^(-DCMAKE_(LIBRARY|RUNTIME)_OUTPUT_DIRECTORY=).*#\1$scratch/obj#" \
    -e 's#^(-DR47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE=).*#\1ON#')
configure_lines="$(printf '%s\n' "${configure[@]}")"
grep -qx -- '-DR47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE=ON' <<<"$configure_lines" ||
    fail "$record sets no R47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE to replay"
make_program="$(sed -n 's/^-DCMAKE_MAKE_PROGRAM=//p' <<<"$configure_lines")"
cmake="$(dirname "$make_program")/cmake"
[ -x "$cmake" ] || fail "no cmake beside the recorded make program: $cmake"
"$cmake" "${configure[@]}" >"$scratch/configure.log" 2>&1 || {
    tail -20 "$scratch/configure.log" >&2
    fail "the bridge-on configure replay failed"
}
databases=("$scratch/bridge/compile_commands.json" "${databases[@]}")

# One "database-dir<TAB>file" line per glue translation unit.
mapfile -t units < <(
    python3 - "${databases[@]}" <<'PY'
import json, os, sys
seen = {}
for database in sys.argv[1:]:
    for entry in json.load(open(database)):
        source = entry["file"]
        if "/cpp/r47zen/" in source and source not in seen:
            seen[source] = os.path.dirname(database)
for source, directory in sorted(seen.items()):
    print(f"{directory}\t{source}")
PY
)
[ "${#units[@]}" -gt 0 ] || fail "the compile databases list no native glue file."

# A glue file no database compiles is never checked, and the runner would not
# say so: every tracked glue .c must be a unit.
mapfile -t glue_files < <(git ls-files 'android/app/src/main/cpp/r47zen/*.c')
unchecked="$(comm -23 <(printf '%s\n' "${glue_files[@]}" | sort) \
    <(printf '%s\n' "${units[@]}" | cut -f2 | sed "s#^$PROJECT_ROOT/##" | sort))"
[ -z "$unchecked" ] || fail "no compile database compiles these glue files, so clang-tidy would skip them: $unchecked"

log="$scratch/tidy.log"
status=0
for unit in "${units[@]}"; do
    directory="${unit%%$'\t'*}"
    source="${unit#*$'\t'}"
    if ! "$clang_tidy" --quiet -p "$directory" "$source" >>"$log" 2>&1; then
        status=1
    fi
done

if [ "$status" -ne 0 ] || grep -q 'warning:\|error:' "$log"; then
    grep -E 'warning:|error:' "$log" >&2 || true
    fail "clang-tidy reported findings in the native glue."
fi
# Each tracked glue header, compiled alone with the first unit's flags.
mapfile -t glue_headers < <(git ls-files 'android/app/src/main/cpp/r47zen/*.h' |
    grep -v -e '/android_mocks\.h$' -e '/execinfo\.h$')
[ "${#glue_headers[@]}" -gt 0 ] || fail "found no glue header to compile alone."
printf 'bool seeded(JNIEnv *env);\n' >"$scratch/seeded.h"
headers_alone() {
    python3 - "${databases[0]}" "$@" <<'PY'
import json, shlex, subprocess, sys
db = json.load(open(sys.argv[1]))
unit = next(e for e in db if "/cpp/r47zen/" in e["file"])
args = shlex.split(unit["command"])
flags, skip = [], False
for a in args[1:]:
    if skip:
        skip = False
    elif a in ("-o", "-MT", "-MF"):
        skip = True
    elif a not in ("-c", "-MD", unit["file"]):
        flags.append(a)
for header in sys.argv[2:]:
    cmd = [args[0], *flags, "-fsyntax-only", "-x", "c", "-include", header, "/dev/null"]
    done = subprocess.run(cmd, cwd=unit["directory"], capture_output=True, text=True)
    if done.returncode != 0:
        first = next((l for l in done.stderr.splitlines() if "error:" in l), "")
        print(f"{header}: {first}")
PY
}
[ -n "$(headers_alone "$scratch/seeded.h")" ] ||
    fail "the header check passed a seeded header that names JNIEnv without <jni.h>."
not_alone="$(headers_alone "${glue_headers[@]/#/$PROJECT_ROOT/}")"
[ -z "$not_alone" ] || fail "glue headers that do not compile alone: $not_alone"

# The thread-safety analysis, on a seed with and without the lock.
thread_safety_seed() {
    local body="$1"
    printf '#include "r47_thread_safety.h"\nstatic r47_mutex_t seededMutex = R47_MUTEX_INITIALIZER;\nstatic int seededCount R47_GUARDED_BY(seededMutex) = 0;\nvoid r47_seeded_write(void);\nvoid r47_seeded_write(void) { %s }\n' "$body" >"$scratch/seeded_thread.c"
    python3 - "${databases[0]}" "$scratch/seeded_thread.c" <<'PY'
import json, shlex, subprocess, sys
db = json.load(open(sys.argv[1]))
unit = next(e for e in db if "/cpp/r47zen/" in e["file"])
args = shlex.split(unit["command"])
flags, skip = [], False
for a in args[1:]:
    if skip:
        skip = False
    elif a in ("-o", "-MT", "-MF"):
        skip = True
    elif a not in ("-c", "-MD", unit["file"]):
        flags.append(a)
cmd = [args[0], *flags, "-Wthread-safety", "-Werror=thread-safety", "-fsyntax-only", sys.argv[2]]
sys.exit(subprocess.run(cmd, cwd=unit["directory"], capture_output=True).returncode)
PY
}
thread_safety_seed 'seededCount = 1;' &&
    fail "-Werror=thread-safety passed a seeded write to a guarded variable without its mutex."
thread_safety_seed 'r47_lock(&seededMutex); seededCount = 1; r47_unlock(&seededMutex);' ||
    fail "a seeded write under its mutex does not compile; the thread-safety seed is broken."

# readability-suspicious-call-argument, on a seeded call that swaps two arguments.
printf 'void fillRect(int width, int height);\nvoid draw(int width, int height) { fillRect(height, width); }\n' >"$scratch/seeded_swap.c"
# The finding is an error under WarningsAsErrors, so the exit status says nothing.
swapped="$("$clang_tidy" --quiet --config-file="$PROJECT_ROOT/android/app/src/main/cpp/r47zen/.clang-tidy" \
    "$scratch/seeded_swap.c" -- -std=gnu17 2>&1 || true)"
grep -q 'readability-suspicious-call-argument' <<<"$swapped" ||
    fail ".clang-tidy passed a seeded call that swaps width and height."

echo "OK: clang-tidy reports nothing in ${#units[@]} native glue files, ${#glue_headers[@]} glue headers compile alone, -Werror=thread-safety refuses a seeded unguarded write, and a seeded swapped call fails."
