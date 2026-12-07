# Project And Upstream Contract

This page explains what R47 Zen is, what the upstream C47 project is, what
this repository owns, and where the Android overlay interfaces with
upstream-owned sources and runtime behavior.

Read this page first. The build, Kotlin, JNI, rendering, and CI pages assume
this ownership boundary is already clear.

## At A Glance

- R47 Zen is the independently maintained Android shell and maintainer
  overlay for the R47 variant.
- The authoritative upstream project is the C47 core configured in
  `upstream.source`.
- This repository owns Android-specific Kotlin, JNI, scripts, CI, and docs.
- The upstream project owns the shared calculator core and the upstream-shaped
  root source tree consumed by the Android lane.
- `android/.staged-native/cpp` is a build input root, not a source-of-truth
  root.

## Clean Overlay Checkout Before Hydration

Before hydration, Git tracking keeps the repo-owned overlay paths and excludes
the upstream payload at the repo root.

That tracked clean overlay is `.github/` (workflows and composite actions),
`android/` (the app, its Gradle project, the native glue under
`android/app/src/main/cpp/r47zen/`, these docs, and
`android/r47-defaults.properties`), `scripts/` (build, staging, upstream sync,
and the contract suites), and the tracked root files. The root files are the
ones the `.gitignore` reopen rule admits; `git ls-files | grep -v /` lists
them, `upstream.source`, `AGENTS.md`, and the Python toolchain files among
them.

Maintainer-local ignored paths such as `.venv/` or `upstream.lock` may also
exist in a local workspace, but they are not part of the tracked clean overlay
contract.

## Working Tree After Hydration

After `./scripts/upstream-sync/upstream.sh sync --latest --write-lock`, the
working tree also contains the upstream-shaped root inputs that the Android
overlay consumes.

That hydrated state adds upstream's root, among it `src/`, `dep/`, `res/`,
`docs/`, `tools/`, `subprojects/`, `Makefile`, `meson.build`, and
`meson_options.txt`.
`UPSTREAM_REQUIRED_DIRS` and `UPSTREAM_REQUIRED_FILES` in
`scripts/upstream-sync/upstream.sh` are the paths it checks to decide whether
a checkout is hydrated.

Hydration does not mean the Android build outputs already exist.

`build.sim/` and `android/.staged-native/cpp/` appear later when the Android
build regenerates simulator outputs and stages native compile inputs.

## Hydration And Build State Flow

```mermaid
flowchart LR
    C[Clean tracked overlay checkout]
    U[Upstream C47 project<br/>gitlab.com/rpncalculators/c43.git]
    S[scripts/upstream-sync/upstream.sh]
    H[Hydrated working tree<br/>src dep meson res Makefile tools]
    B[scripts/android/build_android.sh]
    O[Build-only outputs<br/>build.sim and android/.staged-native/cpp]

    C --> S
    U --> S --> H --> B --> O
```

## What This Repository Is

R47 Zen is not a generic Android sample app and not a plain mirror of the
upstream calculator source tree.

It is the independently maintained Android shell, build pipeline, packaging
layer, and maintainer overlay for the R47 calculator variant.

It is not the official upstream Android release channel for C47. Store-facing
names, listing copy, and policy declarations should avoid implying that this
repository speaks for the upstream project team or for the wider R47
community.

Its main responsibilities are:

- the Android app module under `android/`
- the Android-owned native bridge under
  `android/app/src/main/cpp/r47zen`
- repo-only sync, staging, build, packaging, contract, and workload scripts
  under `scripts/`
- GitHub Actions workflow and release plumbing under `.github/`
- maintainer documentation under `android/docs/dev/`

## What The Upstream Project Is

The authoritative upstream project is the C47 calculator core configured in
`upstream.source`.

Current checked-in defaults:

- upstream URL: `https://gitlab.com/rpncalculators/c43.git`
- upstream ref: `HEAD`

`upstream.source` pins no commit on purpose: CI and the release lane resolve the
latest commit on the ref every run, so the project always ships the current
upstream core. Pinning an older commit is a roadblock-only action recorded in
the Git-ignored `upstream.lock`, never in `upstream.source`.

