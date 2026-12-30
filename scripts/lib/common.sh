#!/bin/bash

# Shared helpers sourced by repo-owned build and staging scripts.
#
# Source after SCRIPT_DIR is set:
#   source "$SCRIPT_DIR/../lib/common.sh"
#
# Functions here must stay self-contained (no caller-provided globals) so any
# script one level under scripts/ can source this file safely.
#
# Two functions read the environment, and each one's comment says how:
# retry_with_backoff reads R47_NET_RETRY_ATTEMPTS and R47_NET_RETRY_DELAY, and
# r47_staged_cpp_dir reads R47_ANDROID_STAGED_CPP_DIR.

# Echo a positive integer job count, or fail (return 1) for empty/non-numeric/0.
normalize_job_count() {
    case "$1" in
        '' | *[!0-9]* | 0)
            return 1
            ;;
        *)
            printf '%s\n' "$1"
            ;;
    esac
}

# Detect the host CPU count, falling back to 1 when it cannot be determined.
detect_job_count() {
    local detected_jobs=""

    if command -v nproc >/dev/null 2>&1; then
        detected_jobs=$(nproc 2>/dev/null || true)
    fi

    if [ -z "$detected_jobs" ] && command -v getconf >/dev/null 2>&1; then
        detected_jobs=$(getconf _NPROCESSORS_ONLN 2>/dev/null || true)
    fi

    if ! detected_jobs=$(normalize_job_count "$detected_jobs"); then
        detected_jobs=1
    fi

    printf '%s\n' "$detected_jobs"
}

# Sum the JUnit "tests" counts across every result XML under a directory tree.
# Echoes the total (0 when the directory is missing or holds no results). Used
# to guard an instrumentation selection against silently executing nothing --
# e.g. a hardcoded -e class filter whose class was renamed or removed, which
# some AndroidJUnitRunner versions report as zero tests with a success exit.
# Reads the tests attribute of each <testsuite> element alone: the enclosing
# <testsuites> repeats the total, and a suite name such as
# io.github.ppigazzini.r47zen.X carries digits of its own.
count_androidtest_cases() {
    local results_dir="$1"
    local total=0 n
    [ -d "$results_dir" ] || {
        printf '0\n'
        return 0
    }
    while IFS= read -r n; do
        [ -n "$n" ] && total=$((total + n))
    done < <(
        find "$results_dir" -type f -name '*.xml' -print0 2>/dev/null |
            xargs -0 -r grep -hoE '<testsuite[[:space:]][^>]*[[:space:]]tests="[0-9]+"' 2>/dev/null |
            sed -E 's/.*[[:space:]]tests="([0-9]+)"$/\1/'
    )
    printf '%s\n' "$total"
}

# Print the distinct test classes that JUnit result XML under a directory tree
# reports, one per line, sorted. Prints nothing when the directory is missing.
androidtest_classes_run() {
    local results_dir="$1"
    [ -d "$results_dir" ] || return 0
    find "$results_dir" -type f -name '*.xml' -print0 2>/dev/null |
        xargs -0 -r grep -hoE '<testcase[[:space:]][^>]*classname="[^"]+"' 2>/dev/null |
        sed -E 's/.*classname="([^"]+)"$/\1/' |
        LC_ALL=C sort -u
}

