#!/bin/bash
# Check the next release's numbers, the version code and name in
# android/r47-defaults.properties, against the previous production release.
# android-release.yml refuses a release that fails here before anything builds;
# android-ci.yml runs it with --warn on every push to main, so a forgotten
# "open the next release" commit shows at push time instead of at release time.
# The release page's refusal table lists the messages.
#
# The checks read only files: --releases-json is what `gh api
# repos/<repo>/releases?per_page=100` returns, and --evidence-dir holds what `gh
# release download <previous tag> --pattern '*apk-packaging-evidence.zip'`
# wrote, nothing when there is no previous release. --fetch <repo> runs those two
# calls first, as both workflows do; run_next_release_contract.sh feeds files.
#
# In order: the code is a positive counter at or below 100000; the name is
# major.minor.patch; the code is the previous production release's plus one;
# the previous release has one APK evidence archive, and it records the
# certificate the release was signed with and the r47zen commit it was built
# from; the name takes the step check_release_version.sh requires. Play's
# ceiling is 2100000000 and a code can never be lowered or reused, so a
# date-shaped code (2026100903 was uploaded once, and that app entry had to be
# deleted) burns the range in one dispatch; resolve_previous_release.sh skips
# codes above the cap, which belong to the retired date scheme.
#
# A release, without --warn, also needs the dispatch's typed confirmation to be
# the file's numbers, and refuses a tag that exists, unless --allow-overwrite
# re-cuts the previous release: the same code and name, with play track none,
# because Play takes a code once across every track.
#
# Without --warn the first refusal goes to stderr and the exit is 1; a pass
# prints version_code, version_name, release_tag, release_title,
# previous_release_tag, and previous_signing_cert_sha256 as key=value lines for
# $GITHUB_OUTPUT. With --warn each problem is one line on stdout and the exit is
# 1 when there is one. Exit 2 is a check that could not run: a bad argument, or
# a fetch that failed.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION_CODE_CAP=100000

usage() {
    cat <<'EOF'
Usage:
    scripts/android/check_next_release.sh --defaults <file> --releases-json <file>
      --evidence-dir <dir> [--fetch <owner/repo>] [--repo <dir>] [--head <rev>]
      ( --warn | --confirm-code <code> --confirm-version <name>
        [--allow-overwrite true|false] [--play-track <track>] [--remote <remote>] )
EOF
}

defaults_file=""
releases_json=""
evidence_dir=""
repo="."
head_rev="HEAD"
warn=false
confirm_code=""
confirm_version=""
allow_overwrite=false
play_track=none
remote=origin
fetch_repo=""
while [[ $# -gt 0 ]]; do
    case "$1" in
        --defaults | --releases-json | --evidence-dir | --repo | --head | --confirm-code | \
            --confirm-version | --allow-overwrite | --play-track | --remote | --fetch)
            [[ $# -ge 2 ]] || {
                echo "$1 takes a value." >&2
                exit 2
            }
            case "$1" in
                --defaults) defaults_file="$2" ;;
                --releases-json) releases_json="$2" ;;
                --evidence-dir) evidence_dir="$2" ;;
                --repo) repo="$2" ;;
                --head) head_rev="$2" ;;
                --confirm-code) confirm_code="$2" ;;
                --confirm-version) confirm_version="$2" ;;
                --allow-overwrite) allow_overwrite="$2" ;;
                --play-track) play_track="$2" ;;
                --remote) remote="$2" ;;
                --fetch) fetch_repo="$2" ;;
            esac
            shift 2
            ;;
        --warn)
            warn=true
            shift
            ;;
        --help | -h)
            usage
            exit 0
            ;;
        *)
            echo "Unknown argument: $1" >&2
            usage >&2
            exit 2
            ;;
    esac
done
# A fetch that fails checked nothing: exit 2, which --warn does not report as a
# problem with the file.
if [[ -n "$fetch_repo" && -n "$releases_json" && -n "$evidence_dir" ]]; then
    mkdir -p "$evidence_dir"
    gh api "repos/${fetch_repo}/releases?per_page=100" >"$releases_json" || {
        echo "Could not list the releases of ${fetch_repo}." >&2
        exit 2
    }
    fetch_tag="$(bash "$SCRIPT_DIR/resolve_previous_release.sh" \
        --releases-json "$releases_json" --cap "$VERSION_CODE_CAP" | sed -n 's/^previous_tag=//p')"
    if [[ -n "$fetch_tag" ]]; then
        gh release download "$fetch_tag" --repo "$fetch_repo" \
            --pattern '*apk-packaging-evidence.zip' --dir "$evidence_dir" || {
                echo "Could not download the APK evidence of ${fetch_tag}." >&2
                exit 2
            }
    fi