That GitLab path keeps the older `c43` repository name; the upstream project
identifies itself as C47.

For this repository, the upstream project is the owner of the shared calculator
engine, simulator-oriented source tree, core keyboard and menu behavior,
generated native inputs, root Meson build graph, and related root assets used
by the Android lane.

## What This Repository Owns Versus What It Consumes

This repository owns the Android overlay.

Upstream owns the shared calculator behavior.

In practice, that split looks like this:

- repo-owned overlay paths: `android/`, `scripts/`, `.github/`, and the tracked
  root files (`git ls-files | grep -v /`), `upstream.source` among them
- upstream-shaped shared inputs when hydrated: `src/`, `dep/decNumberICU`,
  `meson.build`, `meson_options.txt`, repo-root `res/fonts`, and other root
  build inputs used by the active lane
- build-only Android staged native inputs:
  `android/.staged-native/cpp`

Do not treat the build-only staged tree as a source-of-truth boundary. It is a
compiled-input boundary, not the owner of shared calculator logic.

## Ownership Table

| Surface | Owner | Purpose |
| --- | --- | --- |
| `android/app/src/main/java/io/github/ppigazzini/r47zen` | this repo | Android lifecycle, UI, storage, and shell behavior |
| `android/app/src/main/cpp/r47zen` | this repo | JNI, Android HAL seams, and Android runtime compatibility |
| `scripts/android/` | this repo | Android staging, build, and packaging automation |
| `scripts/upstream-sync/` | this repo | upstream resolution and overlay restore boundary |
| `src/`, `dep/`, `meson.build`, `res/fonts` | upstream when hydrated | shared calculator core and build inputs |
| `android/.staged-native/cpp` | generated build input | Android native compile input only |

## Source zones

Every tracked file under the Kotlin and native main trees, `scripts/`, and
`.github/` has exactly one owning page: the page a change to the file re-reads
in the same commit. A row names a directory and either `all` of it, at any
depth, or a list of file names and single-level globs in it. The most specific
match owns a file: a named file over a glob over a directory, a deeper
directory over a shallower one, so a page that owns a directory needs no row
for each file in it, and a move or a rename edits one row. Check 10 of
`scripts/docs/run_docs_lint.sh` fails a file no row owns, a file two rows own
at the same rank, and an entry that owns no file. The table does not cover
resources, Gradle files, or the test trees; the Kotlin tests are page 08's, and
check 7 holds that page to them.

