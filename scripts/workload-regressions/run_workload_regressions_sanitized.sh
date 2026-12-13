#!/bin/bash

# Sanitized host workload regression lane. Runs the imported .p47 workload
# corpus through the same staged-core-plus-bridge host build as
# run_workload_regressions.sh, compiled under AddressSanitizer and
# UndefinedBehaviorSanitizer, so the richest behavioral corpus in the repo
# executes against a memory and undefined-behavior adversary instead of only the
# graph-solver crash path.
#
# AddressSanitizer is the hard gate: a memory error aborts the fixture process,
# which the inner lane reports as a fixture failure and the run propagates as a
# non-zero exit. UndefinedBehaviorSanitizer runs alongside in recoverable report
# mode (no -fno-sanitize-recover; halt_on_error=0) because the upstream-owned C47
# core trips portable-but-UB constructs this repo cannot fix in src/ (negative
# left shifts in screen.c, byte-offset casts to aligned structs in manage.c);
# UBSan surfaces every such finding for triage without failing on un-ownable
# upstream UB. The alignment check is dropped because the core's single RAM blob
# casts unaligned offsets to aligned structs on every program scan, which is
# pure host-layout noise.
#
# This lane is host-only (no emulator) and slower than the plain lane because
# the sanitized core builds without optimization, so it carries a wider
# per-fixture timeout and its own build directory and binary name to avoid
# clobbering the plain lane. It reuses the inner lane's CFLAGS, timeout, and
# output-path seams rather than duplicating the staged-core build.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

export CFLAGS="${CFLAGS:+$CFLAGS }-fsanitize=address,undefined -fno-sanitize=alignment -fno-omit-frame-pointer"

# AddressSanitizer halts on the first memory error; UndefinedBehaviorSanitizer
# only prints and continues so upstream-owned core UB does not fail the lane.
# Leak detection is off: the C47 core allocates long-lived globals (long
# integers, decNumber contexts) it never frees, so an exit-time leak census would
# fail every fixture on intentional never-freed globals. This lane gates on hard
# memory-safety violations (use-after-free, overflow, bad free) and surfaces UB.
# The dedicated build_graph_crash_harness.sh guards against the graph free-list
# overflow.
export ASAN_OPTIONS="${ASAN_OPTIONS:-abort_on_error=1:halt_on_error=1:detect_leaks=0}"
export UBSAN_OPTIONS="${UBSAN_OPTIONS:-print_stacktrace=1:halt_on_error=0}"

# Two timeouts bound each fixture, and the sanitized lane deliberately orders
# them so the OUTER wall-clock timeout fires first:
#   - the harness-internal per-program deadline maps a non-deterministic
#     overrun to a FATAL exit, so it is scaled well above the outer bound
#     (HOST_WORKLOAD_PROGRAM_TIMEOUT_SCALE) and never governs here;
#   - the outer wall-clock timeout (HOST_WORKLOAD_FIXTURE_TIMEOUT) kills an
#     overrunning process (exit 124/137), which fails the lane.
# Every fixture must end: each ended within 2.5 s under ASan and UBSan on one
# host on upstream 7d89b4833c, SPIRALk's dense plot in 0.21 s and MANSLV2's
# solve in 2.49 s, so a timeout is a hang. A sanitizer fault (ASan abort, exit 134), an oracle mismatch, and a
# stop-plumbing failure (exit 3) fail the lane too.
export HOST_WORKLOAD_PROGRAM_TIMEOUT_SCALE="${HOST_WORKLOAD_PROGRAM_TIMEOUT_SCALE:-20}"
export HOST_WORKLOAD_FIXTURE_TIMEOUT="${HOST_WORKLOAD_FIXTURE_TIMEOUT:-90s}"
export HOST_WORKLOAD_FIXTURE_KILL_AFTER="${HOST_WORKLOAD_FIXTURE_KILL_AFTER:-15s}"
export HOST_WORKLOAD_BUILD_DIR="${HOST_WORKLOAD_BUILD_DIR:-$PROJECT_ROOT/android/build/workload-regressions-host-sanitized}"
export HOST_WORKLOAD_OUTPUT_NAME="${HOST_WORKLOAD_OUTPUT_NAME:-r47-workload-regression-sanitized}"

exec bash "$SCRIPT_DIR/run_workload_regressions.sh" "$@"
