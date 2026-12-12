#!/bin/bash
# Regenerate android/gradle/verification-metadata.xml, the SHA-256 of every
# artifact the Gradle build resolves, after a dependency or plugin bump.
#
# Gradle checks each artifact it resolves against this file, from the network or
# from a cache, and fails on any it lacks or that differs: a pin names
# coordinates, this names content. A bump therefore needs this run and
# its diff in the same commit, Dependabot's Gradle pull requests included, since
# Dependabot does not write the file.
#
# AGP resolves some configurations (lint, aapt2, the kover and detekt tools) only
# while their tasks run, so the file is written by running the tasks CI runs, in
# both test build types, not by `help`. The native build resolves nothing from a
# repository, so the runs exclude its top-level tasks, but AGP's per-ABI CMake
# tasks (configureCMakeRelWithDebInfo[arm64-v8a] and the rest) still run: the
# tree must be staged first, by prepare_native_build_inputs.sh or a build, and
# the NDK installed. The file is started empty, so versions a bump retired drop
# out. Review the diff: Gradle records whatever the repositories serve at this
# moment.
#
# generateThirdPartySpdx, which every build that merges assets runs, reads this file for
# each runtime module's SHA-256, and Gradle writes the file only when a build
# ends; the release unit tests read the inventory that task packages. A seed run
# therefore builds the release APK with that task skipped, which resolves every
# runtime module, and the two runs after it start from the file it wrote, run
# the task, and add what they resolve to that file. The task skips itself in a
# run that writes this file from nothing; app/build.gradle says why -x cannot
# exclude it.
#
# It runs in an empty Gradle user home, as a fresh runner starts: a warm local
# cache made Gradle resolve a platform's .pom where a clean one fetches its
# .module, and the release lane, which restores no cache, failed on the file a
# warm generation had left out. The home is one fixed directory in /tmp, not a
# mktemp one: the EXIT trap cannot run in a run that is SIGKILLed or whose VM
# dies, and where /tmp is a tmpfs, as on WSL, each such run left its own 1.7 GB
# home in RAM, until a few of them took WSL down. Each run now removes what the
# last one left before it starts, so at most one home exists, and a reboot
# clears it. It stays in /tmp: on WSL the home directory is a virtual disk that
# grows with what is written to it and does not shrink when it is deleted. Two
# runs cannot share it at once; two runs in one checkout already could not,
# since both write the same metadata file.
#
# aapt2 is resolved per host OS. This file holds the Linux one, which every lane
# and this repo's maintainer use; a build on macOS or Windows needs
# --dependency-verification lenient until its classifier is added.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_DIR="$SCRIPT_DIR/../../android"
METADATA="$ANDROID_DIR/gradle/verification-metadata.xml"

skip_native=(
    -x prepareStagedNativeInputs
    -x externalNativeBuildDebug -x externalNativeBuildRelease
    -x buildCMakeDebug -x buildCMakeRelWithDebInfo
    -x configureCMakeDebug -x configureCMakeRelWithDebInfo
)

GRADLE_USER_HOME="/tmp/r47zen-dependency-verification-gradle-home-$(id -u)"
export GRADLE_USER_HOME
# The daemon a run starts outlives it and writes into this home, and --stop
# returns before the daemon has exited. A home a failed rm left held one file,
# caches/modules-2/gc.properties, written while rm ran, and the regeneration
# exited 1 on a clean run. Each daemon's log is named after its pid, so wait for
# every one to exit, for up to 30 s, before the rm. A home a killed run left can
# hold a wrapper distribution unpacked only in part, so a failed --stop must not
# end the script before the rm.
remove_gradle_home() {
    local log pid tries
    if [ -d "$GRADLE_USER_HOME/daemon" ]; then
        "$ANDROID_DIR/gradlew" -p "$ANDROID_DIR" --stop >/dev/null || true
        for log in "$GRADLE_USER_HOME"/daemon/*/daemon-*.out.log; do
            [ -e "$log" ] || continue
            pid="${log##*/daemon-}"
            pid="${pid%.out.log}"
            tries=0
            while kill -0 "$pid" 2>/dev/null && [ "$tries" -lt 300 ]; do
                sleep 0.1
                tries=$((tries + 1))
            done
        done
    fi
    rm -rf "$GRADLE_USER_HOME"
}
remove_gradle_home
# Without -p: a path something made again after the rm stops the run here.
mkdir -m 700 "$GRADLE_USER_HOME"
trap remove_gradle_home EXIT

release_properties=(
    -Pr47.testBuildType=release -Pr47.includeProgramLoadTestBridge=true
    -Pr47.includeInstrumentationHost=true -Pr47.releaseMinify=false
    -Pr47.releaseShrinkResources=false
)

cd "$ANDROID_DIR"
rm -f "$METADATA"
./gradlew --console=plain --write-verification-metadata sha256 \
    "${release_properties[@]}" \
    :app:assembleRelease \
    "${skip_native[@]}"
./gradlew --console=plain --write-verification-metadata sha256 \
    "${release_properties[@]}" \
    lint :app:assembleRelease :app:bundleRelease :app:assembleReleaseAndroidTest \
    :app:testReleaseUnitTest :app:koverXmlReportRelease :app:assembleDebug \
    "${skip_native[@]}"
./gradlew --console=plain --write-verification-metadata sha256 \
    -Pr47.testBuildType=debug \
    :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:detektMain :app:detektTest \
    "${skip_native[@]}"

echo "Wrote $(grep -c '<component ' "$METADATA") components to ${METADATA#"$SCRIPT_DIR/../../"}; review the diff before committing."
