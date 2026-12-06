#!/bin/bash
# Decide whether an android-ci run builds, and whether it publishes the commit
# pair's -dev release, and name that build.
#
# A run builds unless the pair's -dev release already carries its APK: then no
# upstream or overlay commit moved since the last publish, and the run has
# nothing new to build or test; ci-required reports a skipped run green. A
# release with no APK is a publish canceled between creating the release and
# uploading the asset, which the next run must redo. A manual dispatch always
# builds. --published-apks is the APK count `gh release view <tag> --json
# assets` gave, written by the caller; empty means the call failed or the tag
# does not exist, and either builds, so an outage costs a run and never skips
# one.
#
# A run that builds on main, from a push, the schedule, or a dispatch, publishes:
# the -dev release is the only proof android-release accepts for a pair, so
# every check that guards what a release ships runs on exactly these runs.
#
# A dev build is a SemVer pre-release of the next production release, which
# the defaults file names: <version>-<run>.<attempt>, with the run number as its
# version code, which only goes up. Gradle appends -<run>.<attempt>, so the base
# must be a bare major.minor.patch.
#
# Prints should_run, publishes, dev_version_code, dev_version_name, dev_version,
# and dev_build_token as key=value lines for $GITHUB_OUTPUT, and the reason on
# stderr; exits 1 on a version name that is not major.minor.patch.

set -Eeuo pipefail

usage() {
    cat <<'EOF'
Usage:
    scripts/android/decide_dev_build.sh --event <event name> --ref <git ref>
      --published-apks <count or empty> --defaults <file>
      --run-number <n> --run-attempt <n>
EOF
}

event=""
ref=""
published_apks=""
defaults_file=""
run_number=""
run_attempt=""
while [[ $# -gt 0 ]]; do
    case "$1" in
        --event | --ref | --published-apks | --defaults | --run-number | --run-attempt)
            [[ $# -ge 2 ]] || {
                echo "$1 takes a value." >&2
                exit 2
            }
            case "$1" in
                --event) event="$2" ;;
                --ref) ref="$2" ;;
                --published-apks) published_apks="$2" ;;
                --defaults) defaults_file="$2" ;;
                --run-number) run_number="$2" ;;
                --run-attempt) run_attempt="$2" ;;
            esac
            shift 2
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
if [[ -z "$event" || -z "$ref" || ! -f "$defaults_file" ||
    ! "$run_number" =~ ^[1-9][0-9]*$ || ! "$run_attempt" =~ ^[1-9][0-9]*$ ]]; then
    usage >&2
    exit 2
fi

dev_version_name="$(sed -n 's/^R47_DEFAULT_ANDROID_VERSION_NAME=//p' "$defaults_file")"
if [[ ! "$dev_version_name" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]]; then
    echo "R47_DEFAULT_ANDROID_VERSION_NAME must be major.minor.patch. Got: '$dev_version_name'" >&2
    exit 1
fi

if [[ "$event" == workflow_dispatch ]]; then
    echo "Manual dispatch: building whether or not the pair's -dev release exists." >&2
    should_run=true
elif [[ "$published_apks" =~ ^[1-9][0-9]*$ ]]; then
    echo "The pair's -dev release already carries its APK: no new upstream or overlay commit since the last publish. Skipping the build, test, and publish lanes." >&2
    should_run=false
else
    echo "No published APK for the pair yet: building a new artifact." >&2
    should_run=true
fi

publishes=false
if [[ "$should_run" == true && "$ref" == refs/heads/main ]] &&
    [[ "$event" == push || "$event" == schedule || "$event" == workflow_dispatch ]]; then
    publishes=true
fi

printf 'should_run=%s\n' "$should_run"
printf 'publishes=%s\n' "$publishes"
printf 'dev_version_code=%s\n' "$run_number"
printf 'dev_version_name=%s\n' "$dev_version_name"
printf 'dev_version=%s-%s.%s\n' "$dev_version_name" "$run_number" "$run_attempt"
printf 'dev_build_token=%s.%s\n' "$run_number" "$run_attempt"
