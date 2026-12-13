#!/bin/bash
# Contract: a host build compiles the core as the app does, from one reading of
# the app's CMakeLists.txt.
#
# The harnesses, the fuzzer, the keypad exporter, the site renderer, and the
# native contract tests take the app's definitions, include directories,
# language flags, and decNumber list from r47_host_core_flags and
# r47_host_core_sources in scripts/lib/common.sh, which read CMakeLists.txt; a
# copy of its own would drift from the language CMake compiles the core in.
# On a fixture:
# 1. the flags are its standard, definitions, -f flags, forced include, and
#    include directories, in order, without a call inside an if(), a generator
#    expression, or R47_SOFTKEY_CAPTURE_REQUIRED, then the include directory
#    of the GMP the caller names; an option the reader does not sort, a
#    variable it has no host value for, a missing block, and no GMP fail;
# 2. the sources are the core's, DEC_SOURCES, the generated tables, and the
#    glue, in that order; a listed file that is missing fails.
# On the tree:
# 3. the app's CMakeLists.txt reads, with its language flags and definitions;
# 4. no tracked build script outside scripts/lib, shell or Python, keeps a copy:
#    none spells -DCALCMODEL= or names three decNumber sources, but
#    run_upstream_suite_android_config.py, which rewrites upstream's own suite
#    commands for the app. A seeded copy is refused first.
#
# Pure host test: no compiler, no staged tree.
set -Eeuo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cpp="$work/cpp"
staged="$work/staged"
mkdir -p "$cpp/r47zen" "$staged/c47" "$staged/decNumberICU" "$staged/generated"

# --- 1. the flags ------------------------------------------------------------
cat >"$cpp/CMakeLists.txt" <<'CMAKE'
set(R47_STAGED_C47_DIR "${R47_STAGED_CPP_DIR}/c47")
set(DEC_SOURCES
    ${R47_STAGED_DECNUMBER_DIR}/decContext.c
    ${R47_STAGED_DECNUMBER_DIR}/decNumber.c
)
set_target_properties(r47zen PROPERTIES
    C_STANDARD 17
    C_EXTENSIONS ON
)
target_compile_definitions(r47zen PRIVATE
    ANDROID_BUILD               # a comment
    ${R47_ANDROID_BITNESS_DEFINE}
    CALCMODEL=USER_R47
    $<$<BOOL:${R47_INCLUDE_PROGRAM_LOAD_TEST_BRIDGE}>:R47_TEST_BRIDGE>
)
target_compile_options(r47zen PRIVATE
    "SHELL:-include ${CMAKE_CURRENT_SOURCE_DIR}/r47zen/android_mocks.h"
)
target_compile_definitions(r47zen PRIVATE R47_SOFTKEY_CAPTURE_REQUIRED)
target_compile_options(r47zen PRIVATE -fsigned-char -fno-strict-aliasing)
target_include_directories(r47zen PRIVATE
    r47zen/stubs
    ${R47_STAGED_C47_DIR}
)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_compile_options(r47zen PRIVATE "-mbranch-protection=standard")
    target_compile_definitions(r47zen PRIVATE ONLY_ARM64)
endif()
CMAKE
expected="-std=gnu17
-D_GNU_SOURCE
-D_DEFAULT_SOURCE
-DANDROID_BUILD
-DOS64BIT
-DCALCMODEL=USER_R47
-include
$cpp/r47zen/android_mocks.h
-fsigned-char
-fno-strict-aliasing
-I/jdk/include
-I/jdk/include/linux
-I$cpp/r47zen/stubs
-I$staged/c47
-I/gmp/include"
flags="$(r47_host_core_flags "$cpp" "$staged" /jdk /gmp)" ||
    contract_fail "r47_host_core_flags refused its fixture."
[ "$flags" = "$expected" ] ||
    contract_fail "r47_host_core_flags read its fixture wrong:" "$(diff <(echo "$expected") <(echo "$flags") || true)"

