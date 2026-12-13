#!/bin/bash
# ThreadSanitizer host workload lane. Runs the imported .p47 workload corpus through
# the same staged-core-plus-bridge host build as run_workload_regressions.sh, under
# ThreadSanitizer. The harness's worker runs each program as the calculator thread
# while the main thread watches it and stops it with keys, the way the app's threads
# meet, so a data race between them, in the glue or in the harness, fails the fixture
# and the run. The watcher reads only the state the worker copies, under a mutex,
# through r47_keys_set_poll_hook, which hal/keys.c calls at every sleep and every
# poll of a running program in a host build, so the harness itself is race-free by
# construction and a race the lane finds is in the glue. TSAN_OPTIONS halts on the
# first report.
#
# Every fixture must end: each ended within 4.8 s under ThreadSanitizer on one host
# on upstream 7d89b4833c, MANSLV2's solve the longest, so a race, a wrong result,
# and a hang, the outer timeout, each fail the lane.
set -Eeuo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
export CFLAGS="${CFLAGS:+$CFLAGS }-fsanitize=thread -g -O1 -fno-omit-frame-pointer"
export LDFLAGS="${LDFLAGS:+$LDFLAGS }-fsanitize=thread"
export TSAN_OPTIONS="${TSAN_OPTIONS:-halt_on_error=1:exitcode=66:report_signal_unsafe=0}"
export HOST_WORKLOAD_PROGRAM_TIMEOUT_SCALE="${HOST_WORKLOAD_PROGRAM_TIMEOUT_SCALE:-20}"
export HOST_WORKLOAD_FIXTURE_TIMEOUT="${HOST_WORKLOAD_FIXTURE_TIMEOUT:-90s}"
export HOST_WORKLOAD_FIXTURE_KILL_AFTER="${HOST_WORKLOAD_FIXTURE_KILL_AFTER:-15s}"
export HOST_WORKLOAD_BUILD_DIR="${HOST_WORKLOAD_BUILD_DIR:-$PROJECT_ROOT/android/build/workload-regressions-host-tsan}"
export HOST_WORKLOAD_OUTPUT_NAME="${HOST_WORKLOAD_OUTPUT_NAME:-r47-workload-regression-tsan}"
# ThreadSanitizer maps its shadow at fixed addresses, which the address-space
# randomization of recent kernels can take, as build_bridge_tsan_harness.sh notes.
if command -v setarch >/dev/null 2>&1 && setarch -R true >/dev/null 2>&1; then
    exec setarch -R bash "$SCRIPT_DIR/run_workload_regressions.sh" "$@"
fi
exec bash "$SCRIPT_DIR/run_workload_regressions.sh" "$@"
