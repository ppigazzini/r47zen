#!/bin/bash

# Contract: the Android SDK provisioning sequence (select a writable SDK root,
# run setup-android for adb, accept licenses, resolve and cache the package
# paths, install the pinned packages) lives in exactly one place -- the
# .github/actions/setup-android-sdk composite action -- and is never re-inlined
# into a workflow job.
#
# That composite is the single home for the SDK setup across android-ci.yml and
# the protected android-release.yml. A reappearing inline
# block is drift that re-opens the duplication, so this guard fails when the
# characteristic inline step names show up in a workflow again, when no workflow
# routes SDK setup through the composite, when the composite stops SHA-pinning
# its third-party actions, or when a cache key omits an input its install step
# reads.
#
# The composite saves the SDK cache itself, right after the install, with
# actions/cache/save: a job's own steps, which sync and build upstream code, run
# after it returns, so an entry holds only what sdkmanager installed. The plain
# actions/cache action saves at the end of the job, after that code ran, so it
# must not come back, and each save must name the paths and key of the restore
# whose miss it follows, or it writes an entry no restore reads. The same holds
# for every composite under .github/actions, the xlsxio one included. That
# one's recipe is scripts/android/build_xlsxio.sh, which build_android.sh runs
# too: no other tracked file spells it, and each xlsxio cache key hashes it.
#
# The release lane restores no entry a job could have written after running the
# upstream core, and saves none: android-release.yml uses neither actions/cache
# nor actions/cache/save, and passes cache: 'false' to every xlsxio setup, so a
# hostile commit cannot plant what a later release runs. A local reusable
# workflow the release lane calls is held to the same rule: no actions/cache,
# and an xlsxio setup whose cache is off for release: true, which each release
# job that calls it passes. Pure host test,
# no SDK needed.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"

ACTION_FILE="$PROJECT_ROOT/.github/actions/setup-android-sdk/action.yml"

[ -f "$ACTION_FILE" ] ||
    contract_fail "missing the setup-android-sdk composite action: $ACTION_FILE"

# The composite must SHA-pin its third-party actions, matching repo policy. A
# pinned line that is only a comment does not count.
live_action="$(strip_hash_comments <"$ACTION_FILE")"
grep -qE 'uses:[[:space:]]*android-actions/setup-android@[0-9a-f]{40}' <<<"$live_action" ||
    contract_fail "setup-android-sdk must SHA-pin android-actions/setup-android"
grep -qE 'uses:[[:space:]]*actions/cache/restore@[0-9a-f]{40}' <<<"$live_action" ||
    contract_fail "setup-android-sdk must restore the SDK cache with a SHA-pinned actions/cache/restore"
grep -qE 'uses:[[:space:]]*actions/cache/save@[0-9a-f]{40}' <<<"$live_action" ||
    contract_fail "setup-android-sdk must save the SDK cache with a SHA-pinned actions/cache/save"
if grep -qE 'uses:[[:space:]]*actions/cache@' <<<"$live_action"; then
    contract_fail "setup-android-sdk uses actions/cache, which saves after the job's upstream steps ran; restore and save explicitly instead"
fi

# A workflow job must provision the SDK through the composite, never inline.
workflow_uses 'uses:[[:space:]]*\./\.github/actions/setup-android-sdk' ||
    contract_fail "no workflow uses the ./.github/actions/setup-android-sdk composite action"

# These step names characterize a hand-rolled inline SDK block. They belong only
# inside the composite (which is not under the workflow dir), so one in a
# workflow is a re-inlined copy.
inline=""
for marker in \
    "Accept Android SDK licenses non-interactively" \
    "Resolve Android SDK cache paths"; do
    # The composite itself holds these steps; any other file holding one is a copy.
    hits="$(workflow_grep "name:[[:space:]]*${marker}" | grep -v "^$ACTION_FILE:" || true)"
    if [ -n "$hits" ]; then
        inline="${inline}${hits}"$'\n'
    fi
done

if [ -n "$inline" ]; then
    contract_fail \
        "Android SDK setup is re-inlined in a workflow; route it through the composite:" \
        "$inline"
fi

