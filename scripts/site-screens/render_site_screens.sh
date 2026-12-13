#!/bin/bash
#
# Render the calculator screens the Pages site shows, one SVG per scene, from the
# upstream core hydrated at the repo root: stage the native inputs, build
# site_screens.c against the staged core and the Android glue on the host, and run
# each scene scenes.txt lists. Then draw the Android calculator, device.svg:
# SiteDeviceSvgTest records the app's replica through its own drawing code, and
# compose_device_svg.sh lays the stack screen in its LCD window. That half needs a
# JDK and the Android SDK, as the app's JVM tests do.
#
# Usage: render_site_screens.sh <output-dir>

set -Eeuo pipefail

if [ "$#" -ne 1 ]; then
    echo "Usage: $0 <output-dir>" >&2
    exit 2
fi
output_dir="$1"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
STAGED_CPP_DIR="$(r47_staged_cpp_dir)"
TRACKED_CPP_DIR="$PROJECT_ROOT/android/app/src/main/cpp"
BUILD_DIR="$PROJECT_ROOT/android/build/site-screens"

mapfile -t SCENES < <(grep -Ev '^[[:space:]]*(#|$)' "$SCRIPT_DIR/scenes.txt")

env -u CC -u CPPFLAGS -u CFLAGS -u LDFLAGS \
    R47_ANDROID_STAGED_CPP_DIR="$STAGED_CPP_DIR" \
    bash "$PROJECT_ROOT/scripts/android/prepare_native_build_inputs.sh" >&2

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/objects" "$output_dir"

JDK_HOME="$(resolve_jdk_home)"

# The app's compile flags and C files, read from its CMakeLists.txt, and GMP.
gmp_prefix="$(r47_host_gmp cc)"
host_flags="$(r47_host_core_flags "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR" "$JDK_HOME" "$gmp_prefix")"
mapfile -t CORE_FLAGS <<<"$host_flags"
host_sources="$(r47_host_core_sources "$TRACKED_CPP_DIR" "$STAGED_CPP_DIR")"
mapfile -t CORE_SOURCES <<<"$host_sources"

COMPILE_FLAGS=("${CORE_FLAGS[@]}" -O1 -pthread
    -DHOST_TOOL_BUILD
    -I"$SCRIPT_DIR"
    -include "$TRACKED_CPP_DIR/r47zen/android_mocks.h")

# One object per source, numbered so that two files of the same name cannot collide,
# compiled in parallel; then one link.
SOURCES=(
    "$SCRIPT_DIR/site_screens.c"
    "$SCRIPT_DIR/site_screen_svg.c"
    "${CORE_SOURCES[@]}"
)
for index in "${!SOURCES[@]}"; do
    printf '%s\0%s\0' "$BUILD_DIR/objects/$index.o" "${SOURCES[$index]}"
done | xargs -0 -n 2 -P "$(detect_job_count)" cc "${COMPILE_FLAGS[@]}" -c -o
cc -pthread "$BUILD_DIR"/objects/*.o "$gmp_prefix/lib/libgmp.a" -lm -o "$BUILD_DIR/r47-site-screens"

# The core prints debug lines to stdout as it draws; keep them out of the log.
for scene in "${SCENES[@]}"; do
    R47_SITE_SCREENS_PROGRAMS="$PROJECT_ROOT/res/PROGRAMS" \
        timeout 60s "$BUILD_DIR/r47-site-screens" "$scene" "$output_dir/$scene.svg" >/dev/null
    echo "Rendered $scene.svg ($(wc -c <"$output_dir/$scene.svg") bytes)." >&2
done

device_svg="$PROJECT_ROOT/android/app/build/site/device.svg"
rm -f "$device_svg"
(cd "$PROJECT_ROOT/android" &&
    ./gradlew --console=plain :app:testDebugUnitTest --rerun \
        --tests 'io.github.ppigazzini.r47zen.SiteDeviceSvgTest') >&2
[ -f "$device_svg" ] || {
    echo "ERROR: SiteDeviceSvgTest wrote no $device_svg" >&2
    exit 1
}
bash "$SCRIPT_DIR/compose_device_svg.sh" "$device_svg" "$output_dir/stack.svg" "$output_dir/device.svg"
echo "Rendered device.svg ($(wc -c <"$output_dir/device.svg") bytes)." >&2