# Run a command, retrying with backoff when it exits non-zero. Intended for
# flaky upstream network operations (git ls-remote / git fetch) that fail
# transiently mid-transfer -- e.g. "early EOF" / "fetch-pack: invalid index-pack
# output" -- and otherwise abort a whole CI lane on a single dropped packet.
#
# Any non-zero exit is retried; git does not cleanly separate a transient
# transport error from a genuinely missing ref, so a real failure simply costs
# the full retry budget before surfacing the original error.
#
# Only the winning (or final) attempt's stdout is emitted -- a failed attempt's
# partial stdout is discarded so a capturing caller (remote_line=$(...)) never
# parses truncated ls-remote output. The command's stderr streams live for
# progress; retry diagnostics also go to stderr.
#
# Configuration via environment (all optional):
#   R47_NET_RETRY_ATTEMPTS  total attempts, default 3
#   R47_NET_RETRY_DELAY     seconds slept before the first retry, default 3;
#                           each subsequent retry doubles the delay
#
# Usage: retry_with_backoff <label> <command> [args...]
retry_with_backoff() {
    local label="$1"
    shift

    local attempts delay
    if ! attempts=$(normalize_job_count "${R47_NET_RETRY_ATTEMPTS:-3}"); then
        attempts=3
    fi
    case "${R47_NET_RETRY_DELAY:-3}" in
        '' | *[!0-9]*) delay=3 ;;
        *) delay="${R47_NET_RETRY_DELAY:-3}" ;;
    esac

    local attempt=1
    local status=0
    local out=""
    while true; do
        if out="$("$@")"; then
            [ -n "$out" ] && printf '%s\n' "$out"
            return 0
        else
            status=$?
        fi

        if [ "$attempt" -ge "$attempts" ]; then
            [ -n "$out" ] && printf '%s\n' "$out"
            printf '%s failed after %d attempt(s) (exit %d).\n' \
                "$label" "$attempt" "$status" >&2
            return "$status"
        fi

        printf '%s failed (exit %d); retrying in %ds (attempt %d/%d).\n' \
            "$label" "$status" "$delay" "$((attempt + 1))" "$attempts" >&2
        sleep "$delay"
        attempt=$((attempt + 1))
        delay=$((delay * 2))
    done
}

# Print the value KEY has in FILE, android/r47-defaults.properties when FILE is
# not given. The key must be set exactly once, to a value: a missing, empty, or
# repeated key is a broken defaults file, refused here rather than read as an
# empty string that fails far from its cause.
# Usage: r47_default KEY [FILE]
r47_default() {
    local key="$1" file="${2:-}" lines
    [ -n "$file" ] || file="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)/android/r47-defaults.properties"
    [ -f "$file" ] || {
        echo "no defaults file at $file" >&2
        return 1
    }
    lines="$(grep -E "^${key}=" "$file" || true)"
    if [ -z "$lines" ] || [ "$(wc -l <<<"$lines")" -ne 1 ] || [ -z "${lines#*=}" ]; then
        echo "$key must be set exactly once, to a value, in $file" >&2
        return 1
    fi
    printf '%s\n' "${lines#*=}"
}

# Print the Android SDK root. ANDROID_HOME or ANDROID_SDK_ROOT wins as set, and
# when both are set they must agree, or a script and Gradle could each use
# another SDK. With neither, android/local.properties' sdk.dir, then the two
# default install paths, the first that holds platform-tools, ndk, or
# build-tools. Nothing found returns 1.
# Usage: r47_android_sdk_root
r47_android_sdk_root() {
    local home="${ANDROID_HOME:-}" root="${ANDROID_SDK_ROOT:-}" properties candidate sdk_dir=""
    if [ -n "$home" ] && [ -n "$root" ] && [ "$home" != "$root" ]; then
        echo "ANDROID_HOME ($home) and ANDROID_SDK_ROOT ($root) name different SDKs" >&2
        return 1
    fi
    if [ -n "${home:-$root}" ]; then
        printf '%s\n' "${home:-$root}"
        return 0
    fi
    properties="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)/android/local.properties"
    if [ -f "$properties" ]; then
        sdk_dir="$(sed -n 's/^sdk\.dir=//p' "$properties" | tail -n1)"
        sdk_dir="${sdk_dir//\\:/:}"
        sdk_dir="${sdk_dir//\\\\/\\}"
    fi
    for candidate in "$sdk_dir" "$HOME/.android/sdk" "$HOME/Android/Sdk"; do
        if [ -n "$candidate" ] && { [ -d "$candidate/platform-tools" ] || [ -d "$candidate/ndk" ] ||
            [ -d "$candidate/build-tools" ]; }; then
            printf '%s\n' "$candidate"
            return 0
        fi
    done
    echo "no Android SDK: set ANDROID_HOME, or sdk.dir in android/local.properties" >&2
    return 1
}

