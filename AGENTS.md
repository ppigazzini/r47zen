# AGENTS.md

Instructions for AI agents and new contributors working in this repository. Read
this before touching anything. It is short on purpose: it is only what a
newcomer gets wrong *before* reading
[android/docs/dev/](android/docs/dev/README.md), which is where the detail
lives.

**Docs are part of the change, not after it.** Each page in `android/docs/dev/`
is a live claim about the thing it describes - and several of them describe
**upstream**, a tree that moves without a commit here. Change something a page
claims, fix the page in the SAME commit; sync upstream, re-read the pages that
track it. [android/docs/dev/writing.md](android/docs/dev/writing.md)
carries the rules for everything this repo writes for a reader - pages,
comments, and commit messages alike - and maps every page to what it
owns and which run hot. `bash ./scripts/docs/run_docs_lint.sh` (pre-commit hook
`docs-lint`, CI lane `Docs Lint`) catches the mechanical rot that page's
[gates](android/docs/dev/writing.md#the-gates) list; it cannot tell you a
sentence has become false. That part is yours. The pages are published as
<https://ppigazzini.github.io/r47zen/docs/>, with `llms.txt` and
`llms-full.txt` there, and a page links a file outside `android/docs/dev/` by
its GitHub URL, since the site cannot follow a relative link out of it.

## What this repository is

This is the **Android shell, build pipeline, and maintainer overlay** for the
R47 calculator variant implemented in the upstream C47 core.

- The upstream C47 core is the product. Its authoritative source is the
  repository `upstream.source` names in `upstream_url`,
  <https://gitlab.com/rpncalculators/c43.git>. That GitLab path keeps the older
  `c43` repository name; the core this repo consumes is C47.
- **Tracked here:** `android/`, `scripts/`, `.github/`, and the root files
  `git ls-files | grep -v /` lists.
- **Hydrated, not tracked:** `src/`, `Makefile`, `meson.build`, `docs/`,
  `tools/`, `subprojects/`, `dep/`, and `res/` come from upstream on sync and
  are excluded by the `.gitignore` reopen rule. `res/fonts` is among them, so
  the font assets a contract derives from are whatever the last sync hydrated.

## What this repository is not

- Not a generic Android app, and not a plain upstream mirror.
- Not the place to own `src/**`. This repo adds Android and build scaffolding;
  it must never restore or silently override upstream-owned paths.
- Not a project where the staged Android native tree is the source of truth.

## Non-negotiables

Each rule below is the short form; the linked page owns it, with its reasons
and limits.

1. **This repo tracks the latest upstream HEAD.** No tracked file pins an
   `upstream_commit`; `upstream.source` carries only `upstream_url` and
   `upstream_ref`. A pin is local and optional: put it in the git-ignored
   `upstream.lock`. `scripts/upstream-sync/upstream.sh verify-source-policy`
   enforces this and pre-commit runs it. Two builds of the same repo commit on
   different days can therefore compile different cores.
   [project-and-upstream.md](android/docs/dev/project-and-upstream.md)
2. **`__DEV/` is git-ignored and maintainer-only.** Never commit it, and never
   rest a tracked claim on content only its author can see - a fresh clone does
   not have it. Never cite an ID from a note in it, in a page, a comment, or a
   commit message: say what the ID stands for. Naming the path to mark it
   ignored is fine. Tracked documentation lives in `android/docs/dev/`.
   [writing.md](android/docs/dev/writing.md#the-rules)
3. **ASCII by default** in tracked docs. No ASCII-art boxes; use mermaid.
   **American spelling** everywhere this repo writes: pages, comments,
   identifiers, and commit messages.
   [writing.md](android/docs/dev/writing.md#the-rules)
4. **Conventional commits**, carrying the evidence rather than "should work".
   [writing.md](android/docs/dev/writing.md#commit-messages)
5. **Never add a `Co-Authored-By` trailer** or any agent attribution to a
   commit. [writing.md](android/docs/dev/writing.md#commit-messages)
6. **Do not run destructive commands** unless asked. In particular `git stash
   drop`, `git reflog expire`, `git gc --prune`, and force-pushes.
   [project-and-upstream.md](android/docs/dev/project-and-upstream.md#maintenance-rules)

## Read this first

| you want to | read |
|---|---|
| understand what this repo owns and where the upstream boundary sits | [project-and-upstream.md](android/docs/dev/project-and-upstream.md) |
| decide where new work goes: upstream, a deriver, Kotlin, or JNI | [project-and-upstream.md](android/docs/dev/project-and-upstream.md#where-new-work-goes) |
| fix a build break, stale staged inputs, or checkout drift | [build-and-source-layout.md](android/docs/dev/build-and-source-layout.md) |
| change lifecycle, storage, settings, or input flow | [kotlin-shell-architecture.md](android/docs/dev/kotlin-shell-architecture.md) |
| call into upstream-owned runtime behavior | [upstream-interface-surfaces.md](android/docs/dev/upstream-interface-surfaces.md) |
| change JNI, SAF, the HAL, or native packaging | [native-core-and-jni.md](android/docs/dev/native-core-and-jni.md) |
| chase renderer, geometry, or keypad-scene drift | [ui-rendering-and-gtk-mapping.md](android/docs/dev/ui-rendering-and-gtk-mapping.md) |
| touch the calculator thread, a hot loop, or a redraw path | [runtime-hot-paths.md](android/docs/dev/runtime-hot-paths.md) |
| understand or add a CI lane | [ci-and-release-workflow.md](android/docs/dev/ci-and-release-workflow.md) |
| find what locks a contract, or which lane to rerun | [tests-and-contracts.md](android/docs/dev/tests-and-contracts.md) |
| find an authoritative external reference | [official-references.md](android/docs/dev/official-references.md) |
| write a doc, a code comment, or a commit message | [writing.md](android/docs/dev/writing.md) |
| review a change or audit a seam | [reviewing-a-change.md](android/docs/dev/reviewing-a-change.md) |
| cut a release, or re-release a past build | [cutting-a-release.md](android/docs/dev/cutting-a-release.md) |

## This file, and CLAUDE.md

`AGENTS.md` is the cross-tool file coding agents read. The root `CLAUDE.md` is
one line, an `@AGENTS.md` import, so Claude Code loads this file whether or not
it reads `AGENTS.md` on its own. Edit this file, never that one; check 5 of the
docs lint holds the import, and
[official-references.md](android/docs/dev/official-references.md#agent-instructions)
says which file each tool loads.

## The short version of the workflow

```bash
# hydrate the authoritative upstream core at upstream HEAD, or refresh it to a
# newer HEAD. --write-lock pins the synced commit in upstream.lock, which every
# --auto resolve, the build's included, then follows; --latest moves it.
bash ./scripts/upstream-sync/upstream.sh sync --latest --write-lock

# the canonical Android debug build (stages native inputs, then Gradle)
./scripts/android/build_android.sh

# host and staging readiness
./scripts/android/build_android.sh --doctor
```

The module-local lane re-prepares the staged native inputs itself, through
Gradle's `prepareStagedNativeInputs`, so it needs `meson`, `ninja`, and
`xlsxio_xlsx2csv` like the full build, and its CMake configure builds GMP, which
needs `m4`:

```bash
cd android && ./gradlew assembleDebug
```

Gradle needs the SDK on the path via `ANDROID_HOME`, `ANDROID_SDK_ROOT`, or
`android/local.properties`. The SDK location is machine-specific; re-derive it
rather than trusting a remembered path
([build and source layout](android/docs/dev/build-and-source-layout.md#practical-maintenance-rules)).

## The verification discipline

Run focused checks first, then broader verification when practical. If a check
cannot run, say why and record what was checked instead.

1. **Lint is not implied.** `cd android && ./gradlew lint` is mandatory when
   Kotlin, manifest, resource, or Android Gradle surfaces change.
   `assembleDebug` and `:app:compileDebugKotlin` do not run it.
   [writing.md](android/docs/dev/writing.md#the-gates)
2. **A freshness guard is not an oracle.** The goldens under
   `scripts/r47_contracts/` re-derive from live inputs, so re-running a deriver
   re-blesses any change, including a wrong one. Before re-blessing, the
   independent correctness tests must pass and the drift must be root-caused.
   [tests-and-contracts.md](android/docs/dev/tests-and-contracts.md#python-contract-suite)
3. **Upstream drift is not a regression, and not a license either.** When a
   golden moves because upstream moved, name the upstream commit and show what
   changed, and re-record the provenance ledger in the same commit; the
   ledger's commands, including the one for a move no golden felt, are on
   [tests-and-contracts.md](android/docs/dev/tests-and-contracts.md#upstream-provenance-ledger).
4. **Verify against a live tree, not memory.** When a local note and upstream
   disagree, upstream wins.
   [writing.md](android/docs/dev/writing.md#the-rules)
5. **Retract what you cannot prove.** Say which claims are measured, which are
   read from the source, and which are inferred.
   [writing.md](android/docs/dev/writing.md#the-rules)

The maintained entry points:

```bash
bash ./scripts/r47_contracts/run_contract_suite.sh   # ruff + ty + contracts
make test                                            # upstream's suite; cleans first
make repeattest                                      # the same, keeping build.sim
```

[tests-and-contracts.md](android/docs/dev/tests-and-contracts.md#which-lane-to-run-first)
says which to run first, and
[build and source layout](android/docs/dev/build-and-source-layout.md#local-start-to-end-pipeline)
what `make test` writes.

## Facts that surprise people

- **Only the calculator thread runs core code.** Kotlin pushes a key, queues a service
  request, or copies what that thread published, and no lock covers core state, so a
  new native that reads it from another thread is a race.
  [runtime-hot-paths.md](android/docs/dev/runtime-hot-paths.md#calculator-thread)
- **A lane failing does not mean this repo changed.** Every lane that builds or
  tests the core resolves upstream HEAD at runtime, so an upstream commit breaks
  CI here with no commit here. Pin `upstream.lock` locally to tell the two apart.
  [project-and-upstream.md](android/docs/dev/project-and-upstream.md#what-the-upstream-project-is)
- **Switching upstream commits locally can leave a stale staged tree**, which
  surfaces as unrelated clang/NDK errors. A sync removes the files the last sync
  wrote that the new commit no longer holds, and gives each changed file the
  current time, so ninja rebuilds what depends on it; a checkout's first sync
  has no record of earlier syncs and removes nothing. If the errors appear,
  remove `android/.staged-native`, `build.sim`, `android/app/.cxx`, and
  `android/app/build` before re-staging.
  [README.md](android/docs/dev/README.md#by-symptom)
- **The staged tree strips the `src/` and `dep/` prefixes**:
  `src/c47/assign.c` stages as `android/.staged-native/cpp/c47/assign.c`. A
  staged path is therefore not an upstream path. Do not cite it as one.
  [build-and-source-layout.md](android/docs/dev/build-and-source-layout.md#canonical-versus-staged-native-inputs)
- **`res/fonts` is git-ignored and hydrated from upstream**, so a font asset can
  change with no commit here and move a derived golden.
  [tests-and-contracts.md](android/docs/dev/tests-and-contracts.md#upstream-provenance-ledger)
- **No copy of the core lives in the app module**: the paths
  `r47_app_module_core_paths` lists must stay absent, and Android-owned native
  glue lives in `android/app/src/main/cpp/r47zen`.
  [build-and-source-layout.md](android/docs/dev/build-and-source-layout.md#canonical-versus-staged-native-inputs)

## Definition of done

- The relevant target builds and the relevant tests pass, or the inability to
  run them is stated.
  [tests-and-contracts.md](android/docs/dev/tests-and-contracts.md#which-lane-to-run-first)
- Cross-surface implications were checked for any touched canonical or staged
  source, and Kotlin, JNI, and native signatures still agree.
  [reviewing-a-change.md](android/docs/dev/reviewing-a-change.md#the-four-checks)
- The sync contract was checked if the task adds or moves local-only files
  (`scripts/upstream-sync/upstream.sh verify-restore-boundary`; the
  `restore-boundary` pre-commit hook runs it on every commit).
  [build-and-source-layout.md](android/docs/dev/build-and-source-layout.md#canonical-versus-staged-native-inputs)
- Every page whose claims the change touched was updated in the same commit.
  [writing.md](android/docs/dev/writing.md#hot-and-cold)
- Tracked docs are ASCII and do not reference `__DEV/`.
  [writing.md](android/docs/dev/writing.md#the-rules)
- Residual risks are explicit.
  [writing.md](android/docs/dev/writing.md#the-rules)
