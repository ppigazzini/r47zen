#!/bin/bash
# Run upstream's own test suite as the app builds the core: mini-gmp with the GMP
# names of r47zen/gmp_names.h, CALCMODEL=USER_R47, and the release library's
# compiler and flags. run_upstream_suite_android_config.py, beside this script, does
# the work and says what it checks. android/docs/dev/tests-and-contracts.md, "Upstream Suite On
# The App's Configuration", lists what it catches and what it cannot.
#
# Run it after a release build of the app (build_android.sh in CI, which leaves
# build.sim configured). The environment picks the mode:
# - R47_APP_COMPILE_DB=<db> names the release's compile_commands.json; by default
#   it is the newest arm64 RelWithDebInfo one under android/app/.cxx.
# - R47_SUITE_TARGET=app builds the suite for the release's own target, arm64, and
#   packs it into android/build/upstream-suite-app-target/upstream-suite-app-target.tar.
# - R47_SUITE_RUN=<suite> runs a suite built elsewhere from the project root, where
#   that tar unpacks, and checks it.
# - R47_SUITE_LOG=<log> R47_SUITE_STATUS=<exit status> checks a saved log and builds
#   nothing.
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

exec python3 -I "$SCRIPT_DIR/run_upstream_suite_android_config.py" \
    --root "$PROJECT_ROOT" \
    --app-db "${R47_APP_COMPILE_DB:-}" \
    --log "${R47_SUITE_LOG:-}" \
    --status "${R47_SUITE_STATUS:-1}" \
    --target "${R47_SUITE_TARGET:-host}" \
    --run "${R47_SUITE_RUN:-}"