# Print the directory the staged native tree lives in: R47_ANDROID_STAGED_CPP_DIR,
# which Gradle's prepareStagedNativeInputs exports, else
# android/.staged-native/cpp.
# Usage: r47_staged_cpp_dir
r47_staged_cpp_dir() {
    printf '%s\n' "${R47_ANDROID_STAGED_CPP_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)/android/.staged-native/cpp}"
}

# Print the font inputs the build reads from res/fonts, one name a line: the
# three fonts the app ships, which android/app/build.gradle's
# runtimeFontAssetNames also names for Gradle, and the sorting table the
# generated catalogs read. run_common_lib_contract.sh holds the two lists
# together.
# Usage: r47_font_asset_files
r47_font_asset_files() {
    printf '%s\n' C47__NumericFont.ttf C47__StandardFont.ttf C47__TinyFont.ttf sortingOrder.xlsx
}

# Print the app-module paths, from the repository root, one a line, that must
# stay absent. The build reads the core and its staging metadata from the
# staged tree, r47_staged_cpp_dir, alone; a copy under android/app/src/main/cpp
# is a staging bug, and a reader would take it for the source the build uses.
r47_app_module_core_paths() {
    printf 'android/app/src/main/cpp/%s\n' c47 decNumberICU generated gmp \
        STAGED-SOURCE-MANIFEST.txt staged_native_sources.cmake
}

# Move TEMP over FINAL unless FINAL already holds the same bytes, in which case
# drop TEMP and leave FINAL, and its mtime, alone: a generator that rewrites an
# unchanged file would make every build that depends on it rerun.
# Usage: replace_if_different TEMP FINAL
replace_if_different() {
    local temp_path="$1"
    local final_path="$2"

    if [ -f "$final_path" ] && cmp -s "$temp_path" "$final_path"; then
        rm -f "$temp_path"
        return 0
    fi

    mv "$temp_path" "$final_path"
}

# Make COMMIT of the upstream repository at URL a local object of the git
# repository at ROOT, through the one remote this repo names for upstream,
# pointed at URL. A commit already local is not fetched again: every CI lane
# syncs before it builds, and a fetch per build multiplied the upstream
# requests into the host's rate limit (HTTP 429). A fetch is retried with
# backoff, and the commit must be local after it.
# Usage: r47_fetch_upstream_commit ROOT URL COMMIT
r47_fetch_upstream_commit() {
    local root="$1" url="$2" commit="$3" remote=r47-c43-upstream remotes
    remotes="$(git -C "$root" remote)" || return 1
    if grep -qx "$remote" <<<"$remotes"; then
        git -C "$root" remote set-url "$remote" "$url" || return 1
    else
        git -C "$root" remote add "$remote" "$url" || return 1
    fi
    git -C "$root" cat-file -e "${commit}^{commit}" 2>/dev/null && return 0
    retry_with_backoff "Fetch upstream ${commit}" \
        git -C "$root" fetch --depth 1 "$remote" "$commit" || return 1
    git -C "$root" cat-file -e "${commit}^{commit}"
}

