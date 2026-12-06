#!/bin/bash
# Contract: android/app/build.gradle's list of r47.* Gradle properties,
# knownR47Properties, is the one list of them.
#
# The build refuses a passed name the list lacks and a read of a name it lacks,
# but only when Gradle configures, so a mistyped -Pr47.* in a workflow fails only
# in the lane that runs it. This holds the list, offline, to both sides: every
# listed name is read in build.gradle, every name build.gradle reads is listed,
# and every -Pr47.* a tracked script or workflow passes is listed. Seeded
# copies prove each direction fails first. Pure host check.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
BUILD="$PROJECT_ROOT/android/app/build.gradle"

# Print one line per problem for build file BUILD and passed-names text PASSED.
problems() {
    local build="$1" passed="$2" listed read
    listed="$(awk '/^Set<String> knownR47Properties = \[/ { on = 1; next }
        on && /^\]/ { exit }
        on { while (match($0, /'\''[A-Za-z0-9]+'\''/)) { print "r47." substr($0, RSTART + 1, RLENGTH - 2); $0 = substr($0, RSTART + RLENGTH) } }' "$build" | sort -u)"
    if [ -z "$listed" ]; then
        echo "found no knownR47Properties list in ${build##*/}"
        return 0
    fi
    read="$(grep -oE "read(Optional|Boolean)Property\('r47\.[A-Za-z0-9]+'" "$build" |
        sed -E "s/.*\('//; s/'$//" | sort -u)"
    comm -23 <(printf '%s\n' "$listed") <(printf '%s\n' "$read") | sed 's/$/ is listed and never read/'
    comm -13 <(printf '%s\n' "$listed") <(printf '%s\n' "$read") | sed 's/$/ is read and not listed/'
    comm -13 <(printf '%s\n' "$listed") <(printf '%s\n' "$passed" | sort -u) | sed '/^$/d; s/$/ is passed and not listed/'
}

passed="$(git -C "$PROJECT_ROOT" grep -ohE -- '-Pr47\.[A-Za-z0-9]+' -- scripts .github ':!scripts/android/run_gradle_properties_contract.sh' |
    sed 's/^-P//' | sort -u)" || contract_fail "git grep found no -Pr47.* passed anywhere"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
seed() {
    local name="$1" expression="$2" extra="${3:-}"
    sed -E "$expression" "$BUILD" >"$work/build.gradle"
    if [ -z "$extra" ] && cmp -s "$BUILD" "$work/build.gradle"; then
        contract_fail "seed '$name' changed nothing"
    fi
    [ -n "$(problems "$work/build.gradle" "$(printf '%s\n%s' "$passed" "$extra")")" ] ||
        contract_fail "the check passed seed '$name'"
}
seed listed-never-read "s/'abiFilters', /'abiFilters', 'neverRead', /"
seed read-not-listed "s/'abiFilters', //"
seed passed-not-listed "s/^//" "r47.includeProgramLoadTestbridge"

found="$(problems "$BUILD" "$passed")"
[ -z "$found" ] || contract_fail "knownR47Properties and the build's reads or the passed names disagree:" "$found"
count="$(grep -c . <<<"$(awk '/^Set<String> knownR47Properties = \[/,/^\]/' "$BUILD" | grep -oE "'[A-Za-z0-9]+'")")"
contract_pass_count "$count" "r47.* Gradle property" "each listed one is read, each read one is listed, and each passed one is listed (3 seeds flagged)."