| directory | files | page |
|---|---|---|
| `.github/` | all | [07](07-ci-and-release-workflow.md) |
| `android/app/src/main/cpp/` | all | [04](04-native-core-and-jni.md) |
| `android/app/src/main/cpp/r47zen/` | `pc_keyboard.c` | [03](03-upstream-interface-surfaces.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/` | all | [02](02-kotlin-shell-architecture.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/` | `CalculatorEngine.kt`, `NativeDisplayRefreshLoop.kt`, `NativeFileRequestGate.kt` | [06](06-runtime-hot-paths.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/core/geometry/` | all | [05](05-ui-rendering-and-gtk-mapping.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/core/model/` | `DeveloperPerformanceSnapshot.kt`, `NativeKeypadSnapshotStore.kt` | [06](06-runtime-hot-paths.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/render/` | all | [05](05-ui-rendering-and-gtk-mapping.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/render/` | `PackedLcdRaster.kt` | [06](06-runtime-hot-paths.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/ui/` | all | [05](05-ui-rendering-and-gtk-mapping.md) |
| `android/app/src/main/java/io/github/ppigazzini/r47zen/ui/` | `ReplicaOverlayController.kt` | [02](02-kotlin-shell-architecture.md) |
| `scripts/android/` | all | [08](08-tests-and-contracts.md) |
| `scripts/android/` | `build_android.sh`, `build_doctor.py`, `build_sim_assets.sh`, `build_xlsxio.sh`, `compute_staged_native_inputs.sh`, `generate_staged_native_metadata.sh`, `install_linux_build_deps.sh`, `prepare_native_build_inputs.sh`, `resolve_android_ndk_version.sh`, `run_library_min_sdk_seed.sh`, `stage_native_sources.sh`, `stage_program_fixture_assets.sh` | [01](01-build-and-source-layout.md) |
| `scripts/android/` | `check_jni_surface.sh`, `check_native_exports.sh`, `check_native_format.sh`, `glue_compile_db.py`, `run_native_clang_tidy.sh` | [04](04-native-core-and-jni.md) |
| `scripts/android/` | `actions_lock.py`, `archive_core_source.sh`, `check_actions_lock_identity.sh`, `check_kover_coverage.py`, `check_native_test_seams.sh`, `check_next_release.sh`, `check_shipped_symbols.sh`, `collect_packaging_evidence.sh`, `collect_release_evidence.sh`, `coverage_gate.sh`, `decide_dev_build.sh`, `describe_host_tools.sh`, `install_host_llvm_toolchain.sh`, `read_build_metadata.sh`, `read_upstream_version.sh`, `release_assets.py`, `require_green_ci_pair.sh`, `resolve_android_artifact_metadata.sh`, `resolve_previous_release.sh`, `run_connected_android_tests.sh`, `run_shipped_build_smoke.sh`, `select_dev_releases_to_prune.sh`, `setup_play_upload_identity.sh`, `sign_android_artifacts.sh`, `smoke_host_toolchain.sh`, `stale_release_assets.sh`, `update_dependency_verification.sh`, `verify_published_release_artifacts.sh` | [07](07-ci-and-release-workflow.md) |
| `scripts/android/` | `check_release_version.sh` | [10](10-writing.md) |
| `scripts/docs/` | all | [10](10-writing.md) |
| `scripts/docs/` | `check_external_links.sh`, `check_manual_artifact.sh`, `prepare_manual_site.sh`, `stage_pages_home.sh` | [07](07-ci-and-release-workflow.md) |
| `scripts/keypad-fixtures/` | all | [01](01-build-and-source-layout.md) |
| `scripts/keypad-fixtures/` | `extract_gtk_captions.py`, `gtk_caption_standin.h`, `main_key_parity.c`, `softkey_parity.c` | [08](08-tests-and-contracts.md) |
| `scripts/lib/` | all | [01](01-build-and-source-layout.md) |
| `scripts/lib/` | `ci_contract.sh` | [08](08-tests-and-contracts.md) |
| `scripts/lib/` | `american_spelling.sh`, `history_words.sh`, `private_tags.sh` | [10](10-writing.md) |
| `scripts/package-notices/` | all | [01](01-build-and-source-layout.md) |
| `scripts/r47_contracts/` | all | [08](08-tests-and-contracts.md) |
| `scripts/r47_contracts/` | `derive_touch_grid.py` | [05](05-ui-rendering-and-gtk-mapping.md) |
| `scripts/r47_contracts/` | `spdx_inventory.py` | [07](07-ci-and-release-workflow.md) |
| `scripts/r47_contracts/data/` | `r47_physical_geometry.json`, `r47zen_ui_contract.json` | [05](05-ui-rendering-and-gtk-mapping.md) |
| `scripts/security/` | all | [07](07-ci-and-release-workflow.md) |
| `scripts/site-screens/` | all | [07](07-ci-and-release-workflow.md) |
| `scripts/upstream-sync/` | all | [01](01-build-and-source-layout.md) |
| `scripts/upstream-sync/` | `test_*.sh` | [08](08-tests-and-contracts.md) |
| `scripts/windows/` | all | [07](07-ci-and-release-workflow.md) |
| `scripts/workload-regressions/` | all | [08](08-tests-and-contracts.md) |

## Where New Work Goes

Ask in this order and stop at the first row that answers. Each row costs more
than the one above it, and is refused where an earlier row reaches the same
thing.

| what it is | where it goes | what it costs |
|---|---|---|
| what the core computes, or what a key does | upstream, as an issue or a merge request; this repo never owns `src/` | an upstream round trip |
| a fact upstream already states: a key table, a label, a glyph, a font metric | read from upstream, not restated: exported in the keypad scene, derived under `scripts/r47_contracts/`, whose goldens record their upstream inputs in the [provenance ledger](08-tests-and-contracts.md#upstream-provenance-ledger), or copied out of upstream's source by the lane that uses it. A copy kept here, such as `pc_keyboard.c`'s key tables, is held to upstream's text by a contract | a scene field, a deriver and its ledger entry, or a copy and its contract |
| a departure from what upstream's simulator shows | the keypad scene or the renderer, named on [05](05-ui-rendering-and-gtk-mapping.md#label-mode-policy) and counted as a class of the parity lane that sees it | a class with its rule, and a line on 05 |
| a pure function of values the app already holds: geometry, layout, label policy, parsing | `core.model` or `core.geometry`, with no Android ([02](02-kotlin-shell-architecture.md)), or a Python deriver | a function and its table or property test |
| platform state: lifecycle, storage, audio, haptics, a View | the Android shell, in a package the [direction table](02-kotlin-shell-architecture.md) allows | a class and its Robolectric test |
| a value crossing JNI | a `CalculatorEngine` native or up-call, held by `test_jni_registration_contract.py` and `check_jni_surface.sh`; for the keypad, a lane of the snapshot wire layout, decoded once in `KeypadSnapshot.fromNative` and held by `test_keypad_snapshot_wire_contract.py` | both sides of JNI, and a row of the [interface inventory](03-upstream-interface-surfaces.md#interface-inventory) |
| a new check | a row in a table-driven contract that already exists; a new script only where no table reaches it; a new lane only where no lane can run it | a row, a script, or a lane, each first seen to fail on a seeded case |

## Interface With The Upstream Project

This repo interfaces with upstream in three layers.

### 1. Source Sync Boundary

`scripts/upstream-sync/upstream.sh` resolves the authoritative upstream URL and
commit and hydrates the required upstream-shaped root inputs, leaving out the
repo-owned overlay paths, which a sync never writes.

That boundary is about source ownership and refresh policy.

### 2. Build And Staging Boundary

`scripts/android/build_android.sh` and its helpers consume the upstream-shaped
root tree, rebuild the required `build.sim` outputs, and stage shared-native
inputs into `android/.staged-native/cpp` for the Android native build.

That boundary is about compile inputs and staging, not about Android runtime
behavior yet.

### 3. Runtime Interface Boundary

The Android app and bridge layers call into the staged upstream core through
JNI and Android-owned HAL compatibility code.

At runtime, the Android overlay is responsible for:

- lifecycle and settings coordination in Kotlin
- input dispatch from touch, keyboard, and menus
- SAF-backed storage UI and file-descriptor handoff
- the DMCP HAL the staged `PC_BUILD` core calls, and the thread its main loop runs on
- LCD projection and keypad-scene rendering on Android views

The upstream core remains the owner of calculator state, command execution,
menu logic, and most shared keypad or display semantics.

## Runtime Boundary Summary

- Kotlin owns lifecycle, settings, storage UI, and Android view rendering.
- JNI and `r47zen` own registration, marshaling, and Android runtime
  compatibility.
- The staged upstream core owns calculator execution and shared runtime state.

## What To Read Next

- Read `01-build-and-source-layout.md` next for how the overlay builds and
  compiles.
- Read `03-upstream-interface-surfaces.md` when you need the detailed
  Android-to-upstream interface map.
- Read `06-runtime-hot-paths.md` when you need the calculator thread, the redraw, and
  the loop-sensitive runtime paths.

## Maintenance Rules

- Run no command that destroys work no remote holds unless the maintainer asks
  for it: `git stash drop`, `git reflog expire`, `git gc --prune`, or a
  force-push. A stash or a reflog entry can be the only copy of work in
  progress, and a force-push rewrites commits that CI and other clones built.
- Fix shared calculator behavior in canonical upstream-owned sources, not in the
  build-only staged Android tree.
- Fix Android runtime integration in Kotlin, JNI, HAL, CMake, or script
  surfaces owned by this repository.
- Explain the upstream project and the ownership boundary before describing
  build steps or implementation details in new maintainer docs.