# Print the home of a JDK whose JNI headers the host C harnesses compile
# against: JAVA_HOME when it holds one, otherwise the JDK owning javac on
# PATH. Fails (1) with an actionable message when neither yields a JDK, so a
# host without one stops here rather than inside a compiler invocation whose
# -I flags point somewhere arbitrary.
#
# include/jni.h is checked, not assumed: a JRE, a JAVA_HOME pointing at a
# stale directory, and a javac shim all resolve to a path that exists and has
# no headers under it.
#
# Any JDK satisfies this. These harnesses need jni.h and jni_md.h, not the
# pinned build JDK: R47_DEFAULT_ANDROID_BUILD_JDK_VERSION governs the Gradle
# toolchain that compiles the app, not host links against the JNI headers.
resolve_jdk_home() {
    local candidate=""
    local javac_path=""

    if [ -n "${JAVA_HOME-}" ] && [ -f "$JAVA_HOME/include/jni.h" ]; then
        printf '%s\n' "$JAVA_HOME"
        return 0
    fi

    javac_path="$(command -v javac 2>/dev/null || true)"
    if [ -n "$javac_path" ]; then
        javac_path="$(readlink -f "$javac_path")"
        candidate="$(cd "$(dirname "$javac_path")/.." && pwd)"
        if [ -f "$candidate/include/jni.h" ]; then
            printf '%s\n' "$candidate"
            return 0
        fi
    fi

    echo "ERROR: No JDK with JNI headers found." >&2
    echo "Set JAVA_HOME to a JDK containing include/jni.h, or install a JDK providing javac on PATH." >&2
    if [ -n "$candidate" ]; then
        echo "Checked: $candidate (from javac at $javac_path)" >&2
    fi
    return 1
}

# Print the absolute path of each repo-owned glue source a host harness
# compiles, in link order, from CPP_DIR/r47zen/glue_sources.txt: the list the
# app's CMakeLists reads too, so a file added to the glue is added once. Fails
# when the list is missing or empty.
r47_glue_sources() {
    local cpp_dir="$1"
    local list="$cpp_dir/r47zen/glue_sources.txt"
    local sources

    [ -f "$list" ] || {
        echo "ERROR: Missing the glue source list $list." >&2
        return 1
    }
    sources="$(sed -e '/^[[:space:]]*#/d' -e '/^[[:space:]]*$/d' -e "s|^|$cpp_dir/r47zen/|" "$list")"
    [ -n "$sources" ] || {
        echo "ERROR: The glue source list $list names no file." >&2
        return 1
    }
    printf '%s\n' "$sources"
}

# Print the core's C files, as upstream's own src/c47/meson.build lists them in
# c47_src, one path per line under C47_DIR, sorted. src/c47 also holds a file
# upstream does not compile, reservedRegisterLookupGenerator.c, a developer tool
# with its own main(): a glob of the directory took it into the app, whose
# library then exported `main`. Fails, printing nothing, when the list is
# missing or names a file C47_DIR lacks. run_core_source_list_contract.sh holds it.
r47_core_c47_sources() {
    local c47_dir="$1"
    local meson="$c47_dir/meson.build"
    local listed relative
    if [ ! -f "$meson" ]; then
        echo "No $meson to read the core's sources from." >&2
        return 1
    fi
    listed="$(awk -v q="'" '
        /^c47_src[[:space:]]*=[[:space:]]*files\(/ { inside = 1; next }
        inside && /^\)/ { exit }
        inside && match($0, q "[^" q "]+\\.c" q) { print substr($0, RSTART + 1, RLENGTH - 2) }
    ' "$meson" | LC_ALL=C sort)"
    if [ -z "$listed" ]; then
        echo "$meson lists no c47_src." >&2
        return 1
    fi
    while IFS= read -r relative; do
        if [ ! -f "$c47_dir/$relative" ]; then
            echo "$meson lists $relative, which $c47_dir lacks." >&2
            return 1
        fi
    done <<<"$listed"
    sed "s#^#$c47_dir/#" <<<"$listed"
}