fi
if [[ ! -f "$defaults_file" || ! -f "$releases_json" || ! -d "$evidence_dir" ]]; then
    usage >&2
    exit 2
fi
if [[ "$warn" == false && (-z "$confirm_code" || -z "$confirm_version") ]]; then
    echo "A release check needs --confirm-code and --confirm-version; --warn checks the file alone." >&2
    exit 2
fi

found=false
# A refusal stops a release at once; a warning is listed and the check goes on.
problem() {
    if [[ "$warn" == true ]]; then
        printf '%s\n' "$1"
        found=true
        return 0
    fi
    printf '%s\n' "$1" >&2
    exit 1
}

version_code="$(sed -n 's/^R47_DEFAULT_ANDROID_VERSION_CODE=//p' "$defaults_file")"
version_name="$(sed -n 's/^R47_DEFAULT_ANDROID_VERSION_NAME=//p' "$defaults_file")"
if [[ "$warn" == false ]]; then
    if [[ "$confirm_code" != "$version_code" ]]; then
        problem "${defaults_file} says R47_DEFAULT_ANDROID_VERSION_CODE=${version_code}, confirm_version_code says ${confirm_code}."
    fi
    if [[ "$confirm_version" != "$version_name" ]]; then
        problem "${defaults_file} says R47_DEFAULT_ANDROID_VERSION_NAME=${version_name}, confirm_version says ${confirm_version}."
    fi
fi

code_is_counter=false
if [[ ! "$version_code" =~ ^[0-9]+$ ]]; then
    problem "R47_DEFAULT_ANDROID_VERSION_CODE must be a positive integer, got '${version_code}'."