cp "$cpp/CMakeLists.txt" "$work/good.txt"
seed() { # NAME TEXT: the fixture with TEXT appended must fail
    { cat "$work/good.txt" && printf '%s\n' "$2"; } >"$cpp/CMakeLists.txt"
    if r47_host_core_flags "$cpp" "$staged" /jdk /gmp >/dev/null 2>&1; then
        contract_fail "r47_host_core_flags passed $1."
    fi
}
seed "an option it does not sort" 'target_compile_options(r47zen PRIVATE -O2)'
seed "a variable with no host value" 'target_include_directories(r47zen PRIVATE ${R47_NEW_DIR})'
sed '/^target_include_directories/,/^)/d' "$work/good.txt" >"$cpp/CMakeLists.txt"
if r47_host_core_flags "$cpp" "$staged" /jdk /gmp >/dev/null 2>&1; then
    contract_fail "r47_host_core_flags passed a CMakeLists.txt with no include directories."
fi
cp "$work/good.txt" "$cpp/CMakeLists.txt"
if r47_host_core_flags "$cpp" "$staged" /jdk >/dev/null 2>&1; then
    contract_fail "r47_host_core_flags passed with no GMP directory."
fi

# --- 2. the sources ----------------------------------------------------------
printf "c47_src = files(\n  'assign.c',\n)\n" >"$staged/c47/meson.build"
printf 'a.c\n' >"$cpp/r47zen/glue_sources.txt"
for file in c47/assign.c decNumberICU/decContext.c decNumberICU/decNumber.c generated/tables.c; do
    echo 'int x;' >"$staged/$file"
done
expected="$staged/c47/assign.c
$staged/decNumberICU/decContext.c
$staged/decNumberICU/decNumber.c
$staged/generated/tables.c
$cpp/r47zen/a.c"
sources="$(r47_host_core_sources "$cpp" "$staged")" ||
    contract_fail "r47_host_core_sources refused its fixture."
[ "$sources" = "$expected" ] ||
    contract_fail "r47_host_core_sources read its fixture wrong:" "$(diff <(echo "$expected") <(echo "$sources") || true)"
rm "$staged/decNumberICU/decNumber.c"
if r47_host_core_sources "$cpp" "$staged" >/dev/null 2>&1; then
    contract_fail "r47_host_core_sources passed a DEC_SOURCES file that is missing."
fi

# --- 3. the app's CMakeLists.txt -------------------------------------------
app_cpp="$PROJECT_ROOT/android/app/src/main/cpp"
app_flags="$(r47_host_core_flags "$app_cpp" /staged /jdk /gmp)" ||
    contract_fail "r47_host_core_flags cannot read the app's CMakeLists.txt."
for flag in -fsigned-char -fno-strict-aliasing -DANDROID_BUILD -DPC_BUILD -DCALCMODEL=USER_R47 \
    -I/staged/c47/core "$app_cpp/r47zen/android_mocks.h" -I/gmp/include; do
    grep -qxF -- "$flag" <<<"$app_flags" ||
        contract_fail "r47_host_core_flags does not give $flag from the app's CMakeLists.txt."
done

# --- 4. no copy outside scripts/lib -----------------------------------------
# Print each FILE that spells the core's model or names three decNumber sources.
copies() {
    local file stems
    for file in "$@"; do
        stems="$(grep -oE '\b(decContext|decDouble|decNumber|decPacked|decQuad|decimal128|decimal32|decimal64)\.c\b' "$file" |
            LC_ALL=C sort -u | grep -c . || true)"
        if grep -qF -- '-DCALCMODEL=' "$file" || [ "$stems" -ge 3 ]; then
            printf '%s\n' "${file#"$PROJECT_ROOT"/}"
        fi
    done
}
printf 'cc -DANDROID_BUILD -DCALCMODEL=USER_R47 -c x.c\n' >"$work/seeded.sh"
[ -n "$(copies "$work/seeded.sh")" ] || contract_fail "the copy checker missed a seeded copy."
mapfile -t scripts < <(
    cd "$PROJECT_ROOT" &&
        git ls-files -- 'scripts/*.sh' 'scripts/*.py' '.github/workflows/*.yml' |
        grep -vxE 'scripts/lib/common\.sh|scripts/android/run_host_core_build_contract\.sh|scripts/workload-regressions/run_upstream_suite_android_config\.py' |
        sed "s|^|$PROJECT_ROOT/|"
)
[ "${#scripts[@]}" -gt 0 ] || contract_fail "no tracked build script found."
found="$(copies "${scripts[@]}")"
[ -z "$found" ] || contract_fail "a build keeps its own copy of the app's flags or sources; use r47_host_core_flags and r47_host_core_sources:" "$found"

contract_pass "host builds read the app's flags and sources from CMakeLists.txt, and none of ${#scripts[@]} build scripts keeps a copy."
