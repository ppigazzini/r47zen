#!/bin/bash
# Contract: check_next_release.sh refuses each release that the refusal table of
# android/docs/dev/cutting-a-release.md lists, with that message, and passes the
# rest.
#
# A scratch repository stands in for r47zen: the previous release, 0.1.14 with
# code 3, was built from its first commit, and a fix to app code follows, so the
# next release is 0.1.15 with code 4. A bare repository holds the published
# tags. On those fixtures:
# 1. a release passes and prints its outputs; a re-cut of 0.1.14 passes too;
# 2. each refusal, from a typed confirmation that is not the file to a tag that
#    exists, prints the release page's message and exits 1;
# 3. --warn checks the file alone, lists every problem it finds, and passes a
#    file that follows the previous release;
# 4. with no previous release, code 1 and any major.minor.patch pass;
# 5. --fetch fills both files through gh, and a gh that fails exits 2.
# Pure host test; needs git, jq, python3, and unzip.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
CHECK="$SCRIPT_DIR/check_next_release.sh"

# Run from a pre-commit hook, git exports GIT_INDEX_FILE and the other
# repository-local variables; `git commit <path>` makes it an absolute path to
# this repository's commit index, so `git -C "$repo" add` would rewrite that
# index. githooks(5): clear them before driving the scratch repositories.
mapfile -t git_local_vars < <(git rev-parse --local-env-vars)
unset "${git_local_vars[@]}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
repo="$work/repo"
remote="$work/remote.git"
cert="$(printf 'a%.0s' {1..64})"

git init -q "$repo"
mkdir -p "$repo/android/app/src/main"
commit() { # SUBJECT: change app code and commit it
    printf '%s\n' "$1" >>"$repo/android/app/src/main/code.txt"
    git -C "$repo" add -A
    git -C "$repo" -c user.name=t -c user.email=t@t commit -q -m "$1"
}
commit "fix: the first release"
previous_commit="$(git -C "$repo" rev-parse HEAD)"
commit "fix: after the release"
git init -q --bare "$remote"
git -C "$repo" push -q "$remote" "$previous_commit:refs/tags/r47zen-v0.1.14"

cat >"$work/releases.json" <<'EOF'
[{"tag_name": "r47zen-v0.1.14", "draft": false, "prerelease": false,
  "body": "- Release tag r47zen-v0.1.14\n- Android version 0.1.14 (3)\n"}]
EOF
printf '[]\n' >"$work/none.json"
evidence() { # DIR METADATA: DIR holds one evidence archive with METADATA
    rm -rf "$1" && mkdir -p "$1"
    printf '%s' "$2" >"$1/BUILD-METADATA.txt"
    # zipfile's command line stores the file under its own name.
    python3 -I -m zipfile -c "$1/r47zen_0.1.14_aaaaaaaa_bbbbbbbb_apk-packaging-evidence.zip" \
        "$1/BUILD-METADATA.txt"
    rm "$1/BUILD-METADATA.txt"
}
evidence "$work/evidence" "artifact_signing_cert_sha256=$cert
android_source_commit=$previous_commit"
mkdir -p "$work/empty"

# run CODE NAME [ARG...]: the check on a defaults file with CODE and NAME;
# stdout to $work/out, stderr to $work/err, and the exit status in $status.
run() {
    printf 'R47_DEFAULT_ANDROID_VERSION_CODE=%s\nR47_DEFAULT_ANDROID_VERSION_NAME=%s\n' "$1" "$2" >"$work/defaults"
    shift 2
    status=0
    bash "$CHECK" --defaults "$work/defaults" --repo "$repo" --remote "$remote" "$@" \
        >"$work/out" 2>"$work/err" || status=$?
}
release() { # CODE NAME [ARG...]: a release dispatch that confirms CODE and NAME
    local code="$1" name="$2"
    shift 2
    run "$code" "$name" --releases-json "$work/releases.json" --evidence-dir "$work/evidence" \
        --confirm-code "$code" --confirm-version "$name" "$@"
}
refused() { # WHAT MESSAGE: the last run exited 1 with MESSAGE in its stderr
    [ "$status" -eq 1 ] && grep -qF -- "$2" "$work/err" ||
        contract_fail "$1: expected exit 1 and '$2', got exit $status:" "$(cat "$work/err")"
}

