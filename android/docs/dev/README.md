# Android Development Docs

These pages are the maintainer reference for R47 Zen, the Android shell, build
pipeline, and maintainer overlay around the upstream C47 calculator core. The
core is not tracked here: a sync hydrates it from upstream, and the build
stages a copy of it for the NDK. The pages are code-facing, not end-user
usage docs.

[AGENTS.md](https://github.com/ppigazzini/r47zen/blob/main/AGENTS.md) at the repository root is the one-page short
form: the commands, the traps, and the rules, each linked to the page here
that owns it. Read it first, then the project page and the build page; the
rest of the set assumes you know what this repo owns, what upstream owns, and
where the overlay boundary sits.

## Maintainer Doc Flow

```mermaid
flowchart TD
  subgraph S1 [Project and build]
    A[project and upstream]
    B[build and source layout]
  end
  subgraph S2 [The app]
    C[Kotlin shell architecture]
    D[upstream interface surfaces]
    E[native core and JNI]
    F[UI rendering and GTK mapping]
    G[runtime hot paths]
  end
  subgraph S3 [CI and verification]
    H[CI and release workflow]
    I[tests and contracts]
  end
  subgraph S4 [Maintenance]
    K[writing]
    L[reviewing a change]
    M[cutting a release]
  end
  subgraph S5 [Reference]
    J[official references]
  end

  A --> B
  B --> C
  B --> D
  B --> E
  C --> F
  D --> F
  E --> G
  F --> G
  G --> H
  H --> I
  H --> M
  A -.->|before writing anything| K
  A -.->|before reviewing a change| L
  A -.->|when a page cites a vendor doc| J
```

The solid path is the reading order for the code. The writing page and the
reviewing page are not the end of it: read the first before you write a page, a
comment, or a commit, and the second before you review one.

## Read In Order

The sections are the site's nav sections, and the order within and across
them is the order to read in.

### Project and build

- [project-and-upstream.md](project-and-upstream.md): what this repo is,
  what the upstream C47 project is, what this repo owns, and how the Android
  overlay interfaces with upstream-owned sources and runtime behavior.
- [build-and-source-layout.md](build-and-source-layout.md): build
  entry points, ownership boundaries, staged inputs, compile flow, and
  checkout-sensitive root surfaces.

### The app

- [kotlin-shell-architecture.md](kotlin-shell-architecture.md): Android
  lifecycle, helper ownership, storage, settings, and input flow.
- [upstream-interface-surfaces.md](upstream-interface-surfaces.md): the
  detailed interface from the Android shell into upstream-owned runtime
  behavior.
- [native-core-and-jni.md](native-core-and-jni.md): CMake, JNI
  registration, Android HAL seams, SAF bridge behavior, and native packaging.
- [ui-rendering-and-gtk-mapping.md](ui-rendering-and-gtk-mapping.md):
  logical canvas, LCD projection, keypad geometry, and renderer rules.
- [runtime-hot-paths.md](runtime-hot-paths.md): the calculator thread and
  its rule, the main hot loops, and redraw paths.

### CI and verification

- [ci-and-release-workflow.md](ci-and-release-workflow.md): GitHub
  Actions lane split, release gating, artifacts, and local reproduction.
- [tests-and-contracts.md](tests-and-contracts.md): the maintainer map
  of verification surfaces, contract owners, focused test suites, and first
  rerun lanes.

### Maintenance

- [writing.md](writing.md): the rules for the doc pages, the code
  comments, and the commit messages, plus which pages run hot.
- [reviewing-a-change.md](reviewing-a-change.md): the four checks for a
  change or an audit that crosses a seam, and where each seam's state
  inventory lives.
- [cutting-a-release.md](cutting-a-release.md): the ordered release
  procedure, what each refusal means and how to recover, and re-releasing a
  past build.

### Reference

- [official-references.md](official-references.md): official Android,
  NDK, Gradle, Kotlin, GitHub Actions, and upstream reference surfaces.

## By Task

- build break, stale staged inputs, or checkout drift:
  [build-and-source-layout.md](build-and-source-layout.md)
- JNI, SAF, or Android-native bridge change:
  [upstream-interface-surfaces.md](upstream-interface-surfaces.md) and
  [native-core-and-jni.md](native-core-and-jni.md)
- renderer, geometry, or keypad-scene drift:
  [ui-rendering-and-gtk-mapping.md](ui-rendering-and-gtk-mapping.md),
  [runtime-hot-paths.md](runtime-hot-paths.md), and
  [tests-and-contracts.md](tests-and-contracts.md)
- verification planning, contract ownership, or CI test routing:
  [tests-and-contracts.md](tests-and-contracts.md) and
  [ci-and-release-workflow.md](ci-and-release-workflow.md)
- long-running stop parity, live touch `EXIT` handling, or desktop-stop
  comparisons:
  [kotlin-shell-architecture.md](kotlin-shell-architecture.md),
  [upstream-interface-surfaces.md](upstream-interface-surfaces.md),
  [runtime-hot-paths.md](runtime-hot-paths.md),
  [tests-and-contracts.md](tests-and-contracts.md), and
  [official-references.md](official-references.md)
- writing a page, a code comment, or a commit message:
  [writing.md](writing.md)
- reviewing a change, or auditing code, where state crosses a thread, the JNI
  boundary, or a cache: [reviewing-a-change.md](reviewing-a-change.md)
- cutting a release or re-releasing a past build:
  [cutting-a-release.md](cutting-a-release.md)

## By Symptom

Start from what you see; each row names the usual cause and the page that
owns the fix.

| symptom | usual cause | go to |
|---|---|---|
| clang or NDK errors in upstream files you did not touch, after switching upstream commits | the staged tree mixes two cores | remove `android/.staged-native`, `build.sim`, `android/app/.cxx`, and `android/app/build`, then [rebuild from the top](build-and-source-layout.md#when-to-rebuild-from-the-top) |
| the native build fails to link on a symbol upstream code calls, after an upstream move | upstream calls a HAL function the Android HAL does not define; a repo defect, not an upstream bug | define it under `android/app/src/main/cpp/r47zen/hal/` ([native library shape](native-core-and-jni.md#native-library-shape)) |
| a CI lane fails with no commit here | upstream HEAD moved; every lane that builds or tests the core resolves it | pin `upstream.lock` to the last good commit to tell the two apart ([project and upstream](project-and-upstream.md#what-the-upstream-project-is)) |
| `--android-only` refuses to build | the staged inputs no longer match the sources | the full build ([build entry points](build-and-source-layout.md#build-entry-points)) |
| a contract golden fails after a sync | an upstream input it derives from moved | the [provenance ledger](tests-and-contracts.md#upstream-provenance-ledger), before any re-bless |
| Gradle says "Cannot find a Java installation on your machine" | the pinned build JDK is not installed | [checked-in defaults](build-and-source-layout.md#checked-in-defaults); `build_android.sh --doctor` names it |
| lint fails in CI on a change that built locally | builds do not run lint | `cd android && ./gradlew lint` ([the gates](writing.md#the-gates)) |
| docs lint fails on a page you did not edit | a path you renamed or a file you added is named, or missing, there | [the gates](writing.md#the-gates) lists each check |
| a key label, a softkey, or the keypad layout looks wrong | scene export, render spec, or projection | [debug by symptom](ui-rendering-and-gtk-mapping.md#debug-by-symptom) |
| a key does nothing, or the LCD stops changing, while a program runs | what a computation does with keys, or a core loop with no poll | [what a key does during a computation](runtime-hot-paths.md#what-a-key-does-during-a-computation) and [the residual hang](runtime-hot-paths.md#residual-hang-a-core-loop-with-no-poll) |
| a release dispatch, or its Play upload, fails | an input refusal, or Play state | [when the workflow refuses](cutting-a-release.md#when-the-workflow-refuses) |
| Obtainium finds no APK, picks the other app, or reads no version for R47 Zen | an APK name, the `-dev` release title, or the production tag changed shape | the README's [Obtainium section](https://github.com/ppigazzini/r47zen/blob/main/README.md#update-with-obtainium) and `run_version_naming_contract.sh` in [Host CI Contracts](tests-and-contracts.md#host-ci-contracts) |

## Glossary

Each term links the page that owns it.

- **overlay**: this repository, laid over the upstream tree; it owns the
  Android shell, the build, and these docs
  ([project and upstream](project-and-upstream.md#what-this-repository-is)).
- **hydrate**: write the upstream core's tree into the working tree with
  `upstream.sh sync`; `src/`, `dep/`, and `res/` exist only after it
  ([project and upstream](project-and-upstream.md#working-tree-after-hydration)).
- **roadblock pin**: an `upstream_commit` in the git-ignored `upstream.lock`,
  or the `upstream_commit` dispatch input, that holds one upstream revision;
  never in a tracked file
  ([project and upstream](project-and-upstream.md#what-the-upstream-project-is)).
- **staged tree**: `android/.staged-native/cpp`, the build-only copy of the
  core CMake compiles, with the `src/` and `dep/` prefixes stripped
  ([build and source layout](build-and-source-layout.md#canonical-versus-staged-native-inputs)).
- **glue**: the repo-owned C under `android/app/src/main/cpp/r47zen` that
  `glue_sources.txt` lists: the JNI bridge and the HAL
  ([native core and JNI](native-core-and-jni.md#native-library-shape)).
- **calculator thread**: the one thread that runs core code, upstream's main loop
  on a thread of its own for the life of the process
  ([runtime hot paths](runtime-hot-paths.md#calculator-thread)).
- **at rest**: the calculator thread asleep in the main loop with no program running
  or paused, the only time a queued service request runs; a save also runs in a
  program's pause and, once the host has stopped, at a poll
  ([runtime hot paths](runtime-hot-paths.md#calculator-thread)).
- **service request**: host work that is not a key, such as a paste or a save, queued
  apart from the key buffer a long operation wipes
  ([native core and JNI](native-core-and-jni.md#key-and-service-state)).
- **generation**: a counter the calculator thread bumps when the LCD or the keypad
  scene changes, so a reader copies only on a change
  ([runtime hot paths](runtime-hot-paths.md#frame-refresh-loop)).
- **scene**: one keypad state, every key's labels, roles, and flags, as the
  core exports it ([UI rendering](ui-rendering-and-gtk-mapping.md#display-and-scene-handoff)).
- **seam**: a place where state crosses a thread, the JNI boundary, or a
  cache ([reviewing a change](reviewing-a-change.md#the-four-checks)).
- **lane**: one CI job, or a local command that reproduces it
  ([CI and release workflow](ci-and-release-workflow.md#ci-at-a-glance)).
- **golden**: a committed file a test compares against, re-derived from live
  inputs; a **freshness guard** proves only that it re-derives, and an
  **oracle** is a test rooted in facts outside it
  ([tests and contracts](tests-and-contracts.md#python-contract-suite)).
- **`-dev` prerelease**: the snapshot build `android-ci` publishes from
  `main`, which `prune-dev-releases.yml` deletes after a TTL, installed as a
  separate app id and
  signed by the prerelease key; a **signed release** is the production build
  `android-release` publishes
  ([CI and release workflow](ci-and-release-workflow.md#dev-pre-release-retention),
  [cutting a release](cutting-a-release.md)).

## Maintainer Update Workflow

Use one promotion workflow when a non-trivial task changes Android behavior,
contracts, or verification.

1. When a draft helps, keep the task analysis, options, implementation notes,
  and verification outside the maintained pages; nothing a reader needs may
  live only in a draft.
2. Keep exploratory notes and provisional claims in the draft while the code
  and test result are still moving.
3. Promote the final contract changes into every affected maintained page in
  the commit that makes the change, never after it.
4. Keep these pages authoritative and durable. Leave dead ends, experiments,
  and superseded commit ideas in the draft instead of carrying them into
  the maintained reference set.

[writing.md](writing.md) owns how these pages are written and marks which
of them run hot; it is not restated here.

## Build Entry Points

AGENTS.md's short workflow lists the commands.
[build-and-source-layout.md](build-and-source-layout.md#build-entry-points)
owns what each one does, and what the module-local Gradle lane needs;
[canonical versus staged native inputs](build-and-source-layout.md#canonical-versus-staged-native-inputs)
owns which tree to edit.

## Repo-Owned Automation Layout

`scripts/` owns repo-only automation. The
[source zones table](project-and-upstream.md#source-zones) maps each of its
directories, and every source file, to the page that owns it.

If a change crosses Kotlin, JNI, and rendering ownership at the same time, read
the project page, the build page, the Kotlin page, the JNI page, and the
upstream-interface page before editing.