# Every input an install step reads must appear in the key of the cache that
# gates it. The install is skipped on a cache hit, so an input missing from the
# key (compile-sdk-minor, say) lets a bump reuse the old packages and install
# nothing. Each install step names its gating cache through
# steps.<id>.outputs.cache-hit; the input sets compare as exact tokens, so
# inputs.compile-sdk never stands in for inputs.compile-sdk-minor.
find_cache_key_gaps() {
    awk '
        function flush(    n, i, names) {
            if (block == "") {
                return
            }
            if (match(block, /(^|\n)[[:space:]]*id:[[:space:]]*[A-Za-z0-9_-]+/)) {
                id = substr(block, RSTART, RLENGTH)
                sub(/.*id:[[:space:]]*/, "", id)
                if (match(block, /(^|\n)[[:space:]]*key:[^\n]*/)) {
                    key_of[id] = substr(block, RSTART, RLENGTH)
                }
            }
            if (match(block, /steps\.[A-Za-z0-9_-]+\.outputs\.cache-hit/)) {
                gate = substr(block, RSTART, RLENGTH)
                sub(/^steps\./, "", gate)
                sub(/\.outputs\.cache-hit$/, "", gate)
                ninstall++
                install_gate[ninstall] = gate
                install_name[ninstall] = name
                install_inputs[ninstall] = ""
                rest = block
                while (match(rest, /inputs\.[a-z0-9-]+/)) {
                    token = substr(rest, RSTART + 7, RLENGTH - 7)
                    if (token != "include-emulator") {
                        install_inputs[ninstall] = install_inputs[ninstall] " " token
                    }
                    rest = substr(rest, RSTART + RLENGTH)
                }
            }
        }
        /^    - name:/ {
            flush()
            block = ""
            name = $0
            sub(/^    - name:[[:space:]]*/, "", name)
        }
        { block = block $0 "\n" }
        END {
            flush()
            if (ninstall == 0) {
                print "no install step gated on a cache hit was found"
            }
            for (i = 1; i <= ninstall; i++) {
                gate = install_gate[i]
                if (!(gate in key_of)) {
                    printf "%s: gating cache step %s has no key\n", install_name[i], gate
                    continue
                }
                split("", in_key)
                rest = key_of[gate]
                while (match(rest, /inputs\.[a-z0-9-]+/)) {
                    in_key[substr(rest, RSTART + 7, RLENGTH - 7)] = 1
                    rest = substr(rest, RSTART + RLENGTH)
                }
                n = split(install_inputs[i], names, " ")
                for (j = 1; j <= n; j++) {
                    if (!(names[j] in in_key)) {
                        printf "%s reads inputs.%s, which the %s cache key omits\n", install_name[i], names[j], gate
                    }
                }
            }
        }
    ' "$1"
}

fixture_dir="$(mktemp -d)"
trap 'rm -rf "$fixture_dir"' EXIT
cat >"$fixture_dir/stale-key.yml" <<'EOF'
runs:
  steps:
    - name: Restore cache
      id: sdk-cache
      uses: actions/cache@0000000000000000000000000000000000000000
      with:
        key: ${{ runner.os }}-sdk-${{ inputs.compile-sdk }}-v1
    - name: Install packages
      if: steps.sdk-cache.outputs.cache-hit != 'true'
      env:
        COMPILE_SDK: ${{ inputs.compile-sdk }}
        COMPILE_SDK_MINOR: ${{ inputs.compile-sdk-minor }}
      run: sdkmanager "platforms;android-${COMPILE_SDK}.${COMPILE_SDK_MINOR}"
EOF
sed 's/-sdk-\${{ inputs.compile-sdk }}-v1/-sdk-${{ inputs.compile-sdk }}-${{ inputs.compile-sdk-minor }}-v1/' \
    "$fixture_dir/stale-key.yml" >"$fixture_dir/full-key.yml"

[ -n "$(find_cache_key_gaps "$fixture_dir/stale-key.yml")" ] ||
    contract_fail "cache-key checker missed an input the seeded fixture leaves out of its key."
full_report="$(find_cache_key_gaps "$fixture_dir/full-key.yml")"
[ -z "$full_report" ] ||
    contract_fail "cache-key checker flagged the complete fixture:" "$full_report"

key_gaps="$(find_cache_key_gaps "$ACTION_FILE")"
if [ -n "$key_gaps" ]; then
    contract_fail "setup-android-sdk installs from an input its cache key omits, so a bump of it would hit a stale cache:" "$key_gaps"
fi