# --- 1. passes ---------------------------------------------------------------
release 4 0.1.15
[ "$status" -eq 0 ] || contract_fail "the next release was refused:" "$(cat "$work/err")"
expected="version_code=4
version_name=0.1.15
release_tag=r47zen-v0.1.15
release_title=R47 Zen 0.1.15
previous_release_tag=r47zen-v0.1.14
previous_signing_cert_sha256=$cert"
[ "$(cat "$work/out")" = "$expected" ] ||
    contract_fail "the next release's outputs are wrong:" "$(diff <(echo "$expected") "$work/out" || true)"
release 3 0.1.14 --allow-overwrite true
[ "$status" -eq 0 ] && grep -qx 'release_tag=r47zen-v0.1.14' "$work/out" ||
    contract_fail "a re-cut of the previous release was refused:" "$(cat "$work/err")"

# --- 2. refusals, as the release page words them --------------------------------------
run 4 0.1.15 --releases-json "$work/releases.json" --evidence-dir "$work/evidence" \
    --confirm-code 5 --confirm-version 0.1.15
refused "a typed code that is not the file's" "says R47_DEFAULT_ANDROID_VERSION_CODE=4, confirm_version_code says 5."
run 4 0.1.15 --releases-json "$work/releases.json" --evidence-dir "$work/evidence" \
    --confirm-code 4 --confirm-version 0.1.16
refused "a typed version that is not the file's" "says R47_DEFAULT_ANDROID_VERSION_NAME=0.1.15, confirm_version says 0.1.16."
release abc 0.1.15
refused "a code that is no number" "R47_DEFAULT_ANDROID_VERSION_CODE must be a positive integer, got 'abc'."
release 0 0.1.15
refused "code 0" "R47_DEFAULT_ANDROID_VERSION_CODE must be greater than zero."
release 2026100903 0.1.15
refused "a date as the code" "R47_DEFAULT_ANDROID_VERSION_CODE 2026100903 is above 100000;"
release 100001 0.1.15
refused "a code one above the cap" "R47_DEFAULT_ANDROID_VERSION_CODE 100001 is above 100000;"
# Bash's arithmetic wraps at 64 bits: 2^64 + 4 would read as 4, the next code,
# so the length is checked before the value.
release 18446744073709551620 0.1.15
refused "a code that wraps to the next one" "R47_DEFAULT_ANDROID_VERSION_CODE 18446744073709551620 is above 100000;"
release 4 0.1
refused "a name that is not major.minor.patch" "R47_DEFAULT_ANDROID_VERSION_NAME '0.1' is not major.minor.patch."
release 5 0.1.15
refused "a code that skips one" "R47_DEFAULT_ANDROID_VERSION_CODE must be 4 (previous production release used 3), got 5."
release 4 0.2.0
refused "a MINOR step with no feature" "the release takes the PATCH step, 0.1.15, not 0.2.0."
release 3 0.1.14 --allow-overwrite true --play-track internal
refused "a re-cut sent to Play" "allow_overwrite=true re-cuts version code 3, which Play refuses to take twice;"
release 3 0.1.15 --allow-overwrite true
refused "a re-cut under a new version" "allow_overwrite=true re-cuts r47zen-v0.1.14, so the version must stay 0.1.14, not 0.1.15."
git -C "$repo" push -q "$remote" "HEAD:refs/tags/r47zen-v0.1.15"
release 4 0.1.15
refused "a tag that exists" "Release tag r47zen-v0.1.15 already exists; refusing to overwrite a published release."
git -C "$repo" push -q "$remote" ":refs/tags/r47zen-v0.1.15"
release 4 0.1.15 --remote "$work/no-such-remote"
refused "a tag check that cannot reach the remote" "Could not determine whether r47zen-v0.1.15 exists (git ls-remote exit"
release 4 0.1.15 --evidence-dir "$work/empty"
refused "no evidence on the previous release" "Expected one APK evidence archive on r47zen-v0.1.14, found 0."
evidence "$work/two" "artifact_signing_cert_sha256=$cert
android_source_commit=$previous_commit"
cp "$work/two/"*.zip "$work/two/r47zen-aaaaaaaa-bbbbbbbb-release-apk-packaging-evidence.zip"
release 4 0.1.15 --evidence-dir "$work/two"
refused "two evidence archives" "Expected one APK evidence archive on r47zen-v0.1.14, found 2."
evidence "$work/nocert" "android_source_commit=$previous_commit"
release 4 0.1.15 --evidence-dir "$work/nocert"
refused "evidence with no certificate" "The APK evidence of r47zen-v0.1.14 records no signing certificate"
evidence "$work/nocommit" "artifact_signing_cert_sha256=$cert"
release 4 0.1.15 --evidence-dir "$work/nocommit"
refused "evidence with no commit" "The APK evidence of r47zen-v0.1.14 records no android_source_commit"