# Print the flags the app's CMakeLists.txt gives every file it compiles, one
# per line, for a host build: its C standard, its definitions, its -f flags
# and forced include, and its include directories in their order, read from
# CPP_DIR/CMakeLists.txt with STAGED_DIR for the staged tree, so a host build
# compiles the core in the app's language, then GMP_PREFIX's include directory,
# a GMP r47_host_gmp built. Only what CMake applies to every
# configuration counts: a call inside an if() or a loop is one configuration's,
# and a generator expression, the test bridge's, is left out.
# R47_SOFTKEY_CAPTURE_REQUIRED is the caller's to add, since it holds only with
# softmenus.c built under softkey_capture_redirect.h. The host adds JDK_HOME's
# jni.h directories, which the NDK gives the app, and _GNU_SOURCE and
# _DEFAULT_SOURCE, with which glibc declares what bionic declares by default;
# HOST_TOOL_BUILD is the caller's too. Fails, printing nothing, on a block it
# cannot read or an item it does not know, so a new flag in CMakeLists.txt is
# sorted here, not taken or dropped unseen, and with no GMP_PREFIX.
# run_host_core_build_contract.sh holds it.
# Usage: r47_host_core_flags CPP_DIR STAGED_DIR JDK_HOME GMP_PREFIX
r47_host_core_flags() {
    local cpp_dir="$1" staged_dir="$2" jdk_home="$3" gmp_prefix="${4:-}"
    local cmake="$cpp_dir/CMakeLists.txt" flags
    if [ -z "$gmp_prefix" ]; then
        echo "r47_host_core_flags needs the GMP directory r47_host_gmp prints." >&2
        return 1
    fi
    if [ ! -f "$cmake" ]; then
        echo "No $cmake to read the app's compile flags from." >&2
        return 1
    fi
    flags="$(awk -v cpp="$cpp_dir" -v staged="$staged_dir" -v jdk="$jdk_home" '
        function fail(message) { print cmake_name ": " message > "/dev/stderr"; bad = 1 }
        function expand(word,    name) {
            while (match(word, /\$\{[A-Za-z0-9_]+\}/)) {
                name = substr(word, RSTART + 2, RLENGTH - 3)
                if (!(name in value)) { fail("no host value for ${" name "}"); return word }
                word = substr(word, 1, RSTART - 1) value[name] substr(word, RSTART + RLENGTH)
            }
            return word
        }
        # Split TEXT into words, a quoted string being one word.
        function words(text, out,    n, i, c, word, quoted) {
            n = 0; word = ""; quoted = 0
            for (i = 1; i <= length(text); i++) {
                c = substr(text, i, 1)
                if (c == "\"") { quoted = !quoted; continue }
                if (!quoted && (c == " " || c == "\t")) {
                    if (word != "") out[++n] = word
                    word = ""
                    continue
                }
                word = word c
            }
            if (word != "") out[++n] = word
            return n
        }
        function take(kind, text,    n, list, i, word, parts, m, j) {
            n = words(text, list)
            for (i = 1; i <= n; i++) {
                word = list[i]
                if (kind == "definitions") {
                    if (word ~ /^\$</ || word == "R47_SOFTKEY_CAPTURE_REQUIRED") continue
                    defines[++defineCount] = "-D" expand(word)
                } else if (kind == "options") {
                    if (word ~ /^SHELL:-include /) {
                        m = split(substr(word, 7), parts, " ")
                        for (j = 1; j <= m; j++) options[++optionCount] = expand(parts[j])
                    } else if (word ~ /^-f[A-Za-z0-9_=-]+$/) {
                        options[++optionCount] = word
                    } else {
                        fail("an option this reader does not sort: " word)
                    }
                } else if (kind == "includes") {
                    word = expand(word)
                    includes[++includeCount] = "-I" (word ~ /^\// ? word : cpp "/" word)
                } else if (kind == "properties") {
                    if (word == "C_STANDARD") standard = list[i + 1]
                    if (word == "C_EXTENSIONS") extensions = list[i + 1]
                }
            }
        }
        BEGIN {
            cmake_name = "CMakeLists.txt"
            value["CMAKE_CURRENT_SOURCE_DIR"] = cpp
            value["R47_STAGED_C47_DIR"] = staged "/c47"
            value["R47_STAGED_DECNUMBER_DIR"] = staged "/decNumberICU"
            value["R47_STAGED_GENERATED_DIR"] = staged "/generated"
            # The app builds two 64-bit ABIs, and a host harness runs 64-bit.
            value["R47_ANDROID_BITNESS_DEFINE"] = "OS64BIT"
        }
        { sub(/#.*/, "") }
        /^[[:space:]]*(if|foreach|while|function|macro)[[:space:]]*\(/ { depth++ }
        /^[[:space:]]*(endif|endforeach|endwhile|endfunction|endmacro)[[:space:]]*\(/ { depth--; next }
        kind != "" {
            text = text " " $0
            if ($0 ~ /\)[[:space:]]*$/) { sub(/\)[[:space:]]*$/, "", text); take(kind, text); kind = "" }
            next
        }
        depth == 0 && match($0, /^[[:space:]]*(target_compile_definitions|target_compile_options|target_include_directories)\(r47zen PRIVATE|^[[:space:]]*set_target_properties\(r47zen PROPERTIES/) {
            call = $0
            kind = call ~ /definitions/ ? "definitions" : call ~ /options/ ? "options" : call ~ /include_directories/ ? "includes" : "properties"
            text = substr($0, RSTART + RLENGTH)
            if (text ~ /\)[[:space:]]*$/) { sub(/\)[[:space:]]*$/, "", text); take(kind, text); kind = "" }
        }
        END {
            if (standard == "") fail("no C_STANDARD on the r47zen target")
            if (defineCount == 0) fail("no target_compile_definitions(r47zen PRIVATE ...) outside an if()")
            if (optionCount == 0) fail("no target_compile_options(r47zen PRIVATE ...) outside an if()")
            if (includeCount == 0) fail("no target_include_directories(r47zen PRIVATE ...) outside an if()")
            if (bad) exit 1
            print "-std=" (extensions == "ON" ? "gnu" : "c") standard
            print "-D_GNU_SOURCE"
            print "-D_DEFAULT_SOURCE"
            for (i = 1; i <= defineCount; i++) print defines[i]
            for (i = 1; i <= optionCount; i++) print options[i]
            print "-I" jdk "/include"
            print "-I" jdk "/include/linux"
            for (i = 1; i <= includeCount; i++) print includes[i]
        }
    ' "$cmake")" || return 1
    printf '%s\n' "$flags" "-I$gmp_prefix/include"
}

# Print every C file the app's library compiles, one absolute path per line, in
# the order CMakeLists.txt adds them: the core's (r47_core_c47_sources),
# decNumber's as CMakeLists.txt lists them in DEC_SOURCES, the generated tables,
# and the glue (r47_glue_sources), the last two as the staged tree and
# glue_sources.txt hold them. GMP is a library the caller links, from
# r47_host_gmp. CPP_DIR holds CMakeLists.txt; STAGED_DIR is
# the staged tree. Fails, printing nothing, when a list is missing or names a
# file that does not exist.
r47_host_core_sources() {
    local cpp_dir="$1" staged_dir="$2" c47 dec generated glue file
    c47="$(r47_core_c47_sources "$staged_dir/c47")" || return 1
    dec="$(awk -v dir="$staged_dir/decNumberICU" '
        { sub(/#.*/, "") }
        /^set\(DEC_SOURCES[[:space:]]*$/ { inside = 1; next }
        inside && /^[[:space:]]*\)/ { exit }
        inside && NF {
            line = $0
            gsub(/^[[:space:]]+|[[:space:]]+$/, "", line)
            if (sub(/^\$\{R47_STAGED_DECNUMBER_DIR\}/, dir, line) != 1) { print "unknown entry " line > "/dev/stderr"; exit 1 }
            print line
        }
    ' "$cpp_dir/CMakeLists.txt")" || return 1
    if [ -z "$dec" ]; then
        echo "$cpp_dir/CMakeLists.txt lists no DEC_SOURCES." >&2
        return 1
    fi
    while IFS= read -r file; do
        if [ ! -f "$file" ]; then
            echo "CMakeLists.txt lists $file in DEC_SOURCES, which does not exist." >&2
            return 1
        fi
    done <<<"$dec"
    generated="$(find "$staged_dir/generated" -type f -name '*.c' | LC_ALL=C sort)"
    if [ -z "$generated" ]; then
        echo "No generated sources under $staged_dir." >&2
        return 1
    fi
    glue="$(r47_glue_sources "$cpp_dir")" || return 1
    printf '%s\n' "$c47" "$dec" "$generated" "$glue"
}

# Print the directory of a GMP built for a host harness, which holds
# include/gmp.h and lib/libgmp.a: the release android/r47-defaults.properties
# pins, built by scripts/android/build_gmp.sh with CC, CFLAGS (-O2 when empty),
# and LDFLAGS, into ~/.cache/r47/gmp/build, where a build whose inputs match is
# reused. The app builds GMP the same way from its CMakeLists.txt.
# The reuse goes by CFLAGS' text, so they are passed one space apart: "-O2 "
# would build the same GMP a second time.
# GMP is built under a sanitizer only when CFLAGS name it, as the workload
# harness's do; without it a sanitizer sees GMP's memory through the core's
# allocation hooks, not GMP's own reads and writes.
# Usage: r47_host_gmp CC [CFLAGS [LDFLAGS]]
r47_host_gmp() {
    local cc="$1" ldflags="${3:-}" script
    local IFS=$' \t\n'
    local -a cflags
    read -r -a cflags <<<"${2:-}"
    [ "${#cflags[@]}" -gt 0 ] || cflags=(-O2)
    script="$(cd "$(dirname "${BASH_SOURCE[0]}")/../android" && pwd)/build_gmp.sh"
    bash "$script" --cc "$cc" --cflags "${cflags[*]}" --ldflags "$ldflags" \
        --out-root "$HOME/.cache/r47/gmp/build" --jobs "$(nproc)"
}

# Compile each SOURCE into an object of its own in OBJECT_DIR, one compiler per
# processor, for the caller to link: one compiler given every source compiles
# them one after another. OBJECT_DIR is emptied first, since the caller links
# every object in it, and an object is named by its source's place in the list,
# so two files of the same name cannot collide. Fails when a source does not
# compile, after trying the rest.
# Usage: r47_compile_objects OBJECT_DIR CC [FLAG...] -- SOURCE...
r47_compile_objects() {
    local object_dir="$1" index
    local -a compile=() sources
    shift
    while [ "$#" -gt 0 ] && [ "$1" != -- ]; do
        compile+=("$1")
        shift
    done
    if [ "${#compile[@]}" -eq 0 ] || [ "$#" -lt 2 ]; then
        echo "r47_compile_objects needs a compiler, then --, then a source." >&2
        return 1
    fi
    shift
    sources=("$@")
    rm -rf "$object_dir" && mkdir -p "$object_dir" || return 1
    for index in "${!sources[@]}"; do
        printf '%s\0%s\0' "$object_dir/$index.o" "${sources[$index]}"
    done | xargs -0 -n 2 -P "$(detect_job_count)" "${compile[@]}" -c -o
}

# Print the files the Android build takes from upstream's simulator build
# (build.sim), relative to its build directory: the generated tables the staged
# core compiles against. Each is a ninja target, so build_sim_assets.sh
# --generated-only builds them alone; the simulator itself recompiles every
# object on each run, because upstream's vcs.h target is always dirty.
r47_sim_generated_files() {
    printf '%s\n' \
        src/generateCatalogs/softmenuCatalogs.h \
        src/generateConstants/constantPointers.h \
        src/generateConstants/constantPointers.c \
        src/generateConstants/constantPointers2.c \
        src/ttf2RasterFonts/rasterFontsData.c \
        src/c47/unitTableIndices.h \
        src/c47/version.h
}