# Print one line per actions/cache/save step whose path block or key differs
# from the restore step its `if:` names through steps.<id>.outputs.cache-hit.
find_save_mismatches() {
    awk '
        function flush(    id, gate) {
            if (block == "") {
                return
            }
            if (block ~ /uses:[[:space:]]*actions\/cache\/restore@/ &&
                match(block, /(^|\n)[[:space:]]*id:[[:space:]]*[A-Za-z0-9_-]+/)) {
                id = substr(block, RSTART, RLENGTH)
                sub(/.*id:[[:space:]]*/, "", id)
                restore_with[id] = with_part(block)
            }
            if (block ~ /uses:[[:space:]]*actions\/cache\/save@/) {
                nsave++
                if (match(block, /steps\.[A-Za-z0-9_-]+\.outputs\.cache-hit/)) {
                    gate = substr(block, RSTART, RLENGTH)
                    sub(/^steps\./, "", gate)
                    sub(/\.outputs\.cache-hit$/, "", gate)
                    save_gate[nsave] = gate
                }
                save_name[nsave] = name
                save_with[nsave] = with_part(block)
            }
        }
        # The text from the `with:` line to the end of the step, without the
        # blank lines that separate it from the next.
        function with_part(text,    part) {
            part = substr(text, index(text, "with:"))
            sub(/[[:space:]]+$/, "", part)
            return part
        }
        /^    - name:/ {
            flush()
            block = ""
            name = $0
            sub(/^    - name:[[:space:]]*/, "", name)
        }
        { block = block $0 "\n" }
        END {
            flush()
            if (nsave == 0) {
                print "no actions/cache/save step was found"
            }
            for (i = 1; i <= nsave; i++) {
                if (!(i in save_gate)) {
                    printf "%s: not gated on a restore miss\n", save_name[i]
                } else if (!(save_gate[i] in restore_with)) {
                    printf "%s: gated on %s, which is no restore step\n", save_name[i], save_gate[i]
                } else if (save_with[i] != restore_with[save_gate[i]]) {
                    printf "%s: its path or key differs from restore step %s\n", save_name[i], save_gate[i]
                }
            }
        }
    ' "$1"
}

cat >"$fixture_dir/mirrored-save.yml" <<'EOF'
runs:
  steps:
    - name: Restore cache
      id: sdk-cache
      uses: actions/cache/restore@0000000000000000000000000000000000000000
      with:
        path: |
          sdk/ndk
        key: sdk-${{ inputs.ndk-version }}-v4
    - name: Save cache
      if: steps.sdk-cache.outputs.cache-hit != 'true'
      uses: actions/cache/save@0000000000000000000000000000000000000000
      with:
        path: |
          sdk/ndk
        key: sdk-${{ inputs.ndk-version }}-v4
EOF
# The last line is the save's key: bump it alone.
sed '$ s/-v4$/-v5/' "$fixture_dir/mirrored-save.yml" >"$fixture_dir/drifted-save.yml"
[ -z "$(find_save_mismatches "$fixture_dir/mirrored-save.yml")" ] ||
    contract_fail "the save checker flagged a save that mirrors its restore."
[ -n "$(find_save_mismatches "$fixture_dir/drifted-save.yml")" ] ||
    contract_fail "the save checker missed a save whose key drifted from its restore."

save_gaps="$(find_save_mismatches "$ACTION_FILE")"
[ -z "$save_gaps" ] ||
    contract_fail "setup-android-sdk saves a cache entry no restore reads:" "$save_gaps"