# --- 3. --warn ---------------------------------------------------------------
run 5 0.2.0 --releases-json "$work/releases.json" --evidence-dir "$work/evidence" --warn
[ "$status" -eq 1 ] && [ "$(wc -l <"$work/out")" -eq 2 ] &&
    grep -qF "must be 4 (previous production release used 3), got 5." "$work/out" &&
    grep -qF "the release takes the PATCH step, 0.1.15, not 0.2.0." "$work/out" ||
    contract_fail "--warn did not list both problems of a file with a wrong code and version:" "$(cat "$work/out" "$work/err")"
run 4 0.1.15 --releases-json "$work/releases.json" --evidence-dir "$work/evidence" --warn
[ "$status" -eq 0 ] && [ ! -s "$work/out" ] ||
    contract_fail "--warn flagged a file that follows the previous release:" "$(cat "$work/out" "$work/err")"
run 4 0.1.15 --releases-json "$work/releases.json" --evidence-dir "$work/evidence"
[ "$status" -eq 2 ] || contract_fail "a release check with no typed confirmation ran."

# --- 4. no previous release --------------------------------------------------
run 1 0.3.0 --releases-json "$work/none.json" --evidence-dir "$work/empty" \
    --confirm-code 1 --confirm-version 0.3.0
[ "$status" -eq 0 ] && grep -qx 'previous_release_tag=' "$work/out" ||
    contract_fail "the first release was refused:" "$(cat "$work/err")"
run 2 0.3.0 --releases-json "$work/none.json" --evidence-dir "$work/empty" \
    --confirm-code 2 --confirm-version 0.3.0
refused "a first release that is not code 1" "R47_DEFAULT_ANDROID_VERSION_CODE must be 1 (previous production release used 0), got 2."

# --- 5. --fetch -------------------------------------------------------------
# A stand-in gh serves the fixtures: the release list, and the evidence of the
# tag it is asked for. With GH_FAIL set it fails, as an outage does.
mkdir -p "$work/bin"
cat >"$work/bin/gh" <<GH
#!/bin/bash
[ -z "\${GH_FAIL:-}" ] || exit 1
case "\$1 \$2" in
    "api repos/owner/r47zen/releases?per_page=100") cat "$work/releases.json" ;;
    "release download")
        [ "\$3" = r47zen-v0.1.14 ] || exit 1
        cp "$work/evidence/"*.zip "\${@: -1}"
        ;;
    *) exit 1 ;;
esac
GH
chmod +x "$work/bin/gh"
fetched() {
    run 4 0.1.15 --fetch owner/r47zen --releases-json "$work/fetched.json" \
        --evidence-dir "$work/fetched" --warn
}
PATH="$work/bin:$PATH" fetched
[ "$status" -eq 0 ] && cmp -s "$work/fetched.json" "$work/releases.json" &&
    [ "$(find "$work/fetched" -name '*.zip' | wc -l)" -eq 1 ] ||
    contract_fail "--fetch did not fetch the release list and the previous release's evidence:" "$(cat "$work/out" "$work/err")"
GH_FAIL=1 PATH="$work/bin:$PATH" fetched
[ "$status" -eq 2 ] && [ ! -s "$work/out" ] ||
    contract_fail "a failed fetch was not exit 2 with no problem listed (exit $status):" "$(cat "$work/out" "$work/err")"

contract_pass "check_next_release.sh passes the next release and a re-cut, refuses each case of the release page's table with its message, --warn lists every problem, and a failed fetch checks nothing."