elif ((10#$version_code < 1)); then
    problem "R47_DEFAULT_ANDROID_VERSION_CODE must be greater than zero."
elif [[ ${#version_code} -gt 6 ]] || ((10#$version_code > VERSION_CODE_CAP)); then
    problem "R47_DEFAULT_ANDROID_VERSION_CODE $version_code is above $VERSION_CODE_CAP; it must be a small counter (previous production release plus one), not a date."
else
    code_is_counter=true
fi
if [[ ! "$version_name" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]]; then
    problem "R47_DEFAULT_ANDROID_VERSION_NAME '${version_name}' is not major.minor.patch."
fi

previous="$(bash "$SCRIPT_DIR/resolve_previous_release.sh" \
    --releases-json "$releases_json" --cap "$VERSION_CODE_CAP")"
previous_code="$(sed -n 's/^previous_code=//p' <<<"$previous")"
previous_tag="$(sed -n 's/^previous_tag=//p' <<<"$previous")"
previous_name="$(sed -n 's/^previous_name=//p' <<<"$previous")"
expected_code=$((previous_code + 1))

recut=false
if [[ "$code_is_counter" == true ]]; then
    if [[ "$warn" == false && "$allow_overwrite" == true ]] && ((10#$version_code == previous_code)); then
        # Play takes a version code once, across every track, so a re-cut that
        # keeps the code cannot reach Play; when the first cut never went there
        # either, the GitHub release would still change bytes under a code Play
        # may later receive for different ones.
        if [[ "$play_track" != none ]]; then
            problem "allow_overwrite=true re-cuts version code $version_code, which Play refuses to take twice; re-run with play_track=none, or release version code $expected_code."
        fi
        echo "allow_overwrite=true: re-cutting version code $version_code for GitHub only." >&2
        recut=true
    elif ((10#$version_code != expected_code)); then
        problem "R47_DEFAULT_ANDROID_VERSION_CODE must be $expected_code (previous production release used $previous_code), got $version_code."
    fi
fi

# The certificate the previous release was signed with tells the release notes
# when this release cannot update its installs, and its commit is where the
# version check diffs from. Fail closed: a release that cannot answer these
# would publish without the notice it may need, or with an unchecked version.
# The pattern matches the evidence of both name forms,
# r47zen-<u8>-<s8>-release-apk-packaging-evidence.zip and
# r47zen_<version>_<u8>_<s8>_apk-packaging-evidence.zip.
previous_cert=""
previous_commit=""
evidence_ok=true
if [[ -n "$previous_tag" ]]; then
    shopt -s nullglob
    zips=("$evidence_dir"/*apk-packaging-evidence.zip)
    shopt -u nullglob
    if [[ "${#zips[@]}" -ne 1 ]]; then
        problem "Expected one APK evidence archive on ${previous_tag}, found ${#zips[@]}."
        evidence_ok=false
    else
        metadata="$(unzip -p "${zips[0]}" BUILD-METADATA.txt 2>/dev/null || true)"
        previous_cert="$(sed -n 's/^artifact_signing_cert_sha256=//p' <<<"$metadata")"
        previous_commit="$(sed -n 's/^android_source_commit=//p' <<<"$metadata")"
        if [[ ! "$previous_cert" =~ ^[0-9a-f]{64}$ ]]; then
            problem "The APK evidence of ${previous_tag} records no signing certificate ('${previous_cert}')."
        fi
        if [[ ! "$previous_commit" =~ ^[0-9a-f]{40}$ ]]; then
            problem "The APK evidence of ${previous_tag} records no android_source_commit ('${previous_commit}')."
            evidence_ok=false
        fi
    fi
    [[ "$warn" == true ]] || echo "previous production release ${previous_tag} was signed by ${previous_cert}." >&2
fi

if [[ "$recut" == true ]]; then
    # A re-cut republishes the previous release under its own tag.
    if [[ "$version_name" != "$previous_name" ]]; then
        problem "allow_overwrite=true re-cuts ${previous_tag}, so the version must stay ${previous_name}, not ${version_name}."
    fi
elif [[ "$evidence_ok" == true ]]; then
    # Every release gets a new major.minor.patch: MINOR with PATCH 0 when a
    # feature changed app code since the previous release, PATCH otherwise
    # (android/docs/dev/writing.md#version-numbers).
    if ! version_check="$(bash "$SCRIPT_DIR/check_release_version.sh" \
        --version "$version_name" --previous-version "$previous_name" \
        --previous-commit "$previous_commit" --head "$head_rev" --repo "$repo" 2>&1)"; then
        problem "$(grep -v -e '^app_changed=' -e '^expected=' <<<"$version_check" | paste -sd ' ' -)"
    fi
fi

if [[ "$warn" == true ]]; then
    [[ "$found" == false ]]
    exit
fi

# A tag that exists is a published release: the publish builds the latest
# upstream HEAD and overwrites files, so a second run with the same version
# would replace its signed bytes with a different core under the same tag.
release_tag="r47zen-v${version_name}"
if [[ "$allow_overwrite" != true ]]; then
    # ls-remote exits 0 when the tag exists and 2 when it does not; anything
    # else is a network or auth error, which must not open the overwrite gate.
    ls_remote_status=0
    git -C "$repo" ls-remote --exit-code --tags "$remote" "refs/tags/${release_tag}" >/dev/null 2>&1 ||
        ls_remote_status=$?
    if [[ "$ls_remote_status" -eq 0 ]]; then
        problem "Release tag ${release_tag} already exists; refusing to overwrite a published release. Re-run with allow_overwrite=true only for a deliberate re-cut."
    elif [[ "$ls_remote_status" -ne 2 ]]; then
        problem "Could not determine whether ${release_tag} exists (git ls-remote exit ${ls_remote_status}); refusing to proceed rather than risk overwriting a published release."
    fi
else
    echo "allow_overwrite=true: proceeding even if ${release_tag} already exists." >&2
fi
echo "version code $version_code follows previous production release $previous_code." >&2

printf 'version_code=%s\n' "$version_code"
printf 'version_name=%s\n' "$version_name"
printf 'release_tag=%s\n' "$release_tag"
printf 'release_title=R47 Zen %s\n' "$version_name"
printf 'previous_release_tag=%s\n' "$previous_tag"
printf 'previous_signing_cert_sha256=%s\n' "$previous_cert"