# The same rule for every composite: none uses the post-job actions/cache, and the
# xlsxio one saves right after its build, under its restore's key.
for action in "$PROJECT_ROOT"/.github/actions/*/action.yml; do
    if grep -qE 'uses:[[:space:]]*actions/cache@' <<<"$(strip_hash_comments <"$action")"; then
        contract_fail "${action#"$PROJECT_ROOT/"} uses actions/cache, which saves after the job's upstream steps ran; restore and save explicitly instead"
    fi
done
XLSXIO_ACTION="$PROJECT_ROOT/.github/actions/setup-xlsxio-toolchain/action.yml"
xlsxio_gaps="$(find_save_mismatches "$XLSXIO_ACTION")"
[ -z "$xlsxio_gaps" ] ||
    contract_fail "setup-xlsxio-toolchain saves a cache entry no restore reads:" "$xlsxio_gaps"

# The release lane restores no cache a job running the upstream core wrote, and
# saves none: no actions/cache, no actions/cache/save, and the xlsxio composite
# told to build from source in every job that uses it.
release_live="$(strip_hash_comments <"$WORKFLOW_DIR/android-release.yml")"
if grep -qE 'uses:[[:space:]]*actions/cache(/save)?@' <<<"$release_live"; then
    contract_fail "android-release.yml saves an Actions cache; the release lane only restores the SDK and AVD entries"
fi
xlsxio_uses="$(grep -cE 'uses:[[:space:]]*\./\.github/actions/setup-xlsxio-toolchain' <<<"$release_live" || true)"
xlsxio_off="$(awk '/uses:[[:space:]]*\.\/\.github\/actions\/setup-xlsxio-toolchain/ { inuse = 1; next }
    inuse && /^      - / { inuse = 0 }
    inuse && /cache: .false./ { off++ }
    END { print off + 0 }' <<<"$release_live")"
if [ "$xlsxio_uses" -eq 0 ] || [ "$xlsxio_uses" != "$xlsxio_off" ]; then
    contract_fail "android-release.yml sets up xlsxio $xlsxio_uses time(s), $xlsxio_off of them with cache: 'false'"
fi

# The same holds in each local reusable workflow the release lane calls: it uses
# no actions/cache, and one that sets up xlsxio turns the cache off for a
# release, which every release job calling it says with release: true.
# shellcheck disable=SC2016 # the workflow's own expression, matched literally
release_off='cache: ${{ inputs.release && '"'false'"' || '"'true'"' }}'
callees="$(grep -oE 'uses:[[:space:]]*\./\.github/workflows/[A-Za-z0-9_.-]+\.yml' <<<"$release_live" |
    sed -E 's|.*\./||' | sort -u)"
[ -n "$callees" ] || contract_fail "android-release.yml calls no local reusable workflow; the callee check is stale"
for callee in $callees; do
    callee_live="$(strip_hash_comments <"$PROJECT_ROOT/$callee")"
    if grep -qE 'uses:[[:space:]]*actions/cache(/save)?@' <<<"$callee_live"; then
        contract_fail "$callee, which android-release.yml calls, uses actions/cache or actions/cache/save"
    fi
    callee_uses="$(grep -cE 'uses:[[:space:]]*\./\.github/actions/setup-xlsxio-toolchain' <<<"$callee_live" || true)"
    [ "$callee_uses" -gt 0 ] || continue
    callee_off="$(sed -E 's/^[[:space:]]+//' <<<"$callee_live" | grep -cxF "$release_off" || true)"
    [ "$callee_uses" = "$callee_off" ] ||
        contract_fail "$callee sets up xlsxio $callee_uses time(s), $callee_off of them with the cache off for a release"
    unflagged="$(awk -v callee="$callee" '
        /^  [A-Za-z0-9_-]+:/ { if (calls && !flagged) print job; job = $1; calls = 0; flagged = 0 }
        $0 ~ "uses:[[:space:]]*\\./" callee "$" { calls = 1 }
        /^      release:[[:space:]]*true[[:space:]]*$/ { flagged = 1 }
        END { if (calls && !flagged) print job }' <<<"$release_live")"
    [ -z "$unflagged" ] ||
        contract_fail "android-release.yml calls $callee without release: true, so its xlsxio cache is on:" "$unflagged"
done

# The xlsxio recipe lives in scripts/android/build_xlsxio.sh alone, and the
# composite's cache key hashes it, so a recipe change misses every cached copy.
recipe_copies="$(cd "$PROJECT_ROOT" && git ls-files -- '.github' 'scripts' |
    grep -vxF -e 'scripts/android/build_xlsxio.sh' -e 'scripts/android/run_setup_android_composite_contract.sh' |
    xargs grep -lF -e '-DBUILD_TOOLS=ON' 2>/dev/null || true)"
[ -z "$recipe_copies" ] ||
    contract_fail "the xlsxio build recipe is spelled outside scripts/android/build_xlsxio.sh:" "$recipe_copies"
unhashed="$(grep -E '^[[:space:]]*key:' "$XLSXIO_ACTION" | grep -vF "'scripts/android/build_xlsxio.sh'" || true)"
[ -z "$unhashed" ] && grep -qE '^[[:space:]]*key:' "$XLSXIO_ACTION" ||
    contract_fail "a setup-xlsxio-toolchain cache key does not hash scripts/android/build_xlsxio.sh:" "$unhashed"

contract_pass "Android SDK setup is centralized in the setup-android-sdk composite action, each cache key covers every input its install step reads, each save mirrors its restore inside the action, and the xlsxio recipe is one script the cache key hashes."
