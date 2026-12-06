#!/bin/bash
# Prove :app:checkLibraryMinSdk fails on a library that needs more than the app's
# minSdk, on each classpath it guards.
#
# The task holds every library on the release and instrumented-test runtime
# classpaths to the app's minSdk; AGP's manifest merger already refuses such a
# library on the first and merges it into the test APK without a word. This
# builds an AAR whose manifest asks for minSdk 26, adds it to one classpath at
# a time through a Gradle init script, so the tree is untouched, and requires
# the task to fail naming it. Then the task must pass on the real classpaths.
# Extra arguments go to every Gradle run.
#
# Needs the Android Gradle build; no device, no staged native tree. Exits 1 when
# the task passes a seeded library or fails the real ones.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_DIR="$(cd "$SCRIPT_DIR/../../android" && pwd)"

fail() {
    echo "FAIL: $*" >&2
    exit 1
}

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

mkdir -p "$work/aar"
printf '%s\n' '<?xml version="1.0" encoding="utf-8"?>' \
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.example.seeded">' \
    '    <uses-sdk android:minSdkVersion="26" />' '</manifest>' >"$work/aar/AndroidManifest.xml"
: >"$work/aar/R.txt"
python3 - "$work/aar" "$work/seeded-minsdk26.aar" <<'PY'
import pathlib
import sys
import zipfile

source, target = pathlib.Path(sys.argv[1]), sys.argv[2]
with zipfile.ZipFile(target, "w") as aar:
    aar.write(source / "AndroidManifest.xml", "AndroidManifest.xml")
    aar.write(source / "R.txt", "R.txt")
    aar.writestr("classes.jar", b"PK\x05\x06" + bytes(18))  # an empty jar
PY

cd "$ANDROID_DIR"
for configuration in implementation androidTestImplementation; do
    cat >"$work/seed.gradle" <<EOF
allprojects {
    afterEvaluate { project ->
        if (project.path == ':app') {
            project.dependencies.add('$configuration', project.files('$work/seeded-minsdk26.aar'))
        }
    }
}
EOF
    status=0
    ./gradlew :app:checkLibraryMinSdk -I "$work/seed.gradle" --no-configuration-cache "$@" \
        >"$work/out" 2>&1 || status=$?
    if [ "$status" -eq 0 ] || ! grep -q 'org.example.seeded asks for minSdk 26' "$work/out"; then
        tail -20 "$work/out" >&2
        fail "checkLibraryMinSdk passed a library that needs minSdk 26 on $configuration (exit $status)."
    fi
    echo "OK: checkLibraryMinSdk refuses a library that needs minSdk 26 on $configuration."
done

./gradlew :app:checkLibraryMinSdk "$@" >"$work/out" 2>&1 || {
    tail -20 "$work/out" >&2
    fail "checkLibraryMinSdk fails on the real classpaths."
}
echo "OK: $(cat app/build/reports/library-min-sdk.txt)"
