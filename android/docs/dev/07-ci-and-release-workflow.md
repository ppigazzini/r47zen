# CI And Release Workflow

This page explains the GitHub Actions lane split for the Android overlay, the
separate protected production-release workflow, what each job verifies, which
artifacts it publishes, and how to reproduce the same checks locally.

Read `00-project-and-upstream.md` first and
`01-build-and-source-layout.md` second. This page assumes the project and build
ownership boundary is already clear.

Read this page when a task touches `.github/workflows/android-ci.yml`, Android
build scripts, packaging evidence, instrumentation coverage, or release
publication. Read `08-tests-and-contracts.md` for the contract-to-suite map
behind those lanes.

## Workflow Graph

```mermaid
flowchart TD
  A[workflow trigger]
  B[resolve-upstream-core]
  C[upstream-release-gate]
  D[upstream-simulator-sanity]
  E[python-contracts]
  P[collect-pgo-profile]
  F[android-build-test-package<br/>unsigned, no secrets]
  S[sign-dev-prerelease]
  U[upstream-suite-arm64<br/>arm64 runner]
  G[android-tests]
  H[publish-main-snapshot<br/>main branch]
  R[ci-required<br/>aggregate verdict, required by nothing]

  A --> B --> C
  C --> D
  C --> E
  E --> P
  E --> F
  E --> G
  P -->|PGO profile| F
  P -->|PGO profile| G
  F --> S
  F --> U
  D --> H
  S --> H
  G --> H
  B --> R
  C --> R
  D --> R
  E --> R
  P --> R
  F --> R
  S --> R
  G --> R
  U --> R
```

## CI At A Glance

- resolve one authoritative upstream commit per workflow run
- run the maintained Python contract suite as its own lane that gates the
  Android build and test lanes
- keep upstream simulator correctness separate from Android packaging and tests
- collect one host-core PGO profile per lane, in its own job, and build the
  dev APK and bundle, or the release ones, and run the device tests on that
  same file, so neither lane tests code it does not ship, with no emulator
  profiling
- launch a shipped-shape build on the emulator in both lanes
- run Android lint explicitly instead of assuming Gradle builds cover it
- keep external `uses:` pins on full-length commit SHAs and keep the reviewed
  tag comment on the same line so the workflow stays auditable and
  Dependabot-readable; the repository's Actions setting `sha_pinning_required`
  fails any run that uses a tag-pinned action (see
  [Repository settings](#repository-settings))
- lock every action the workflows run, and every action those actions run, in
  `.github/workflows/actions.lock` ([Actions lockfile](#actions-lockfile))
- publish logs and packaging evidence as first-class artifacts
- publish the main snapshot only after the build, the device tests, the release
  gate, and the simulator sanity lane pass
- keep production signing and user-facing release publication in a separate
  protected manual-only workflow
- keep every signing key off any runner that syncs, compiles, or runs the
  upstream core: build jobs produce unsigned bytes and a dedicated signing job
  per lane signs them (see [Signing isolation](#signing-isolation))

## Workflow triggers and gating

The main workflow is `.github/workflows/android-ci.yml`.

It runs on:

- manual dispatch
- the nightly schedule
- pushes to `main` and to `github_ci`, the on-demand pre-merge branch:
  `git push --force-with-lease origin main:github_ci` runs every lane on a
  change before it reaches `main`
- pull requests

`linux-ci.yml` runs on the same pushes and pull requests plus its own nightly
schedule; `windows-ci.yml` runs on the same pushes and its nightly schedule, not
on pull requests.

The workflow uses one concurrency group per pull request or ref and cancels
superseded runs.

Before any heavy job runs, the workflow resolves the current authoritative
upstream commit and applies a release gate:

- `resolve-upstream-core` resolves the upstream URL and commit through
  `scripts/upstream-sync/upstream.sh resolve --latest`, so the lane always
  tracks the newest upstream HEAD rather than a frozen revision. Unless an
  explicit `upstream_commit` pin is supplied, the resolver **refuses** any mode
  other than `latest` and fails loudly, so a stale or locked configuration can
  never silently ship a non-HEAD core. It also logs the resolved commit
  (`Resolved upstream commit: <sha> (mode latest)`) so the shipped revision is
  visible in the resolve job before the heavy build runs. Because GitHub builds
  the workflow file at the ref a run is dispatched from, this latest-by-default
  behavior only applies once the change is present on that ref; a release
  dispatched from an older ref runs that ref's older resolution logic
- `upstream-release-gate` computes the downstream Android prerelease tag from
  the resolved upstream commit plus the current Android repository commit, then
  decides with `scripts/android/decide_dev_build.sh` whether the heavy lanes
  run, from the event, the ref, and the APK count `gh release view` gives for
  the tag; a call that fails gives no count, which runs them:
  - a `workflow_dispatch` is an explicit rebuild request and always proceeds
  - a `push` usually moves the Android commit, and with it the tag, so it
    proceeds; but a push at a commit pair already published, such as
    `github_ci` pushed at a commit `main` published, skips the heavy lanes and
    `ci-required` reports it green. Dispatch to run them again
  - a `schedule` run proceeds only when no GitHub release for the computed
    `release_tag` carries an APK yet. Because the tag is keyed on the resolved upstream
    short commit and the Android overlay short commit, an unchanged upstream and
    overlay means the prerelease already exists, so the nightly run skips the
    build, test, and publish lanes (`should_run=false`). A new upstream commit
    yields a new tag, which has no release yet, so the nightly run builds and
    tests the new artifact and surfaces any upstream regression
- `upstream-release-gate` also names the dev build: a SemVer pre-release of
  the next production release that `android/r47-defaults.properties` names,
  `<version>-<run>.<attempt>`, with the run number as its version code. A
  manual dispatch takes the upstream commit, which its run title names, and
  two booleans, `sixteen_kb_smoke` and `min_sdk_tests`
- its `Check the next release numbers` step runs the release lane's checks
  on the file alone, `scripts/android/check_next_release.sh --warn`, against
  the previous production release and warns, without failing, when the next
  release would refuse the file's numbers: a code that is not the previous
  code plus one, or a version that is not the next step under the
  [version rules](10-writing.md#version-numbers), a forgotten "open the next
  release" commit included. A check that could not run, such as a `gh` call
  that failed, fails the step, which `continue-on-error` keeps from failing
  the job

### Dev pre-release retention

Because a new `-dev` pre-release is minted for every new upstream/overlay
pair, the set grows over time. GitHub has no native release or tag TTL, so
`.github/workflows/prune-dev-releases.yml` enforces one. It runs on a daily
schedule (after the nightly build lanes) and on manual dispatch, and deletes
`-dev` pre-releases published more than a TTL ago (default 7 days) while always
retaining the newest few (default 3), newest by `publishedAt`: `createdAt` is the
date of the release's commit, which builds of one commit share.
`scripts/android/select_dev_releases_to_prune.sh` chooses which go, from the
release list `gh` wrote to a file, so a failed listing fails the run instead of
reading as no releases, and it refuses a `keep_min` below 1. The job removes
each deleted release's git tag with `gh release delete --cleanup-tag`, so no
orphan tags remain.

The filter matches only `isPrerelease` releases whose tag ends in `-dev`, so
it can never touch a production release, a full release tagged
`r47zen-v<version>`, and retaining the
newest pre-releases preserves the recent tags that `upstream-release-gate`
relies on as its rebuild-idempotency key. A `dry_run` dispatch input lists
what would be deleted without deleting. The job checks out the repository for
the script, lists and deletes with the first-party `gh` CLI alone, and needs
`contents: write`.

Production signing does not run in `.github/workflows/android-ci.yml`.
The separate protected workflow `.github/workflows/android-release.yml` owns
the signed release lane for the installable APK, the Play upload AAB, and the
versioned GitHub release publication. It runs on manual dispatch only, and its
one secret-holding job, `sign-production-release`, is the only job bound to the
`production-release` environment.

## Signing isolation

A signing key never shares a runner with upstream code. Every job that syncs,
compiles, tests, or emulates the upstream core runs it unreviewed at upstream
HEAD, and a compile step alone can embed any file the runner can read (a
decoded keystore, `/proc/self/environ`) into the shipped native library. A
later step on the same runner is no boundary either: an earlier step can leave
a process behind or rewrite the workspace. So each lane splits in two:

| lane | builds, unsigned, no secrets | signs, one key |
|---|---|---|
| dev prerelease (`android-ci.yml`) | `android-build-test-package` | `sign-dev-prerelease`, prerelease key off `pull_request`, throwaway key on a pull request |
| production (`android-release.yml`) | `build-production-release-bundle` | `sign-production-release`, release upload key, `production-release` environment |

A build job uploads AGP's unsigned output as an artifact named
`<artifact stem>-unsigned` and fails if AGP reports a signed APK or the bundle
carries a JAR signature. A signing job checks out this repository alone,
provisions the JDK and the pinned build-tools, downloads those bytes, decodes
the key into `RUNNER_TEMP` for one step, and signs with
`scripts/android/sign_android_artifacts.sh`: `apksigner` from the pinned
build-tools for the APK (v1 through v3, native libraries page-aligned to 16 KB),
`jarsigner` for the bundle. The script reads passwords from
`R47_SIGNING_STORE_PASSWORD` and `R47_SIGNING_KEY_PASSWORD` only and fails
unless each output verifies and its signer equals the keystore's certificate for
the alias. The job then removes the key, runs
`collect_packaging_evidence.sh` over the signed bytes, and uploads them under
the artifact names the downstream jobs already read. The emulator jobs sign
their test installs with a throwaway key generated in-job.

A signing job restores no Actions cache. Any job on the branch can write a
cache entry, upstream code with a job's runtime token included, so a cached
`apksigner` is one an upstream commit could have replaced, and the signing job
would run it with the key on disk and the passwords in its environment. The
SDK composite narrows this for the build and test jobs: it saves its entry
right after the install, with `actions/cache/save`, before the job's own steps
sync and build upstream code, so an entry holds what `sdkmanager` installed. The
xlsxio composite saves the same way, right after its build, which runs
`scripts/android/build_xlsxio.sh`, the recipe `build_android.sh` runs too; its
cache key hashes that script, so a recipe change misses every entry. The release lane
goes further and restores no entry a job could have written after running the
upstream core: no Gradle cache, xlsxio built from source (`cache: 'false'`), the
SDK entry saved only on a miss, by the composite right after its install and
before any upstream code runs, and the AVD entry restored only, so a hostile
commit cannot plant a cache entry that a later release, even one pinned to a
clean core, runs. `run_setup_android_composite_contract.sh` and
`run_gradle_cache_contract.sh` hold it. `./.github/actions/setup-signing-tools`
installs `build-tools;<R47_DEFAULT_ANDROID_BUILD_TOOLS_VERSION>` from Google
into an empty SDK root under `RUNNER_TEMP`, about 150 MB, and nothing else.
`collect_packaging_evidence.sh` reads the `LOAD` segments of the native
libraries with the runner image's binutils `objdump`, not the NDK's
`llvm-objdump`, so a signing job needs no NDK, and it fails on a library it
cannot read instead of passing it unseen.

Two host contracts in the `run_workflow_contracts.sh` group, which
`python-contracts` runs under `ci-required`, lock this, and each first proves
it can fail on seeded fixtures:

- `scripts/android/run_production_signing_scope_contract.sh` fails when a
  signing secret or the Play upload identity is named outside its owning job,
  or when any file hands the upload action a stored service-account key,
  scanning every workflow and composite action;
- `scripts/android/run_signing_isolation_contract.sh` fails when a job that
  names a signing secret or the Play upload identity, reads every secret
  (`toJSON(secrets)`, `secrets[...]`), binds the `production-release` or
  `play-upload` environment, or holds a token with `contents`, `id-token`, or
  `attestations` write, also runs the upstream
  sync, the build wrapper, Gradle, a compiler, the simulator build, or the
  emulator; when a credential sits in workflow-level `env`; when such a job
  uses an action off its allowlist (checkout, `setup-java` without a `cache:`
  input, artifact download and upload, `setup-signing-tools`, the two Play
  upload actions, the attestation action, and the Pages deploy action); when
  its run
  script holds a `${{ }}` expression; and when `setup-signing-tools` uses
  anything but `setup-android`.

A run script in such a job takes every value through `env:`. GitHub pastes a
`${{ }}` value into the script text before the shell parses it, comments
included, so an artifact name or tag that a build job output would run as code
in the job that holds the key; through `env:` it stays data. The signing jobs
also refuse an asset name from a build job that is not a plain file name.

The Play upload identity is the third release credential: a token from it can
release to a Play track. [`upload-to-play`](#upload-to-play) owns it.

The limits. The isolation contract's run-step half matches command names, so
a step that reaches upstream code through a name it does not list passes it;
the signing jobs stay short so a reviewer can read them whole. A signing job
still runs the pinned third-party `android-actions/setup-android` inside
`setup-signing-tools` before the key is decoded; at the pinned commit it
downloads the command-line tools from Google and keeps them in the runner's
local tool cache, not in an Actions cache, and a bump must keep it so. And the
environment only gates what it holds: a repository-scoped secret is readable
by every job in every workflow. The four
`R47_RELEASE_*` secrets therefore live in the `production-release` environment
alone, and no repository copy may exist;
`gh api repos/ppigazzini/r47zen/actions/secrets` must list only the
`R47_PRERELEASE_*` secrets. Those stay repository-scoped, so the prerelease key
is held to `sign-dev-prerelease` only by the signing-scope contract, not by
GitHub.

## Gradle cache

The jobs that run Gradle in `android-ci.yml`, `android-build-test-package` and
`android-tests`, cache Gradle User Home
(`~/.gradle/caches` and `~/.gradle/wrapper`) with their own steps:
`actions/cache/restore` before `gradle/actions/setup-gradle`, and
`actions/cache/save` after the job's last Gradle step. `setup-gradle` runs with
`cache-provider: external`, so it neither restores nor saves. The two that run
Gradle in `android-release.yml`, `build-production-release-bundle` and
`verify-production-release`, cache nothing and download what they build with,
for the reason in [Signing isolation](#signing-isolation).

The invariant: the key hashes every tracked Gradle build input under
`android/`, the `*.gradle` scripts, `gradle.properties`, the version catalog,
and the wrapper properties. An Actions cache entry is immutable, and a restore
that hits its key exactly saves nothing, so an input the key misses keeps
every later run on the entry saved before that input changed. Gradle then
downloads what the change added on every run, from Google Maven, Maven
Central, and the Gradle Plugin Portal, and one refused request fails the job.
That is why the cache is not `setup-gradle`'s: its `basic` provider, like
`setup-java`'s `cache: gradle`, hashes `gradle/*.versions.toml` at the
repository root, where this repo has no catalog, so a bump of
`android/gradle/libs.versions.toml` leaves that key unchanged.
`android/r47-defaults.properties` is read by `android/app/build.gradle` and is
left out on purpose: it moves with every release number, and the Gradle and
AGP versions it repeats are held to the wrapper and the catalog by
`scripts/android/run_toolchain_pin_coherence_contract.sh`.

A save runs only on a restore miss, only when every earlier step passed, and
only on `main` or `github_ci`; other refs read those entries and write none. A failed run writes nothing, so an
entry never holds a half-finished resolution.

`scripts/android/run_gradle_cache_contract.sh` holds this, after proving
itself on seeded workflow fixtures. It fails a `setup-gradle` step whose
provider is not `external`, a `setup-java` step with a `cache:` input, a job
that runs `setup-gradle` without both steps, a tracked Gradle build input that
no `hashFiles` pattern of the restore key matches, a save that is not
gated on its restore's miss or that changes its path or key, and any Gradle
cache step in `android-release.yml`. It finds inputs
by name (`*.gradle`, `*.gradle.kts`, `gradle.properties`, `*.versions.toml`,
`gradle-wrapper.properties`), so a file Gradle reads under another name is
outside its set.

The limits:

- A key change starts from an empty cache. The first run after any change to
  a Gradle build input downloads the whole dependency set, and a registry that
  refuses the runner fails that run. A passing rerun saves the entry that
  later runs restore.
- The two jobs of a workflow share one key and resolve different dependency
  sets: lint and detekt run only in `android-build-test-package`, the JVM,
  coverage, and instrumentation tests only in `android-tests`. The first job
  to save writes the entry and the other's save finds the key taken, so what
  only the other job resolves is downloaded on every run until the key
  changes.
- The save runs after the job synced and built upstream code, so an entry can
  hold whatever that code wrote under `~/.gradle`. No signing job restores it
  ([Signing isolation](#signing-isolation)).

## Dependency verification

`android/gradle/verification-metadata.xml` holds the SHA-256 of every artifact
the Gradle build resolves, plugins included, and its presence makes Gradle
check each artifact against it, whether it comes from a repository or a cache,
and fail on one it lacks or that differs. A version pin names
coordinates; this names content, so a replaced artifact under the same
coordinates, on a repository or in a restored cache, stops the build that would
sign it. Signatures are not checked: SHA-256 only, as decided.

The cost is a regeneration per bump: `scripts/android/update_dependency_verification.sh`
starts the file empty and runs the tasks CI runs, in both test build types,
because AGP resolves some configurations (lint, aapt2, the kover and detekt
tools) only while their tasks run. It skips the native build, which resolves
nothing from a repository, and runs in an empty Gradle user home, as a fresh
runner starts: a warm cache made Gradle take a platform's `.pom` where a clean
one fetches its `.module`, and the release lane, which restores no cache, refused
the file a warm run had written. `generateThirdPartySpdx`, which every build
that merges assets runs, reads the file for each runtime module's SHA-256
([SPDX inventory](#spdx-inventory)), and Gradle writes it only when a build
ends, so a seed run first builds the release APK without that task; the runs
after it start from the seeded file, run the task, and add what they resolve.
Commit its diff with the bump, after reading it:
Gradle records whatever the repositories serve at that moment. Dependabot's
Gradle pull requests do not write the file, so each needs that run pushed on
top. aapt2 is resolved per host OS and the file holds the Linux one; a build on
another OS needs `--dependency-verification lenient`.
`scripts/android/run_dependency_verification_contract.sh` holds the file strict:
present, verifying metadata, SHA-256, and loosened by no property, workflow, or
script. Robolectric's `android-all` jars are fetched by Robolectric at test
time, not by Gradle, so they are outside it.

`android/settings.gradle` also takes Google's namespaces, `androidx`,
`com.android`, `com.google.android`, and `com.google.testing.platform`, from
Google's repository alone, through `exclusiveContent` in both its plugin and its
dependency repositories. A plain `content {}` filter is not exclusive: a
group Google misses would still fall through to Maven Central or the Plugin Portal,
where a same-coordinate artifact would be taken. Gradle then refuses any
repository a build script adds, so the root `buildscript` names none and takes the
Kotlin Gradle plugin from the plugin repositories. The groups are one list,
`r47GoogleMavenGroups`, which the dependency filter loops over; the plugin block
runs before the rest of the script and cannot see it, so it repeats the four, and
`test_spdx_inventory_contract.py` holds the two equal.

### SPDX inventory

`generateThirdPartySpdx` in `app/build.gradle` packages `THIRD-PARTY.spdx.json`,
SPDX 2.3, into every variant's assets. Each runtime Maven module is located at
its file, the AAR or JAR, or the `.module` or `.pom` of a module that is only
metadata, in the repository `r47GoogleMavenGroups` sends its group to:
`https://dl.google.com/dl/android/maven2` or `https://repo.maven.apache.org/maven2`.
Its purl names that repository in `repository_url`, as the purl spec asks for any
other than Central, and its SHA-256 is the one the verification metadata above
holds, so a module that file lacks fails the task. The supplier is the POM's
organization, and a POM the build cannot read fails it too. Relationships carry
the resolved graph (`DEPENDS_ON`), the core's `CONTAINS` of decNumber and PCG,
mini-gmp under the app, and xlsxio as `BUILD_TOOL_OF`, since none of its code
ships. This is the shape the SPDX project's own Gradle plugin writes. The
packaging evidence runs `r47_contracts/spdx_inventory.py`
on the inventory each artifact carries.

## Job graph

### `upstream-simulator-sanity`

This job validates the upstream-shaped desktop or host contract before Android
packaging enters the picture.

It:

- checks out the repo
- installs Linux simulator build dependencies
- provisions the pinned build JDK and the pinned `xlsxio` toolchain
- syncs the authoritative upstream tree
- runs `make test`

Use this lane as the first reference when a change looks like shared core,
Meson, or upstream test drift rather than Android overlay drift.

### `python-contracts`

This job runs the maintained Python contract suite that locks Kotlin geometry,
layout, and font owners to their checked-in contract sources.

It:

- checks out the repo
- syncs the authoritative upstream tree
- provisions Python at the `requires-python` floor and the pinned `uv`, its
  tarball checked against the SHA-256 the workflow names; the `uv` cache keys
  on `uv.lock` alone
- installs `x11proto-dev` for `/usr/include/X11/keysymdef.h`, the X.org keysym
  registry the physical-keyboard contract checks the port against, since the
  suite fails on a skip
- runs `bash ./scripts/r47_contracts/run_contract_suite.sh`, which runs every
  step with `uv run --locked` on that floor
- runs `bash ./scripts/android/run_workflow_contracts.sh`, the host CI
  contracts (signing isolation, release provenance, pinned toolchains, test
  integrity); this is the run that gates, because `ci-required` needs this job
- writes the upstream provenance report to the job summary

It gates `collect-pgo-profile`, `android-build-test-package`, and
`android-tests`, so a contract drift fails fast before the Android profile,
build, and instrumentation lanes run. See
`08-tests-and-contracts.md` for the contract-to-suite map.

The provenance summary step is deliberately report-only and runs with
`if: always()`. The failure it would otherwise gate on - the ledger and the
suite disagreeing about which upstream inputs exist - is already a hard failure
inside the suite through `test_upstream_provenance_contract.py`. What is left is
drift, and this lane resolves upstream HEAD on every run, so drift is the normal
state; gating on it would paint the lane red for working as designed. Putting it
in the job summary, with `--classify-drift`'s verdict, means an upstream advance
that moves a derived golden is visible at a glance, apart from the daily moves
that change none, instead of buried in the suite log. See
[08-tests-and-contracts.md](08-tests-and-contracts.md) for the ledger itself.

### `collect-pgo-profile`

This job collects the host-core PGO profile that the dev APK's library is built
with and the device tests run on, once for both jobs. It runs after
[`python-contracts`](#python-contracts), which gates it, and holds no signing
input. It calls the reusable workflow `collect-pgo-profile.yml`, which the
release lane's [`collect-release-pgo-profile`](#collect-release-pgo-profile)
calls too, so the two lanes collect through one job definition. That workflow
sets `SEGMENT_DOWNLOAD_TIMEOUT_MINS` itself, since a caller's workflow `env`
does not reach a called workflow.

It:

- provisions the Android SDK, NDK, and CMake, xlsxio, and the Linux build
  dependencies, with no JDK and no Gradle, since it stops before Gradle runs
- derives the Linux host LLVM major from the pinned NDK `clang`, then installs
  matching `clang-<major>`, `clang-tools-<major>`, `lld-<major>`, and
  `libclang-rt-<major>-dev` packages with
  `scripts/android/install_host_llvm_toolchain.sh` so the host PGO runtime
  shim does not drift onto the runner-default LLVM toolchain. The host runtime
  is the collector's alone, so no other Android job installs it
- syncs the authoritative upstream tree
- runs `./scripts/android/build_android.sh --pgo-profile-only`, which resolves
  the upstream commit, builds the simulator, stages the native inputs, and runs
  the collector, then stops
- uploads the profile alone as `r47zen-<upstream short>-<android short>-pgo-profile`
  and outputs its artifact id, `pgo_profile_artifact_id`, for
  [`android-build-test-package`](#android-build-test-package) and
  [`android-tests`](#android-tests), and uploads the whole collector output,
  profiles, logs, and the collection log, as `-host-core-pgo`

It runs on the same runner image as the other jobs. The build job and
`android-tests` start together when it ends, and both use its one file: a
second collection of the same commit gives different bytes, since the
collector's program fixtures redraw and fire timers on the clock, and a
profile that differs a little can compile a different library
([04](04-native-core-and-jni.md)).

### `android-build-test-package`

This is the main Android build, packaging, and artifact lane.

It:

- provisions Java, the [Gradle cache](#gradle-cache), the Android SDK, NDK,
  CMake, and xlsxio.
  The Android SDK provisioning (writable SDK root, setup-android for adb,
  license acceptance, pinned-package install, and SDK cache) is centralized in
  the `./.github/actions/setup-android-sdk` composite action shared by every
  Android job that builds or tests; an `include-emulator` input adds the
  emulator and system image for the test and release jobs and leaves them out
  of this build lane. One step plans both shapes, the cache paths and the key,
  whose emulator shape adds the test API level, and one restore, install, and
  save follow it. The signing jobs use `setup-signing-tools` instead (see
  [Signing isolation](#signing-isolation))
- syncs the authoritative upstream tree
- downloads the profile [`collect-pgo-profile`](#collect-pgo-profile) uploaded,
  by the artifact id it outputs, and points `R47_PGO_PROFILE_PATH` at it for the
  whole job
- runs `scripts/android/check_native_format.sh` before the build, since it
  needs only the pinned NDK's `clang-format`: it checks the Android-owned glue
  and the host C under `scripts/` against
  `android/app/src/main/cpp/r47zen/.clang-format`
- runs `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh`, the
  release lane's build path: it builds the APK and the bundle with that profile
  in one Gradle run, and fails unless the release library's compile database
  records the profile. `upstream-simulator-sanity` runs upstream's stock suite,
  so this job does not run it again
- runs `scripts/security/check_native_hardening.sh` on every packaged arm64
  `libr47zen.so` and fails the job when a mitigation is missing: AArch64
  branch protection (BTI/PAC), full RELRO, a non-executable stack, no
  writable-and-executable segment, no text relocations, the imports the NDK's
  stack protector and `_FORTIFY_SOURCE` leave (`__stack_chk_fail` and at least
  one `__*_chk` entry), and no export but
  `JNI_OnLoad` and the test bridge's entry points (`check_native_exports.sh`)
- runs `scripts/android/run_native_clang_tidy.sh`, which
  runs the pinned NDK's `clang-tidy` with
  `android/app/src/main/cpp/r47zen/.clang-tidy` over the glue, reading the
  compile commands of a replay of the build's configure step with the
  program-load test bridge on, so the bridge-only code is checked too, and
  fails on any finding or on a glue `.c` no database compiles, and when the
  config passes a seeded call that swaps two arguments
- runs `cd android && ./gradlew lint` explicitly because normal Gradle builds do
  not run lint automatically
- runs `scripts/android/run_library_min_sdk_seed.sh`, which sees
  `:app:checkLibraryMinSdk` refuse a seeded library that asks for minSdk 26 on
  the release and the instrumented-test classpath, then runs it on the real
  ones ([the minSdk floor](01-build-and-source-layout.md#the-minsdk-floor))
- runs `scripts/android/run_detekt.sh`: detekt's default rule set and the
  reflection ban `android/app/detekt.yml` adds, with type resolution, over the
  main, unit-test, and instrumented-test Kotlin sources
  against the `android/app/detekt-baseline-<variant>.xml` files, failing on a new
  finding and on a baseline entry the code no longer matches
- verifies that the
  [app-module paths](01-build-and-source-layout.md#canonical-versus-staged-native-inputs)
  stay absent and that staging remains build-only under
  `android/.staged-native/cpp`
- builds the dev-prerelease APK and bundle unsigned: the job holds no
  prerelease signing input, so AGP writes `app-release-unsigned.apk` and an
  unsigned `app-release.aab`, and the job fails if the APK is reported signed
  or the bundle carries a JAR signature. The bundle, which no dev prerelease
  publishes, is kept as the `r47zen-<upstream short>-<android short>-bundle`
  artifact, so every run builds the format Play takes
- after the APK upload, runs
  `scripts/workload-regressions/run_upstream_suite_android_config.sh`:
  upstream's suite as the app builds the core, with mini-gmp, R47, and the
  compiler and flags the release's `compile_commands.json` records
  ([08](08-tests-and-contracts.md#upstream-suite-on-the-apps-configuration)).
  The job's build-log artifact carries its log and the suite's
- then builds that suite for the release's own target, arm64, with
  `R47_SUITE_TARGET=app`, and uploads it as
  `r47zen-<upstream short>-<android short>-upstream-suite-arm64` for
  [`upstream-suite-arm64`](#upstream-suite-arm64). A failure marks the step and
  leaves the job alone, so it stops no dev prerelease
- then runs
  `scripts/keypad-fixtures/report_keypad_fixture_drift.sh`: it exports the
  keypad scenes of the core it built and lists in the log and the step summary
  what differs from the tracked fixtures the JVM tests read, up to 12 changes a
  scene, with a warning that counts the scenes. The tracked scenes name one
  upstream commit and this repo tracks HEAD, so drift after an upstream move
  passes. A failed export, a scene it cannot read, drift with no upstream move,
  or 10 minutes marks the step failed and leaves the job alone, so it stops no
  dev prerelease; upstream moves most days, so the third holds only until
  upstream next moves after a re-export. The build-log artifact carries the
  exporter's log
- uploads the build log and the unsigned APK as
  `r47zen-<upstream short>-<android short>-unsigned` for `sign-dev-prerelease`

That means `collect-pgo-profile` and this job together own the full
normal-pull-request host-core optimization sequence:

- the host-side PGO collector runs in `collect-pgo-profile`, through the same
  wrapper, and produces the `.profdata` artifact CI uploads;
  `collect_host_pgo_profile.sh --help` names what it trains on
- the canonical host workload set of the five imported `.p47` fixtures remains
  the focused Android bridge compatibility harness exposed by
  `scripts/workload-regressions/run_workload_regressions.sh`, not the CI PGO
  corpus. That harness also runs as the dedicated
  `host-workload-regressions` lane in `linux-ci.yml` on every pull request and
  every push to `main` or `github_ci` (no
  emulator), where it both proves fixture liveness and asserts the seeded
  `NQueens.p47` (`N = 8`) numeric result against the independently verified
  8-queens solution; a wrong result fails that lane
- the same `host-workload-regressions` lane then reruns the corpus through
  `scripts/workload-regressions/run_workload_regressions_sanitized.sh`, which
  rebuilds the staged core and Android bridge under AddressSanitizer (the hard
  gate -- a memory error fails the lane) and UndefinedBehaviorSanitizer
  (recoverable report mode, so upstream-owned core UB surfaces for triage
  without failing). The dense, non-deterministic `SPIRALk` plot is bounded by
  the outer timeout and degraded to coverage; the other four fixtures must
  complete. No emulator
- the same `host-workload-regressions` lane then runs
  `build_calculator_thread_harness.sh`, which rebuilds
  the staged core and Android bridge under AddressSanitizer and runs upstream's main
  loop on a thread of its own, as the app does: keys during a computation, `EXIT` and
  `R/S`, cancel, OFF, saves, and key sequences through upstream's key path. It
  first fails on any route from a JNI entry to core code. It runs with
  `--coverage`, so the artifact also carries
  `calculator-thread-harness-coverage.txt`, the share of lines the cases run in
  upstream's key path and in each glue file, numbers that fail nothing. No
  emulator
- the same `host-workload-regressions` lane then runs
  `run_upstream_hal_contract.sh` on the synced `src`. The `run_workflow_contracts.sh`
  step runs it too, but before the sync, where it finds no core and checks only its
  checkers
- the same `host-workload-regressions` lane then runs
  `scripts/workload-regressions/build_bridge_tsan_harness.sh`, which rebuilds the
  staged core and Android bridge under ThreadSanitizer and races the key and service
  pushes and the UI read path against the calculator thread -- the concurrency surface
  the ASan/UBSan runs never race. A data race or lock-order
  inversion in the Android-owned bridge fails the lane; upstream-core races are
  deferred to the empty, upstream-scoped `bridge_tsan_suppressions.txt`. No
  emulator
- the same `host-workload-regressions` lane then reruns the corpus through
  `scripts/workload-regressions/run_workload_regressions_tsan.sh`, under
  ThreadSanitizer, with `halt_on_error=1`: the harness's worker runs each program as
  the calculator thread while the main thread watches it and stops it with keys, so
  a data race between them fails the lane. `SPIRALk` alone may end on the outer
  timeout as degraded coverage. No emulator
- the collector still resolves `clang` and `llvm-profdata` from that same
  pinned NDK, while `collect-pgo-profile` installs the matching host
  `libclang_rt.profile` runtime for the derived LLVM major through the explicit
  CI package step
- the Android emulator lane remains narrower and still owns only the five
  staged `.p47` `PROGRAMS` fixtures
- the APK and bundle come out of this job's wrapper-owned build step, built with
  the profile, with the wrapper's check that the release library's compile
  database records it, so the build log records the build that consumes the
  profile and the check

This lane is the canonical reference for the full Android dev-prerelease build
contract.

Because this lane syncs the authoritative upstream core before staging and
native build, it is also the first owner of Android HAL drift against new
upstream `PC_BUILD` helper symbols: when upstream starts calling a HAL function
the Android HAL does not export, this lane fails to link at
`:app:buildCMakeRelWithDebInfo`. Treat that class of failure as a repo-owned
Android HAL compatibility defect, not as an upstream-core bug, and add the
symbol under `android/app/src/main/cpp/r47zen/hal/`.

### `sign-dev-prerelease`

This job signs the APK `android-build-test-package` built and packages it for
publication. It runs whenever the build lane runs, pull requests included.

It:

- checks out this repository only and provisions the build JDK and the pinned
  build-tools through `setup-signing-tools`; it runs no upstream sync, Gradle,
  compiler, or emulator, and restores no Actions cache
- signs with the prerelease key on push, schedule, and dispatch, and with a
  throwaway key generated in-job on a pull request, so PR-head scripts never
  see the real key and fork pull requests, which receive no secrets, still
  produce an installable APK
- collects packaging evidence for the signed APK: expected ABIs, 16 KB zip
  alignment, ELF `LOAD` segment alignment, the four compliance assets the build
  packages (`COPYING`, `LICENSE.txt`, `SOURCE`, `THIRD-PARTY.spdx.json`), whose
  absence fails it rather than letting it write a stand-in
  (`check_compliance_assets.sh`), an SPDX inventory that locates each module in
  its repository with its checksum and license, lists every linked component,
  and relates every package to the app (`r47_contracts/spdx_inventory.py`), no library exporting the test bridge or a
  `main` (`check_shipped_symbols.sh`, which also reads the bundle's libraries),
  each library's GNU_RELRO ending on a 16 KB boundary or where its LOAD ends, and
  for a bundle, `BundleConfig.pb`'s uncompressed native libraries at
  `PAGE_ALIGNMENT_16K`, which Play requires from 2027-02-01
  (`r47_contracts/page_alignment_16k.py`), the signer
  certificate digest, the dev version, the upstream release the core is
  (`upstream_version`, `VERSION1` from `src/c47/defines.h` when upstream's tag
  of that name points at the core commit, else an empty line, which the release
  notes show as `C47 custom build`; read by
  `scripts/android/read_upstream_version.sh` in the build job), and the host
  tools that generated shipped code (`host_tools`, the Meson, Ninja, C compiler,
  and FreeType versions `scripts/android/describe_host_tools.sh` reads in the
  build job: the build dependencies take whatever the runner image's archive
  holds, and `ttf2RasterFonts` renders the LCD fonts with FreeType into a source
  the library compiles)
- off `pull_request`, fails unless that digest equals
  `R47_DEFAULT_PRERELEASE_SIGNER_CERT_SHA256` in
  `android/r47-defaults.properties`, so a dev APK signed by any other key is
  never published; a pull request's throwaway key is not held to it. The
  README repeats the pin for people who verify a dev APK by hand, so rotating
  the prerelease key is a commit that changes both;
  `scripts/android/run_published_artifacts_verifier_contract.sh` holds the
  two equal and this comparison in place
- uploads the Android packaging artifact bundle
  `r47zen-<upstream short>-<android short>`, which ships the APK
  `r47zen_<dev version>_<upstream short>_<android short>.apk`

### `upstream-suite-arm64`

This is the one job that runs the arm64 code the app ships. The APK builds on
x86-64, and `android-tests` runs an x86_64 build on an x86_64 emulator, so no
other job executes arm64 code, and the PGO profile the release applies to arm64
code is collected on x86-64. The job runs on an `ubuntu-26.04-arm` runner:

- checks out this repository alone: no upstream sync, no SDK, no compiler
- fails at once, naming the package job's build step, when that step did not
  build the suite, which it reports as the job output `suite_arm64`
- downloads the tar `android-build-test-package` built, which holds upstream's
  suite built for the release's target with the release's flags and profile,
  linked static against the NDK's Bionic, and the files the suite reads
- unpacks it in the project root and runs
  `R47_SUITE_RUN=android/build/upstream-suite-app-target/testSuite bash scripts/workload-regressions/run_upstream_suite_android_config.sh`,
  which checks the run as the x86_64 step does
  ([08](08-tests-and-contracts.md#upstream-suite-on-the-apps-configuration))
- uploads its log and the suite's as
  `r47zen-<upstream short>-<android short>-upstream-suite-arm64-log`

It holds no secret. `ci-required` waits on it, so a failure here turns
`ci-required` red. It stops neither the dev prerelease nor, through
[`require-green-ci`](#require-green-ci), the release of that pair:
`publish-main-snapshot` does not wait on this job.

### `android-tests`

This job covers the Android-owned JVM and instrumentation suites, on the code
the dev APK ships, as [`verify-production-release`](#verify-production-release)
does for a release.

It:

- needs [`collect-pgo-profile`](#collect-pgo-profile) and downloads its PGO
  profile, the one the dev APK's library is built with, by the artifact id that
  job outputs; `R47_PGO_PROFILE_PATH` points at it for the whole job, so every
  Gradle build here, the instrumented one, the connected tests', and the
  shipped-shape one, compiles the release library with it. It runs beside the
  build job, which needs the same profile and nothing from this one
- provisions the same toolchains and upstream sync inputs as the build lane
- builds the shipped-shape release for the launch smoke first: `assembleRelease`
  for `x86_64` with R8, resource shrinking, the profile, and no test bridge,
  signed with the throwaway key below, kept apart because the next build
  writes the same outputs with R8 off. It reads the APK's package, the `.dev`
  one `android/app/build.gradle` adds, from AGP's `output-metadata.json`, and
  runs `check_native_test_seams.sh` on the `x86_64` library before it is
  stripped, since that next build compiles the library again with the test
  bridge
- runs one focused Gradle invocation for `:app:assembleRelease`,
  `:app:assembleReleaseAndroidTest`, `:app:testReleaseUnitTest`, and the Kover
  coverage reports (`:app:koverXmlReportRelease`, `:app:koverHtmlReportRelease`,
  `:app:koverLogRelease`) with `r47.releaseChannel=dev`,
  `r47.testBuildType=release`, and temporary `r47.releaseMinify=false` plus
  `r47.releaseShrinkResources=false`. The Kover step publishes a per-class JVM
  unit-test coverage report so the JNI-facing Kotlin coverage is visible
- then runs `scripts/android/coverage_gate.sh`, which parses that Kover release
  report through `check_kover_coverage.py` and fails the lane if overall line coverage drops below the floor
  (`R47_DEFAULT_COVERAGE_MIN_TOTAL_LINE_PERCENT` in
  `android/r47-defaults.properties`, set by hand just below the last
  measurement, over every hand-written class, the activities included) or if a
  class in its `SEAM_CLASSES` list,
  `GraphGestureFlusher` or `NativeFileRequestGate`, loses full line coverage;
  it exits 2 when the report is missing rather than build one with other
  properties, and `run_test_integrity_contract.sh` proves each verdict on
  seeded reports
- then runs `scripts/android/mutation_spot_check.sh` on every event, which
  fails the job when a seam mutant survives (see
  [08-tests-and-contracts.md](08-tests-and-contracts.md)), and
  `scripts/android/native_mutation_spot_check.sh`, which does the same for the
  glue's host contracts
- uses that single task graph to refresh staged native inputs, build the
  dev-release APK, assemble the instrumentation APKs, and run the JVM suite without a
  second full `build_android.sh` pass
- generates a throwaway keystore in-job on every event for the connected-test
  installs: the emulator needs installable release-path APKs, not the
  published signing identity, and this job compiles and runs the upstream core,
  so it never receives the prerelease key
- creates or restores an `x86_64` emulator snapshot at
  `R47_DEFAULT_ANDROID_TEST_API_LEVEL`, whose major must reach the target SDK,
  on the hardware profile `R47_DEFAULT_ANDROID_TEST_AVD_PROFILE`, which every
  emulator step boots and the AVD cache key names: a cache hit skips the
  snapshot step, so a profile the key did not name would boot the cached device
- runs `scripts/android/run_connected_android_tests.sh`, which invokes
  `connectedReleaseAndroidTest` once per non-fixture Android instrumentation
  class and once for the full `ProgramFixtureInstrumentedTest` class with the
  temporary ABI override from `r47.abiFilters`, that throwaway key, and
  configuration cache enabled, then, on the same emulator,
  `scripts/android/run_shipped_build_smoke.sh` on the shipped-shape APK:
  install, start, wait for the first frame, type 2 ENTER 3 +, and fail on a
  died or restarted process or a crash buffer naming the package
- on every run that publishes, and on a dispatch with `sixteen_kb_smoke`, boots a
  `google_apis_ps16k` image at `R47_DEFAULT_ANDROID_16KB_TEST_API_LEVEL` and runs
  `scripts/android/run_16kb_runtime_smoke.sh`, which needs 16 KB pages and runs one
  recreation probe; a pull request or a `github_ci` push does not run it. A run
  publishes when `upstream-release-gate`'s `publishes` output is true: a push,
  nightly, or dispatch on `main` whose commit pair has no published APK yet, so
  every pair a release can ship has run this smoke. Its AVD is
  `test-16kb`, apart from the instrumentation AVD `test`, which the job caches
  under a key that names the installed emulator and system image revisions,
  read from their `source.properties`: a snapshot boots only on the emulator
  that made it, and the SDK cache does not pin the emulator.
  `android-release.yml`'s twin keys its snapshot the same way
- on every run that publishes, and on a dispatch with `min_sdk_tests`, runs the
  same instrumented set on a `default` `x86_64` image at
  `R47_DEFAULT_ANDROID_MIN_SDK`, under the AVD `test-min-sdk`: the app installs
  from that level, and every other row runs the target or the newest 16 KB image.
  A pull request or a `github_ci` push does not run it, since the row costs a
  boot and the whole set. `test_device_test_api_contract.py` holds both rows and
  the publish to the `publishes` output.
  A class whose `@SdkSuppress` floor the device is below runs nothing by design,
  so `run_connected_android_tests.sh` skips it and logs why rather than failing
  its zero-test guard: at API 24, `DocumentLoopInstrumentedTest` (26) and
  `ClipboardRoundTripInstrumentedTest` (29)
- uploads logs plus JVM, instrumentation, and Kover coverage
  (`android/app/build/reports/kover`) reports in the Android test artifact
  bundle `r47zen-tests-<upstream short>-<android short>`; when the outer
  timeout stops a selection, the logs include the device log and an
  `adb bugreport` taken then
  ([08-tests-and-contracts.md](08-tests-and-contracts.md) says what they hold)

The hosted instrumentation lane relies on:

- `ProgramFixtureInstrumentedTest` plus
  `scripts/android/run_connected_android_tests.sh` for the READP load-and-run
  matrix over the host workload set, the fixtures
  `REQUIRED_PROGRAM_FIXTURE_SPECS` in `run_workload_regressions.sh` lists. The wrapper runs each non-fixture Android instrumentation
  class in a `connectedReleaseAndroidTest` selection of its own, because a
  comma-joined class filter runs only its first class, and the complete
  `ProgramFixtureInstrumentedTest` class in one last bounded selection. That
  grouped PROGRAMS selection
  still includes the `MANSLV2` bounded-stop regression: it resets to the
  upstream `doFnReset(CONFIRMED, false)` baseline before load, presses `R/S` on the
  same key buffer as the live keypad, and fails the
  Android lane if the grouped fixture selection hits the outer timeout. The
  grouped harness reads the state the calculator thread publishes, which never
  waits for rest, and performs bounded stop-and-reset cleanup before the
  activity closes so one long-running fixture cannot strand the next grouped
  case on CI
- the one-class release-path selections of `FactorsInstrumentedTest`,
  `ClipboardRoundTripInstrumentedTest`, `DisplayDescriptionInstrumentedTest`,
  `DisplayLifecycleInstrumentedTest`, `DocumentLoopInstrumentedTest`,
  `GraphRedrawInstrumentedTest`, `GraphTouchStressInstrumentedTest`,
  `KeypadTouchInstrumentedTest`, `StorageAccessCoordinatorInstrumentedTest`,
  `SystemBarInsetsInstrumentedTest`, and `AccessibilityChecksInstrumentedTest`
  for Android math, Copy and Paste through the clipboard, the LCD's text for a
  screen reader, passive lifecycle LCD preservation, the file loop through the
  core, redraw-path sanity, extreme graph-touch restore-bounds stress, key
  touches on the real activity, SAF coordination, system-bar insets, and
  Google's accessibility checks in every label mode on the same signed release
  test install path

The JVM segment of this lane also keeps graph-touch gating regression coverage
in the same run through `GraphGestureAccumulatorTest`,
`ReplicaOverlayGoldenTest`, and `MainActivityPreferenceControllerTest`,
including bounded queued-pan backlog capping, bounded per-apply pan
splitting, settings-gate behavior, multi-touch pointer continuity, graph-touch
preference dispatch, and the widened queue-clamp zoom configuration shipped by
`MainActivity`.

Use this lane when the task touches SAF, lifecycle, activity behavior,
instrumentation fixtures, or Android-only test seams.

### `publish-main-snapshot`

This job runs when `upstream-release-gate`'s `publishes` output is true, the one
condition the minSdk row and the 16 KB smoke also read, after the release gate,
the simulator sanity lane, the build, the dev signing, and the device tests
succeed. It waits on
`python-contracts` through the build job, which needs it, so a failed contract
suite publishes nothing. It does not wait on `upstream-suite-arm64`, which only
`ci-required` names.

It publishes on `main` for push, schedule, and manual-dispatch CI runs after
the required verification lanes pass.

It downloads the packaging artifact bundle `sign-dev-prerelease` uploaded,
archives the packaging evidence as
`r47zen_<dev version>_<upstream short>_<android short>_packaging-evidence.zip`,
which also holds the build's R8 `mapping.txt` and `native-debug-symbols.zip`
([symbolizing a crash](#symbolizing-a-crash)),
and publishes the signed dev-prerelease tagged
`r47zen-<upstream short>-<android short>-dev` and titled with the APK's stem,
through `scripts/android/publish_github_release.sh`, which keeps a new one a
draft until its files are attached, as the production release does.
The tag stays commit-only because `upstream-release-gate` keys on it. A rebuild
of the same commit pair names its APK by its own run, so the job first deletes
the tag's earlier assets; until the new ones land the tag carries no APK,
which the gate reads as unpublished. The notes name the dev version, the
upstream commit with its `C47 <version>`, or `C47 custom build` when the core
commit is no release tag, the Android commit, and the signing certificate,
and the run summary links the release and the APK.

Beside the APK it attaches `<APK stem>_core-source.tar.gz`, the source of the
core the APK is built from, which `scripts/android/archive_core_source.sh`
writes with git alone from the URL and commit `resolve-upstream-core` resolved;
the job fails when the build's metadata names another core (below).

This prerelease is intentionally separate from the manual production release
channel. The APK uses a dedicated prerelease signing key and never reuses the
production release key.

The real prerelease key reaches `sign-dev-prerelease` alone, and only off
`pull_request`. `publish-main-snapshot` is `main`-only, so a throwaway-signed
pull request build is never published.

### `ci-required`

This is the job to require as a status check if `main` ever gets branch
protection, not the individual test jobs. Nothing requires it: `main` takes
direct pushes by maintainer decision, so a red `ci-required` reports the
failure but blocks no push. It runs with `if: always()`, `needs` every job of
the workflow but `publish-main-snapshot`, and reads their results from
`toJSON(needs)`, so its `needs` list is the only list of required jobs: a job
added there is checked with no second edit. `test_required_jobs_contract.py`
fails when a new job is neither needed nor named in its exemption table, and
runs the step on planted results.
`sign-dev-prerelease` is in the set because it runs the packaging evidence
checks on the bytes that ship.

GitHub reports a skipped required job as passing, so requiring the test jobs
directly could report green when the release gate skipped them
(a re-run of an already-released upstream and overlay state). `ci-required`
closes that: it passes when the gate legitimately skipped the lane
(`should_run != true`), and otherwise fails unless every test job genuinely
succeeded, so a skipped, canceled, or failed test job cannot report green
through a required check; a run with no needed job exits 2.
`publish-main-snapshot` is intentionally not one of its dependencies because
it is a publish lane, not a verification lane, and is skipped off `main`.

## Production release workflow

The protected production workflow is `.github/workflows/android-release.yml`.
[12-cutting-a-release.md](12-cutting-a-release.md) is the procedure for
dispatching it, recovering from a refusal, and re-releasing a past build; this
section is what each job does.

```mermaid
flowchart TD
  A[workflow_dispatch]
  B[resolve-release-inputs]
  C[resolve-upstream-core]
  G[require-green-ci<br/>the pair's -dev release]
  O[collect-release-pgo-profile<br/>unsigned, no secrets]
  E[build-production-release-bundle<br/>unsigned, no secrets]
  S[sign-production-release<br/>production-release environment]
  D[sign-dry-run<br/>dry run only, key made in the job]
  V[verify-production-release<br/>emulator, throwaway key]
  SRC[package-core-source<br/>git only, no secrets]
  W[verify-signed-artifacts<br/>before publication]
  I[publish-production-release]
  J[versioned GitHub release]
  P[upload-to-play<br/>play-upload environment, keyless]
  K[the selected Google Play track]

  A --> B
  A --> C
  B --> G
  C --> G
  G --> O
  O -->|PGO profile| E
  O -->|PGO profile| V
  G --> E
  B --> E
  C --> E
  E --> S
  E --> D
  B --> V
  C --> V
  V --> S
  V --> D
  S --> W
  D --> W
  S --> I
  V --> I
  W --> I
  B --> SRC
  C --> SRC
  SRC --> I
  I --> J
  I --> P
  P --> K
```

### `collect-release-pgo-profile`

Runs on `main`, or in a dry run, after the two resolve jobs and
`require-green-ci`, and holds no signing input. It calls the same
`collect-pgo-profile.yml` as [`collect-pgo-profile`](#collect-pgo-profile), with
`release: true`, which names the artifacts for the release version, builds
xlsxio from source with no Actions cache, as every release job does, and keeps
the collector output 30 days rather than 14. It uploads the profile alone, and
the whole collector output, as `-pgo-profile` and `-host-core-pgo`.
`build-production-release-bundle`
and `verify-production-release` both download that one file, by the artifact id
it outputs, so they start together and the device tests run the code the shipped
library is built with.

### `build-production-release-bundle`

This workflow:

- resolves the upstream commit through
  `scripts/upstream-sync/upstream.sh resolve --latest`, so a production release
  ships the same newest upstream HEAD that CI builds and tests, never a frozen
  older revision; the resolved commit is recorded in the release notes and
  `BUILD-METADATA.txt` (the tag is `r47zen-v<version>`), so the artifact stays
  traceable after the fact
- accepts an optional `upstream_commit` dispatch input as a CI-reachable
  roadblock pin: when set to a full 40-character commit SHA,
  `resolve-upstream-core` resolves `--locked --commit <sha>` and the release is
  built from exactly that revision. An abbreviated SHA is refused before any
  fetch, since a shallow fetch accepts only a full one; `BUILD-METADATA.txt`
  records the full SHA to paste.
  This is the supported way to reproduce or re-release a past
  `BUILD-METADATA.txt` commit
  ([re-releasing a past build](12-cutting-a-release.md#re-releasing-a-past-build)). Leaving it blank ships the latest HEAD. Holding a
  revision locally instead is done through the Git-ignored `upstream.lock`, never
  by pinning the Git-tracked `upstream.source`
- syncs the resolved authoritative upstream tree
- downloads the profile [`collect-release-pgo-profile`](#collect-release-pgo-profile)
  uploaded, by the artifact id it outputs, and points `R47_PGO_PROFILE_PATH` at
  it for the whole job
- runs `R47_RELEASE_CHANNEL=prod ./scripts/android/build_android.sh --run-sim-tests`
  with the release's version code and name, the build path
  [`android-build-test-package`](#android-build-test-package) runs for a dev
  build: it builds `:app:assembleRelease :app:bundleRelease` with that profile
  in one Gradle run, unsigned and without the test bridge, and fails unless the
  release library's compile database records it; `--run-sim-tests` runs upstream's
  stock suite, since this workflow has no sanity job; it does not run upstream's
  suite on the app's configuration, which would be a new gate on a release
  ([08](08-tests-and-contracts.md#upstream-suite-on-the-apps-configuration))
- holds no signing input: no environment, no secret, no keystore (see
  [Signing isolation](#signing-isolation))
- takes the release's two numbers from `android/r47-defaults.properties`,
  which names the next release: `R47_DEFAULT_ANDROID_VERSION_CODE` and
  `R47_DEFAULT_ANDROID_VERSION_NAME`. `resolve-release-inputs` runs
  `scripts/android/check_next_release.sh`, which holds every check on the two
  numbers below and refuses the run unless the dispatch's
  `confirm_version_code` and `confirm_version` equal them, so a typo stops
  before anything builds
- holds the code to a plain counter for Play uploads: exactly the previous
  production release's code plus one. `resolve-release-inputs` reads the
  previous code, tag, and version with
  `scripts/android/resolve_previous_release.sh`, from the production release
  bodies (the `Android version <name> (<code>)` line this workflow writes),
  refuses any other value, and caps the code at 100000. Play's ceiling is
  2100000000 and a code can never be lowered or reused, which is why a
  `YYYYMMDDVV` date code, already above 96% of the ceiling, is rejected. Codes above the cap in older releases are ignored by the check.
  An `allow_overwrite` re-cut keeps the previous release's code and version
  and must set `play_track` to `none`: Play takes a code once, across every
  track
- holds the version to the [version rules](10-writing.md#version-numbers)
  with `scripts/android/check_release_version.sh`: a plain
  `major.minor.patch`, the MINOR step with PATCH 0 when a `feat` commit, or
  one with a `!` or no type, changed `android/app/src/main/` since the commit
  the previous release was built from (`android_source_commit` in its APK
  evidence), and the PATCH step otherwise. The diff and the log need that
  commit, so `resolve-release-inputs` checks out with `fetch-depth: 0`
- derives the release tag `r47zen-v<version>` and the title
  `R47 Zen <version>` once, in `check_next_release.sh`, which
  `resolve-release-inputs` runs with no upstream code; the tag-exists guard
  and the publish step read the same value
- follows Android's own split: each release uses a higher integer
  `versionCode`, and `versionName` is the user-visible string, here a SemVer
  version
- names the run `Android Release <version> (<code>) -> <play_track>`, or
  `-> dry run`
- fails if AGP reports a signed APK or the bundle carries a JAR signature
- has the wrapper read the upstream release the core is with
  `scripts/android/read_upstream_version.sh`, empty unless the core commit is
  that release's tag, and pass it to Gradle as `r47.upstreamVersion` for the
  About line's core line
  ([01](01-build-and-source-layout.md#checked-in-defaults))
- uploads the release build logs, and the unsigned APK, unsigned AAB,
  `mapping.txt`, and `native-debug-symbols.zip` as
  `r47zen_<version>_<upstream short>_<android short>-unsigned`

### Dry run

The `dry_run` input, off by default, runs the release lane on any branch and
publishes nothing, so a change to the lane runs before the release that needs it.
`resolve-release-inputs` turns the ref, `dry_run`, and `play_track` into one
`mode` output through `scripts/android/resolve_release_mode.sh`: `dry-run`,
`github` (publish on GitHub only), or `play` (then upload to the track). It
refuses a dry run with any `play_track` but `none`, and a real release from any
ref but `main`, before anything builds. Every later job's condition reads that
`mode`, not the inputs, and a job with no condition runs whenever the resolve
job succeeded. The build and both verify jobs run in every mode.
`sign-production-release` and `publish-production-release` never run in a dry
run, and `upload-to-play` runs in `play` only. A
real release skips `sign-dry-run`, an ancestor of the last two through
`verify-signed-artifacts`, and GitHub skips a job behind a skipped ancestor
unless its `if` names a status function, so both take `always()` and require
each of their needs to have succeeded. [`sign-dry-run`](#sign-production-release) signs the same bytes with a key it
generates and throws away, binding no environment and naming no secret.
`verify-signed-artifacts` then holds the artifacts to that key's certificate in
place of the tracked pin. `test_release_mode_contract.py` runs the mode script
for every combination of the three inputs and simulates each job's condition as
GitHub runs it, so each mode runs exactly its jobs, and a refused one nothing
after the resolve job; `scripts/android/run_release_dry_run_contract.sh` holds
the rest, each on seeded copies first. A dry run checks the lane's steps, not
the release key, the environments, the attestation, or Play;
[12](12-cutting-a-release.md#dry-run) gives the command.

### `require-green-ci`

Before the build, it asks for android-ci's `-dev` release of the release's exact
commit pair, `r47zen-<upstream8>-<android8>-dev`, and refuses the run unless that
release carries an APK: android-ci publishes it only after the build job and
the device tests passed on that pair, so a core that moved since the last run on
`main` stops here instead of shipping untested by the format check, clang-tidy,
detekt, and the coverage gate, none of which the release lane runs; it runs its
own hardening check on the signed library. The contract suite gates that
publish through the build job, so it stops a release too; the arm64 suite gates
`ci-required` but not the publish, so it does not. `scripts/android/require_green_ci_pair.sh`
reads the release, and `run_green_ci_pair_contract.sh` holds it on fixtures. A
dry run off `main`, which android-ci publishes nothing for, gets a warning.

### `sign-production-release`

The only job that reads the release upload key, and the only job bound to the
`production-release` environment. `sign-dry-run`, the dry run's stand-in, runs
the same steps with a key it makes. It:

- starts after `verify-production-release` ends, since that job runs upstream
  code beside the build's bytes
- downloads the unsigned assets by the artifact ID the build job's upload
  returned, not by name: any job's token can replace an artifact under its
  name, and a replacement gets a new ID, so a swap is never the artifact
  fetched. Every later download of a signed artifact goes by the ID the
  signing job's upload returned, for the same reason
- checks out this repository only and provisions the build JDK and the pinned
  build-tools through `setup-signing-tools`; it runs no upstream sync, Gradle,
  compiler, or emulator, and restores no Actions cache
- decodes `R47_RELEASE_STORE_FILE_BASE64` into `RUNNER_TEMP` for the signing
  step alone and signs the unsigned APK and AAB with
  `scripts/android/sign_android_artifacts.sh`, reading
  `R47_RELEASE_KEY_ALIAS`, `R47_RELEASE_STORE_PASSWORD`, and
  `R47_RELEASE_KEY_PASSWORD`
- removes the decoded key in the signing step's exit trap and again in an
  `if: always()` step
- collects packaging evidence over the signed bytes, the upstream version
  included, through `scripts/android/collect_release_evidence.sh`, which both
  signing jobs run, and uploads the signed AAB artifact bundle
  `r47zen_<version>_<upstream short>_<android short>` and the signed APK
  artifact bundle `r47zen_<version>_<upstream short>_<android short>-apk`,
  which ship `r47zen_<version>_<upstream short>_<android short>.aab`,
  `r47zen_<version>_<upstream short>_<android short>.apk`,
  `BUILD-METADATA.txt`, `SHA256SUMS.txt`, `mapping.txt`,
  `native-debug-symbols.zip`, and the compliance-assets payload

### `package-core-source`

Runs on `main`, or in a dry run, with no secret and no write token. It runs
`scripts/android/archive_core_source.sh` on the URL and commit
`resolve-upstream-core` resolved, never on the build job's word, and uploads
`<release stem>_core-source.tar.gz`: upstream's tree at that commit under
`c47-<commit>/`, without `docs/`. A published APK is object code of the GPL-3.0
core, and section 6(d) lets a distributor point at source on another party's
server only while it ensures the server keeps it, which this repository cannot
ensure for upstream's GitLab, so every published binary carries the core's tree.
`docs/` holds the manuals, from which nothing in the app is built:
measured on upstream's 8e872462c9, a whole archive takes 104 MB compressed and
one without `docs/` 12 MB. Only git runs, fetching objects and writing the
archive; no upstream code executes. This repository's own source is the release
tag's.

### `publish-production-release`

This workflow job:

- downloads the signed AAB and APK workflow artifact bundles, by the IDs
  `sign-production-release` returned, after it, `verify-production-release`,
  and `verify-signed-artifacts` succeed
- downloads the core source archive `package-core-source` made, and fails
  unless its one top directory is `c47-<commit>` for the commit
  `resolve-upstream-core` resolved
- reads every `BUILD-METADATA.txt` value through `read_build_metadata.sh`, one of
  its three checked-out files, beside `stale_release_assets.sh` and the
  `release_assets.py` it runs; `test_sparse_checkout_contract.py` fails a
  partial checkout that leaves out a file its job runs. The build job that wrote the metadata compiled and ran upstream
  code, so a value of the wrong shape for its kind is refused, not used: bash
  arithmetic on a crafted version would run a command in this job. The release summary takes
  the version from `resolve-release-inputs`, which read it from this repository, and
  fails when the metadata disagrees. `upload-to-play`, `sign-dev-prerelease`, and
  `publish-main-snapshot` read it the same way, and `run_build_metadata_reader_contract.sh`
  fails on a bare read in any workflow
- repacks maintainers' packaging-evidence zips for the AAB and APK,
  `<stem>_aab-packaging-evidence.zip` and `<stem>_apk-packaging-evidence.zip`,
  from the collected compliance assets, provenance, mapping, symbols, and
  packaging reports
- attests SLSA build provenance for the APK, the AAB, both
  packaging-evidence zips, and the core source archive with `actions/attest`; after checking that the APK
  and the AAB ship one `THIRD-PARTY.spdx.json`, attests that inventory for both
  with `sbom-path`, since the provenance names this repository's commit alone
  and the inventory names the core's; then verifies each attestation
  against this workflow's identity with `gh attestation verify`, the inventory
  with `--predicate-type https://spdx.dev/Document/v2.3`, before anything is
  published. The README gives users the same commands
- publishes the GitHub release `r47zen-v<version>` titled `R47 Zen <version>`
  through `scripts/android/publish_github_release.sh`, in the order GitHub
  gives for an immutable release: a new release is created as a draft, the
  signed installable APK, the signed Play upload AAB, both packaging-evidence
  archives, and the core source archive are attached, and only then is it
  published and marked latest, so a failed upload leaves a draft and no tag. An
  existing release is edited instead; only an `allow_overwrite` re-cut replaces
  a published file of the same name, and a draft's files, which no reader saw,
  are always replaced, so a rerun completes a failed upload
- on an `allow_overwrite` re-cut, then removes from the tag every file the
  upload did not write, through `scripts/android/stale_release_assets.sh`: each
  file is named after both commits and the upload replaces only a file of the
  same name, so the first cut's five files would stay beside the new ones and
  the next release would refuse two evidence archives. It removes nothing unless
  the release holds every file just uploaded, and never before the upload, so a
  failed upload leaves the first cut whole. The tag stays on the first cut's
  commit; the release records the new one
- hands the signed AAB to [`upload-to-play`](#upload-to-play), which sends it
  to the selected Play track
- writes release notes that state what was checked against which bytes: the
  published APK and AAB for signer, version, ABIs, and checksums; lint, the
  JVM tests, and the instrumentation tests against the x86_64, non-minified,
  throwaway-signed rebuild with the release's PGO profile that
  `verify-production-release` makes of the same commit; the launch of its
  x86_64 build in the shipped shape; and that no lane ran the arm64 library
  the assets carry, beside android-ci's arm64 suite
- names the signing certificate's SHA-256 in the notes and, when the previous
  production release recorded a different one in its APK evidence, adds a
  "Reinstall required" notice naming that release and its certificate:
  Android refuses an update across a signer change. `resolve-release-inputs`
  downloads that evidence and fails when it records no certificate
- names the upstream commit with its `C47 <version>`, or `C47 custom build`
  when the core commit is no release tag, and the Android commit in the notes
- writes a run summary: the release link, the signing certificate, the Play
  track, and the two lines that open the next release

Play Console still owns the publication inputs that no workflow holds:

- the privacy-policy URL field, set to
  `https://ppigazzini.github.io/r47zen/privacy-policy.html`, the page
  `privacy-policy-pages.yml` publishes from the in-app asset (see
  [Other workflows](#other-workflows))
- a reviewed Data safety declaration
- final target-audience and content-rating answers
- final store title, description, screenshots, and feature graphic
- any account-level testing or production-access prerequisites enforced by the
  Play developer account type
- every promotion between tracks; a release dispatched with
  `play_track=production` needs none

The `production-release` environment holds the four `R47_RELEASE_*` secrets
(see [Signing isolation](#signing-isolation)) and admits only `main`, through a
custom deployment branch policy that names it. "Protected branches only" is
not an option here: `main` has no branch protection, so that setting would
refuse every deployment. The environment has no required reviewer, by
maintainer decision: anyone who can dispatch the workflow on `main` gets a
signed release without an approval. Adding one would pause every release at
`sign-production-release`, the only job that uses the environment, until
approved; self-review must stay allowed while there is one maintainer.
`gh api repos/ppigazzini/r47zen/environments/production-release` shows the
live configuration.

### `upload-to-play`

Runs on `main` after `publish-production-release` unless the dispatch sets
`play_track` to `none`, the input's default, and never in a dry run. It is the only job bound to the
`play-upload` environment and the only job that can release to Google Play. It:

- checks out this repository only, downloads the signed AAB artifact bundle,
  and verifies the AAB's provenance attestation with `gh attestation verify`
  against this workflow, so Play receives only the bytes the GitHub release
  attested
- fails unless the AAB's `BUILD-METADATA.txt` records the run's version
  code, and fails before it contacts Google when either `play-upload`
  variable is empty
- writes the `play_release_notes` input, or by default the About line as one
  line, `R47 Zen <version> (<code>), <android8>. Core: C47 custom build
  <core8>.`, with `C47 <version>, <core8>` when the core commit is that
  release's tag, as the en-US release notes; Play refuses more than 500
  characters per language, and so does the job
- exchanges the job's GitHub OIDC token for a short-lived token of the Play
  upload service account through `google-github-actions/auth`. No key exists
  and the job names no secret
- uploads the AAB, `mapping.txt`, and `native-debug-symbols.zip` with
  `r0adkll/upload-google-play` to the `play_track` track as a `completed`
  release named `<version> (<code>) core <upstream short> overlay <android
  short>`; Play Console shows the release name only to the developer.
  `internal` is the internal testing track, `alpha` the closed testing track
  Play Console creates for every app, and `production` the production track,
  where `completed` rolls out to every user once Google approves it
- writes a run summary naming the track and the next step: a promotion in
  Play Console for `internal` and `alpha`, Google's review for `production`

A release on any track still goes through Play review; the API does not skip
it.

Play signs the APKs it delivers with the app-signing key that Play App Signing
holds, a key Google generated; to Play, the release key that signs the AAB is
only the upload key. The two keys stay separate by maintainer decision, and
Play Console's App integrity page shows both certificates. Android updates an
app only with the signer it was installed with, so a Play install and a GitHub
install cannot replace each other; the README tells users so. It publishes
only the release key's certificate: Play's is in no tracked file, so no
contract could hold a README copy of it to the live value.

`scripts/android/setup_play_upload_identity.sh <project>` builds the Google
Cloud half in one run, from Google Cloud Shell or any shell where `gcloud` is
logged in as the project owner, and converges on a rerun:

- the service account `r47zen-play-upload`, with no Cloud role
- the Workload Identity pool `github` and its GitHub OIDC provider `r47zen`.
  The provider's attribute condition admits only a token that carries this
  repository's and its owner's numeric ids, the `play-upload` environment,
  `refs/heads/main`, and this workflow's `workflow_ref`. GitHub never reuses a
  numeric id, so a repository re-registered under the same name cannot pass it
- `roles/iam.workloadIdentityUser` on the account for that repository id

Federation impersonates a service account instead of granting the federated
principal directly, because Play Console grants access only to an email
address. The account reaches Play through Play Console, Users and permissions,
with the R47 Zen app permissions "Release apps to testing tracks" and "Release
to production, exclude devices, and use Play App Signing", and no account
permission. Without the second, a `production` upload fails after the GitHub
release is published.

The `play-upload` environment admits only `main` through a custom deployment
branch policy, as `production-release` does, and holds two variables:
`R47_PLAY_WIF_PROVIDER`, the provider's full resource name, and
`R47_PLAY_SERVICE_ACCOUNT`, the account's email. They are variables, not
secrets: neither grants anything without a token the provider admits. The
script prints both. `gh api repos/ppigazzini/r47zen/environments/play-upload`
shows the live configuration and
`gh variable list --env play-upload --repo ppigazzini/r47zen` the values.

The limits:

- The Play Developer API edits only an app that exists. A new Play app entry
  takes its first bundle by hand in Play Console; this job serves every upload
  after that.
- Google's tracks reference names the internal testing track `qa`, while the
  upload action's documentation, and a public project's working release on
  2026-10-05, use `internal`. If Play answers that the track does not exist,
  this is the first value to check.
- An edit open in Play Console while the job commits its own can fail the job
  with "Precondition check failed". The GitHub release is already published by
  then, so rerun the failed job alone; its artifacts are still there.

### `verify-production-release`

Runs on `main`, or in a dry run, beside the build job and without the
environment, because it holds no secret; the signing jobs wait for both. It
downloads the PGO profile [`collect-release-pgo-profile`](#collect-release-pgo-profile)
collected, a separate artifact, by artifact ID and points `R47_PGO_PROFILE_PATH`
at it for the whole job, so every native build here compiles with the bytes the
shipped library is built with. Collecting a profile in this job instead would
cost job minutes and need not give the same bytes.

It builds `:app:assembleRelease` as it ships, R8, resource shrinking, the
profile, no test bridge, for `x86_64` only, and keeps that APK. It then
rebuilds the release build type for the device tests: Android lint,
`:app:assembleReleaseAndroidTest`, and `:app:testReleaseUnitTest` with
`r47.testBuildType=release` and CI-only `r47.releaseMinify=false` /
`r47.releaseShrinkResources=false`. Every install is signed with a throwaway
verification keystore generated in the job, never the production key. On the
emulator it runs the grouped `connectedReleaseAndroidTest` selections through
`scripts/android/run_connected_android_tests.sh`, then
`scripts/android/run_shipped_build_smoke.sh` on the kept APK: install, start
the launcher activity and wait for its first frame, type 2 ENTER 3 + through
the hardware-key path, and fail if the process died or restarted or the crash
buffer names the package. The smoke runs the minified dex, which the device
tests do not, so a keep rule R8 lost fails it when `JNI_OnLoad` binds its
methods. The emulator is `x86_64`: the arm64 library that ships runs
on no lane, and the published bytes, signed by `sign-production-release`, are
not the ones tested.

### `verify-signed-artifacts`

Runs after whichever signing job ran and before anything is published: on
`main` after `sign-production-release`, in a dry run after `sign-dry-run`. It
downloads the signed APK and AAB workflow artifacts by ID and checks
each against its recorded packaging evidence (signing mode, ABIs, version,
checksums, the signer certificate SHA-256, and a `host_tools` record) with
`scripts/android/verify_published_release_artifacts.sh`.
`publish-production-release` needs this job and downloads the same two
artifacts, so the bytes it checks are the bytes the release attaches and the
attestation covers. It does not read the GitHub release: a release edited after
publication is outside what it proves.

The signer certificate is derived cryptographically in
`sign-production-release` by `collect_packaging_evidence.sh` (`apksigner` for
the APK, `keytool` for the AAB) and recorded as
`artifact_signing_cert_sha256`. The verify lane requires a signed release to
carry it, asserts the APK and AAB share one signer, and asserts both equal
`R47_DEFAULT_RELEASE_SIGNER_CERT_SHA256` in `android/r47-defaults.properties`,
or, in a dry run only, the certificate of the key `sign-dry-run` made.

It then takes `lib/arm64-v8a/libr47zen.so` out of the signed APK and runs
`scripts/security/check_native_hardening.sh` on it with the runner's GNU
`readelf`, since the release build's PGO flags differ from the library
android-ci checks.
The verifier refuses to check a signed release without that pin, so a release
signed by any other key fails before publication. The pin is tracked, so
rotating the signing key is a commit that changes it and the README's copy
together; `scripts/android/run_published_artifacts_verifier_contract.sh` holds
the two equal, and the release notes of the first release under the new key
carry the reinstall notice.

The README's Obtainium section gives only the settings that depend on this
repository's names, and leaves the rest of Obtainium's configuration, its
signer checks among them, to Obtainium; it does not point at the pinned
certificates. It gives each app its own entry, because Obtainium refuses a
download whose package differs from the entry's: a link filter on the APK name
picks the app, and a version regex cuts the version name out of the production
tag `r47zen-v<version>` or the `-dev` title.
`scripts/android/run_version_naming_contract.sh` holds the README's four
regexes and runs them against the names `resolve_android_artifact_metadata.sh`
gives and the tag `android-release.yml` cuts. It offers no one-tap Obtainium
link: GitHub's renderer drops an `obtainium://` link, Obtainium's https
redirect page carries that site's analytics and ad script, and either link
would hold a URL-encoded copy of the regexes that the contract does not read.
The section quotes Obtainium's setting names, which Obtainium can change with
no commit here.

## Other workflows

The Android lanes above are two of the workflows under `.github/workflows/`.
The rest, and what each one gates:

| workflow | runs on | what it does | blocks |
|---|---|---|---|
| `resolve-upstream-core.yml` | `workflow_call` from `android-ci.yml`, `android-release.yml`, `linux-ci.yml`, `windows-ci.yml`, `privacy-policy-pages.yml`, and `codeql.yml`, the lanes that build or scan upstream code or build its manual | resolves one upstream URL and commit per run through `upstream.sh resolve`, refusing any mode but `latest` unless a commit pin is passed | -- (a callee) |
| `collect-pgo-profile.yml` | `workflow_call` from `android-ci.yml`'s `collect-pgo-profile` and `android-release.yml`'s `collect-release-pgo-profile` | collects the host-core PGO profile through `build_android.sh --pgo-profile-only` and outputs its artifact id; see [`collect-pgo-profile`](#collect-pgo-profile) | -- (a callee) |
| `linux-ci.yml` | push to `main` and `github_ci`, pull request, nightly schedule, a Sunday schedule for `fuzz-core`, dispatch, which may pin `upstream_commit` | `upstream-resolver-policy` runs `test_resolver_policy.sh` and `test_fetch_retry.sh`; `linux-simulator` builds `make dist_linux`; `fuzz-core`, on the Sunday schedule and on a dispatch only, runs `build_fuzz_core.sh` for 15 minutes a reader and fails on a crash, keeping the input on the runner; `host-workload-regressions` runs the host harnesses and `run_workflow_contracts.sh` (see [08-tests-and-contracts.md](08-tests-and-contracts.md)); a green schedule or `main` push records the nightly marker | nothing requires it; it reports |
| `windows-ci.yml` | push to `main` and `github_ci`, nightly schedule, dispatch, which may pin `upstream_commit` | `windows-simulator` builds `make dist_windows` under MSYS2 UCRT64 and bundles the stripped runtime with `scripts/windows/bundle_stripped_runtime.sh`, adding the `c47.cmd` and `r47.cmd` launchers from `.github/project/windows-launchers/`; same nightly marker as Linux | nothing requires it; it reports |
| `shell-lint.yml` | push to `main` and `github_ci`, pull request | `shellcheck` at info severity (SC2016 and SC2015 excluded, as idioms; the pre-commit hook runs the same) and `shfmt -i 4 -ci -d` over `scripts/**/*.sh`, then `actionlint` and `zizmor --no-online-audits --min-severity=medium` over the workflows, the composite actions, and `.github/dependabot.yml`, then on `scripts/security/fixtures/checkout-keeps-credentials.yml`, which it must fail under `artipacked`, so every checkout's `persist-credentials: false` is zizmor's to hold; both jobs download the one `shellcheck` release the workflow-level `SHELLCHECK_VERSION` pins, never the runner image's copy | nothing requires it; it reports |
| `docs-lint.yml` | push to `main` and `github_ci`, pull request, weekly schedule | `scripts/docs/run_docs_lint.sh` (see [10-writing.md](10-writing.md#the-gates)); on the schedule and on dispatch, `external-links` runs `scripts/docs/check_external_links.sh` | nothing requires it; it reports |
| `actions-lock.yml` | push to `main` or `github_ci` and pull request on `main` that touch `.github/`, weekly schedule, dispatch | `gh actions-lock --verify --ignore-local-actions` with the extension pinned to v0.5.1: the lockfile covers every workflow and each pin verifies upstream; on a push or pull request, no locked action moved to another repository unnamed ([Actions lockfile](#actions-lockfile)) | nothing requires it; it reports |
| `codeql.yml` | push and pull request on `main`, weekly schedule | CodeQL with `build-mode: none`, one job per language: `c-cpp` over repo-owned C, `python` over the contract suite, the repository's only Python, `actions` over the workflows and composites, beside zizmor; ignoring `src`, `dep`, `tools`, and the staged tree; findings go to the Security tab. On the weekly schedule alone, `analyze-core` hydrates the core at the resolved upstream commit and runs `security-extended` over `src` and `dep/decNumberICU`, most of the C the app ships; its own category keeps it apart. Kotlin is not scanned: CodeQL needs a real Kotlin compile, which this lane does not run | advisory |
| `toolchain-smoke.yml` | push and pull request that touch the host toolchain installers or `smoke_host_toolchain.sh` | runs `scripts/android/smoke_host_toolchain.sh` against a clean runner | nothing requires it; it reports |
| `prune-dev-releases.yml` | daily schedule, dispatch | see [Dev pre-release retention](#dev-pre-release-retention) | -- |
| `privacy-policy-pages.yml` | daily schedule, push to `main` that touches the policy asset, the home page, the icon's drawing source, the workflow, `scripts/docs/prepare_manual_site.sh`, `scripts/docs/stage_pages_home.sh`, or anything under `scripts/site-screens/`, dispatch | publishes the Pages site as one artifact: the home page, `android/site/index.html`, to `https://ppigazzini.github.io/r47zen/`, with the launcher icon's drawing source, `android/app/icon-source/r47zen.svg`, as its logo and favicon, and the calculator screens it shows, rendered from upstream's core as `screens/<scene>.svg`; `android/app/src/main/assets/privacy-policy.html`, the page the app shows, unchanged to `https://ppigazzini.github.io/r47zen/privacy-policy.html`, the URL in Play Console's privacy-policy field; and upstream's cropped manual to `https://ppigazzini.github.io/r47zen/manual/C47_R47_calc_Crop.pdf`, the URL Settings opens; `run_pages_home_contract.sh`, `run_site_screens_contract.sh`, `run_privacy_policy_single_source_contract.sh`, and `run_manual_site_contract.sh` hold the workflow to the four | -- |

The manual is built here, not fetched from upstream's releases: GitLab offers no
fixed URL for the latest PDF, and its job artifacts are closed to anonymous readers
(measured 2026-11-06). `scripts/docs/prepare_manual_site.sh` hashes the inputs that
upstream's `docs-manual` gate lists, less its CI files, plus the TeX image digest, and
compares the hash with `manual/VERSION` on the live site. A new input directory
upstream adds goes unseen until that list is updated by hand. A scheduled run with the same hash
stops there; any other event with the same hash republishes the live PDF, because a
deploy replaces the whole site. A changed hash builds with upstream's own command in
a container with no network and no credentials, since `.latexmkrc` passes
`-shell-escape`. The container gets `docs/` read-write and `res/` read-only, and
none of the rest of the checkout: a mount of all of it held the running
`prepare_manual_site.sh`, which bash reads as it runs, so a build that overwrote
it in place ran its own lines on the host, with the network. Only the PDF
and `VERSION` are published, whatever the container leaves behind, and the
`build` job, which runs no upstream code, refuses an artifact holding anything
else, a symbolic link, a PDF that does not start `%PDF-`, or a `VERSION` that is
not 64 hex digits (`scripts/docs/check_manual_artifact.sh`). A failed
build reports red and leaves the last good PDF live: a scheduled run deploys nothing,
and any other event republishes the live PDF, so a broken manual does not hold back
the policy page. If upstream cannot be resolved, nothing deploys until it can, policy
page included.

The PDF follows upstream HEAD, so it can carry manual text upstream has not released,
and an installed app can lag the manual it opens. The TeX image is pinned by digest
in that script, and a bump is by hand. Whether upstream's build works in that image
shows only in a run of the lane: `run_manual_site_contract.sh` stubs `docker`. A
dispatch on `github_ci` builds only if an input differs, such as after a digest bump,
and stops before the deploy, whose environment admits only `main`.

The `build` job stages the home page last, with `scripts/docs/stage_pages_home.sh`,
so the site already holds the policy and the manual the page links to. The script
refuses a page whose link into the site names a file the site does not hold, so a
moved manual or policy fails the deploy instead of publishing a dead link. The site's
origin serves the URL in Play Console's privacy-policy field, so the page loads
nothing from another origin and runs no script: it carries a Content-Security-Policy
that makes the browser refuse both, and the script refuses a page that drops it,
holds a script or an event handler, loads a resource from another origin, or links
with any scheme but https. The icon is refused if it holds a script, which a browser
runs when the SVG is opened on its own, outside the page's policy. Nothing checks
that the page's links to other sites still serve a page: `check_external_links.sh`
reads tracked markdown only.

The `screens` job draws the screens the home page shows, one per scene
`scripts/site-screens/scenes.txt` lists. `scripts/site-screens/render_site_screens.sh`
stages the core the run resolved, builds `site_screens.c` against it and the glue on
the host, and runs each scene; `site_screen_svg.c` writes each LCD as one background
rect and one path of the lit pixels. It then draws the Android calculator,
`device.svg`: the app's JVM test `SiteDeviceSvgTest` records the replica through its
own drawing code, and `compose_device_svg.sh` lays the stack screen in its LCD window
with the one style that turns that LCD negative under a dark color scheme. That half
sets up the JDK and the SDK as `android-ci.yml` does and restores, but never saves,
its Gradle cache. The job builds and runs upstream code, so it holds no write
permission and no secret, and the `build` job, which runs none, refuses an artifact
holding anything but those files in those shapes
(`scripts/site-screens/check_screens_artifact.sh`). The job runs only when the site
deploys, so the screens follow upstream as often as the site deploys, not nightly, and
their status bar shows the date of that build. A render that fails, as one will when
upstream renames a function a scene calls or drops the program one loads, republishes
the live screens (`scripts/site-screens/fetch_live_screens.sh`) and leaves the run
red, so it does not hold back the policy; before the first deploy that carries them
there are none to republish, and nothing deploys. Whether a scene still draws what the
page's caption says shows only in a render: `run_site_screens_contract.sh` builds no
core.

`ci-required` in `android-ci.yml` is the one aggregate verdict, and even it is
not a required status check: `main` takes direct pushes, so every row above
reports and none blocks a push.

Four composite actions carry setup shared by several jobs:
`./.github/actions/sync-upstream-core` (syncs and hydrates the commit
`resolve-upstream-core` named, its inputs reaching the shell through `env`, and
outputs its URL, commit, and C47 release; every Linux job that syncs uses it,
and the Windows simulator lane keeps its own step, since it runs in MSYS2,
where the composite's `bash` would be Git for Windows),
`./.github/actions/setup-signing-tools` (the pinned build-tools, fresh, for
the two signing jobs; see [Signing isolation](#signing-isolation)),
`./.github/actions/setup-android-sdk` (writable SDK root, license acceptance,
the pinned SDK packages from `android/r47-defaults.properties`, installed
through `retry_with_backoff` from `scripts/lib/common.sh` because a cache miss
downloads several GB and a dropped connection is transient, and their cache,
whose key covers every input the install step reads and which the action
saves itself right after the install) and
`./.github/actions/setup-xlsxio-toolchain` (builds the pinned xlsxio commit
with `scripts/android/build_xlsxio.sh`, the recipe `build_android.sh` runs too,
and caches it on the source URL, the commit, and the hashes of the action file
and that script, saving right after the build; `cache: 'false'`, which the
release lane passes, builds from source and caches nothing).

`.github/dependabot.yml` asks for weekly grouped update pull requests for
GitHub Actions, Gradle, the Python dependencies in `uv.lock`, and the pre-commit
hook revs, each held back 7 days
after a release (`cooldown`; zizmor's `dependabot-cooldown` audit fails a
shorter one). The file does nothing unless version updates are on, a switch
in the repository's Code security settings; each run shows as the dynamic
`Dependabot Updates` workflow, which
[Repository settings](#repository-settings) says how to look for.

Its `uv` entry runs only while Dependabot's updater can install the
`requires-python` floor: an updater that cannot stops with
`tool_version_not_supported` before reading a dependency, and the entry comes out
until it can. Its `uv` ecosystem takes the list from the Python one, which this
prints; check it before raising the floor again:

```bash
curl -fsSL https://raw.githubusercontent.com/dependabot/dependabot-core/main/python/lib/dependabot/python/language.rb |
    sed -n '/PRE_INSTALLED_PYTHON_VERSIONS_RAW = /,/freeze/p'
```

### Actions lockfile

`.github/workflows/actions.lock` records, for each workflow, every action it runs
at the commit it runs, and for each action the actions it runs in turn, as
GitHub's [workflow dependency lockfiles](https://docs.github.com/en/actions/concepts/security/workflow-dependency-lockfiles)
define them. The SHA pins in the workflows already fix what this repository
names; the lockfile adds what those actions name in turn. `gh actions-lock` (the `github/gh-actions-lock`
extension, v0.5.1) writes it:

```bash
gh extension install github/gh-actions-lock --pin v0.5.1
gh actions-lock --ignore-local-actions --no-narrow
```

Run it after any change to a `uses:`, a new workflow included. GitHub's how-to says
a Dependabot version update regenerates the matching entries in the same pull
request. Three choices are this repository's:

- The workflows keep their SHA pins, so the tool's `sha-as-ref` warning, one per
  pinned use, is expected: `sha_pinning_required` fails a tag-pinned action, and
  the pin contracts and zizmor read the SHAs.
- The local composites stay `./.github/actions/...`, with
  `--ignore-local-actions`: the tool does not follow a `./` action, and the `$/`
  form it offers instead fails actionlint 1.7.12 ("ref is missing"). What a
  composite runs is recorded through a never-run step in each workflow that calls
  it, `if: github.event_name == 'never'`, since actionlint also refuses a constant
  `if: false`: `android-actions/setup-android` in `android-ci.yml` and
  `android-release.yml`, and both `actions/cache/restore` and
  `android-actions/setup-android` in `privacy-policy-pages.yml`, which calls
  `setup-xlsxio-toolchain` and `setup-android-sdk`. The other workflows' composite
  cache actions are already recorded, since those workflows use the same
  `actions/cache` commit.
- The `Require lockfile` policy, which blocks a run that is not onboarded, is not
  active; it is the maintainer's to turn on. GitHub's how-to says a job fails at a
  step whose action has no entry.

`actions-lock.yml` runs `gh actions-lock --verify` on a push or pull request that
touches `.github/`, weekly, and on dispatch: the lockfile covers every workflow and
each pin still verifies upstream. `run_actions_lock_coverage_contract.sh`, in
the `workflow-contracts` pre-commit hook, checks the coverage offline,
composites included.

A pin proves the commit, not who owns the repository. Each dependency entry
records the `owner_id` and `repo_id` GitHub gave the repository: a rename keeps
both, a repository deleted and its name registered again gets a new `repo_id`,
and a transfer keeps the `repo_id` under a new `owner_id`. `gh actions-lock`
re-records whatever it resolves, so a regenerated lockfile shows such a move as
a routine bump. `scripts/android/check_actions_lock_identity.sh` refuses one,
comparing the lockfiles through `actions_lock.py moves`, unless a commit
message carries `Action-Identity-Moved: owner/repo` for it. On
a push or pull request `actions-lock.yml` runs it on the branch against its
base, reading the base's lockfile and the branch's messages through the
compare API, and the opt-in `actions-lock-identity` commit-msg hook runs it on
the staged lockfile; `run_actions_lock_identity_contract.sh` seeds each move.

### Pins that live in more than one file

A version pinned in two places drifts the day a bump edits one of them, and
nothing fails: both copies still resolve. `run_action_pin_consistency_contract.sh`
(in the `run_workflow_contracts.sh` group) holds each of these to one value:

- every third-party action: one commit SHA and one `# <tag>` comment per
  `owner/repo` across the workflows and the composite actions, so
  `actions/cache` and `actions/cache/restore` move together;
- `SHFMT_VERSION`, `SHELLCHECK_VERSION`, and `ACTIONLINT_VERSION` in
  `shell-lint.yml` against the `pre-commit-shfmt`, `shellcheck-py`, and
  `actionlint` hook revs, and its `uvx zizmor@<version>` against the
  `zizmor-pre-commit` rev;
- ruff's pre-commit rev against the ruff `uv.lock` resolves;
- every `astral-sh/setup-uv` step's `version` against the `uv-pre-commit` rev,
  the uv that writes `uv.lock`, with one `checksum`: a step without a version
  installs the newest uv at run time, a release no commit here took;
- every `setup-python` `python-version` against `pyproject.toml`'s
  `requires-python` floor, ruff `target-version`, and ty `python-version`.

No contract holds a checksum to the version it belongs to. `shell-lint.yml`
checks each download against the SHA-256 beside its version
(`SHELLCHECK_SHA256`, `SHFMT_SHA256`, `ACTIONLINT_SHA256`), and each `setup-uv`
step checks uv against its `checksum`, so a bump moves both, the checksum read
from the release's asset digest. A stale checksum passes every offline check
and fails only the lane's install step.

Every third-party pre-commit hook runs from a commit, not a tag, as the actions do:
`rev: <40 hex>  # frozen: <tag>`, the form `pre-commit autoupdate --freeze` writes,
because a tag can be moved and a hook runs on the maintainer's machine.
The contract reads the tag from the comment for the checks above and fails a bare
tag. Whether Dependabot's `pre-commit` updates keep the frozen form is unproven
until its first bump runs on `main`.

So a bump edits every file that names the thing it bumps: search `.github/`,
`.pre-commit-config.yaml`, and `pyproject.toml`, not the file that prompted it,
and say in the commit which files each bump touched. Dependabot opens one
pull request per ecosystem, and each moves its own file alone: the `pre-commit`
group a hook rev, not the `shell-lint.yml` pin beside it, ruff in `uv.lock`, or
the uv version and checksum in the two `setup-uv` steps; the `python` group ruff or ty
in `uv.lock`, not the hook rev. Such a pull request fails this contract until the
other copy moves in the same pull request. The `github-actions` entry scans `/`,
which reads `.github/workflows` alone, and `/.github/actions/*`, the composites,
where `setup-android` lives: one group per directory, so a pin both share, such as
`actions/cache`, arrives in two or more pull requests that fail apart and pass
merged. `group-by: dependency-name` would not help: it splits `actions/cache`,
`cache/restore`, and `cache/save` into three. Dependabot reads its configuration
from `main` alone, so this shape is unproven until a bump runs there.

A bump by hand takes the newest tagged release of every package, hook,
action, and toolchain it touches, the day it runs. The `cooldown` in
`.github/dependabot.yml` paces Dependabot's own pull requests and nothing else.

Every job names a versioned runner image (`ubuntu-26.04`, `ubuntu-26.04-arm`,
`windows-2025`); the
same contract refuses a `-latest` label. A `-latest` label moves to a new OS on
GitHub's schedule with no commit here, and the Linux lanes install their own
LLVM and read apt packages whose versions change with the OS. Moving to a new
image is a commit of its own, with a green run of every lane as its evidence.
The actionlint release `shell-lint.yml` pins does not know the `ubuntu-26.04` labels,
so `.github/actionlint.yaml` declares them, as actionlint documents for a label
it does not know; the file goes once an actionlint release lists them.

## Repository settings

Some guarantees on this page rest on GitHub settings, which no tracked file
holds and no contract can read. Each row names the state this repo expects
and the command that shows the live one; run it when a claim here looks
wrong, because a setting changes with no commit.

| expected state | what relies on it | shows it |
|---|---|---|
| Actions `sha_pinning_required` on | a tag-pinned action fails the run, beyond what the pin contract checks in the tree | `gh api repos/ppigazzini/r47zen/actions/permissions` |
| no branch protection on `main` | direct pushes; `ci-required` reports and blocks nothing | `gh api repos/ppigazzini/r47zen/branches/main/protection` answers 404 |
| environments `production-release` and `play-upload`, each with a custom deployment branch policy naming only `main` | the release key and the Play identity reach only [`sign-production-release`](#sign-production-release) and [`upload-to-play`](#upload-to-play) | `gh api repos/ppigazzini/r47zen/environments/<name>/deployment-branch-policies` |
| Pages source "GitHub Actions" (`build_type` `workflow`) | `privacy-policy-pages.yml` deploys the home page, the privacy policy, and the manual; under any other source its deploy job fails and the Play Console URL keeps the last page | `gh api repos/ppigazzini/r47zen/pages` |
| environment `github-pages` with a custom deployment branch policy naming only `main` | the privacy-policy page publishes only what `main` holds | `gh api repos/ppigazzini/r47zen/environments/github-pages/deployment-branch-policies` |
| no repository-scoped `R47_RELEASE_*` secret | the production key is readable only inside its environment ([Signing isolation](#signing-isolation)) | `gh api repos/ppigazzini/r47zen/actions/secrets` |
| private vulnerability reporting on | `.github/SECURITY.md` sends reporters to it | `gh api repos/ppigazzini/r47zen/private-vulnerability-reporting` |
| Dependabot version updates on | `.github/dependabot.yml`, which does nothing while they are off | `gh api repos/ppigazzini/r47zen/actions/workflows` lists `Dependabot Updates` once one has run; until then no update has ever run |

## Shared CI inputs

The workflow keeps its shared toolchain pins in `android/r47-defaults.properties`.

Those defaults feed:

- the build JDK every `actions/setup-java` step installs, read as
  `steps.defaults.outputs.android_build_jdk_version` rather than written as a literal.
  The same key drives the Gradle Java toolchain, so a runner and a maintainer
  host compile and run the JVM tests on the same JDK;
  `scripts/android/run_build_jdk_pin_coherence_contract.sh` (in the
  `run_workflow_contracts.sh` group of the `linux-ci` host lane) fails the build
  if a workflow, the toolchain, or the doctor drifts from the pin
- compile and target SDK setup
- build-tools, CMake, and NDK package selection
- the emulators' API levels and hardware profile. Their ABI is no default: it
  is `x86_64`, the hosted runner's, which the emulator must match and which the
  test builds' `-Pr47.abiFilters=x86_64` and the shipped-shape smoke follow
- `xlsxio` source URL and commit

Outside the Android workflows, the Linux and Windows simulator package lanes
keep their existing package or toolchain caches and add `ccache` so compiler
results survive across runs as well.

The Windows lane installs its MSYS2 packages with `update: true`, so the runner
toolchain moves with no commit here, just as the upstream core does. A red
Windows run with no commit here can therefore be an MSYS2 package rather
than an upstream change; the package versions pacman logs in the MSYS2
setup step are what tell the two apart.

When CI behavior changes because of a toolchain update, update the defaults file
and the docs together.

## Artifacts And Logs

The Android workflows publish these artifact classes:

- Android build logs from the packaging lane
- upstream's suite built for the arm64 target, and the logs of its run in
  `upstream-suite-arm64`
- signed dev-prerelease APK packaging evidence and compliance outputs
- Android JVM and instrumentation test reports and logs
- host-core PGO profiles from each lane's profile job, `collect-pgo-profile` and
  `collect-release-pgo-profile`, and that profile alone as `-pgo-profile` for
  the lane's build and test jobs; the profile job's log records the collector,
  and the build log the build that consumes the profile and the wrapper's
  check that the release library's compile database records it
- the dev lane's unsigned bundle, `-bundle`, which no dev prerelease publishes
- protected-release workflow artifact bundles for the signed AAB and the signed
  APK, plus the versioned GitHub release assets published from those bundles
- the unsigned `*-unsigned` hand-off bundles each build job uploads for its
  signing job, on a short retention (`retention-days` in each upload step)

Android names come from `scripts/android/resolve_android_artifact_metadata.sh`,
which both Android workflows and `build_android.sh` call, and
`scripts/android/run_version_naming_contract.sh` locks them:

- a published file is `r47zen_<version>_<upstream short>_<android short>.<ext>`:
  the version first, then both short commits, joined by `_`, so a SemVer
  reader takes the version field exactly
  ([version rules](10-writing.md#version-numbers)). The production version is
  `0.1.13`-shaped, the dev version `0.1.14-53.1`-shaped
- a production tag is `r47zen-v<version>`
- a dev tag and every workflow artifact of the Android CI lane keep the
  commit-only stem `r47zen-<upstream short>-<android short>`, because
  `upstream-release-gate` keys its rebuild check on the dev tag

Linux and Windows simulator package workflows stay upstream-only because they
ship the synced core without the Android overlay.

The build lane also records packaging metadata such as expected ABIs and source
provenance. Packaging-sensitive doc changes should stay aligned with those
artifacts, not only with the Gradle or CMake text.

## Local Reproduction Map

Use the smallest local lane that matches the failure surface;
[08](08-tests-and-contracts.md#which-lane-to-run-first) maps a change, rather
than a red lane, to the lane to run first:

- shared core or Meson drift in a hydrated checkout: `make test`
- diagnostic host wait or progress regression:
  `scripts/workload-regressions/run_workload_regressions.sh`
- full Android dev-prerelease build and staged-input refresh:
  `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --run-sim-tests`
- CI-matching Android build, the APK and bundle built with the host-core PGO
  profile the same run collects:
  `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --collect-host-pgo`
- upstream's suite on the app's configuration, after that release build:
  `bash scripts/workload-regressions/run_upstream_suite_android_config.sh`;
  for the arm64 target, `R47_SUITE_TARGET=app` before it builds the tar, and on
  an arm64 Linux machine, after unpacking it in the project root,
  `R47_SUITE_RUN=android/build/upstream-suite-app-target/testSuite` before it
  runs the suite
- CI-matching Android pre-emulator build plus JVM slice:
  `cd android && ./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest :app:testReleaseUnitTest -Pr47.releaseChannel=dev -Pr47.releaseChannelBuildToken=<token> -Pr47.testBuildType=release -Pr47.includeInstrumentationHost=true -Pr47.includeProgramLoadTestBridge=true -Pr47.releaseMinify=false -Pr47.releaseShrinkResources=false`
- Android lint-only regression with current staged inputs:
  `cd android && ./gradlew lint`
- Android JVM tests with current staged inputs:
  `cd android && ./gradlew :app:testReleaseUnitTest -Pr47.releaseChannel=dev -Pr47.releaseChannelBuildToken=<token> -Pr47.testBuildType=release -Pr47.releaseMinify=false -Pr47.releaseShrinkResources=false`
- release-path instrumentation packaging with current staged inputs:
  `cd android && ./gradlew :app:assembleReleaseAndroidTest -Pr47.releaseChannel=dev -Pr47.releaseChannelBuildToken=<token> -Pr47.testBuildType=release -Pr47.includeInstrumentationHost=true -Pr47.releaseMinify=false -Pr47.releaseShrinkResources=false`
- release-path connected instrumentation with current staged inputs:
  use the same `R47_CONNECTED_ANDROID_TEST_*` and signing environment block as
  the hosted lane, then run
  `cd android && bash --noprofile --norc ../scripts/android/run_connected_android_tests.sh`
- protected-release parity with a collected host profile:
  `R47_RELEASE_CHANNEL=prod R47_PGO_OUTPUT_DIR=<abs dir> ./scripts/android/build_android.sh --run-sim-tests --collect-host-pgo`,
  then, with `R47_PGO_PROFILE_PATH=<abs dir>/r47-host-core.profdata` exported,
  `cd android && ./gradlew lint :app:assembleRelease :app:assembleReleaseAndroidTest :app:testReleaseUnitTest -Pr47.testBuildType=release -Pr47.includeInstrumentationHost=true -Pr47.releaseMinify=false -Pr47.releaseShrinkResources=false`, then
  rerun `scripts/android/run_connected_android_tests.sh` with the same
  `R47_CONNECTED_ANDROID_TEST_*` environment and a throwaway `R47_RELEASE_*`
  keystore, as `verify-production-release` does, then build and sign as in the
  next item
- CI-matching signed production APK and bundle:
  `R47_RELEASE_CHANNEL=prod ./scripts/android/build_android.sh --collect-host-pgo`
  with explicit `R47_VERSION_CODE` and `R47_VERSION_NAME` and no
  `R47_RELEASE_*` in the environment, then sign
  `app/build/outputs/apk/release/app-release-unsigned.apk` and
  `app/build/outputs/bundle/release/app-release.aab` with
  `scripts/android/sign_android_artifacts.sh`, passwords in
  `R47_SIGNING_STORE_PASSWORD` and `R47_SIGNING_KEY_PASSWORD`. The four
  `r47.releaseStore*` / `r47.releaseKey*` inputs still make Gradle sign in one
  step; the shipped bytes never take that path, and in CI only
  `verify-production-release` does, with a throwaway keystore, for its test
  installs

If the task touches staging, generated inputs, or upstream hydration, prefer
the full build script over isolated Gradle invocations.

## Symbolizing a crash

Play symbolizes the crashes it reports from the mapping and native symbols the
release lane uploads with the bundle. For a crash from an APK on GitHub, take
the files from that release's packaging-evidence zip: a production release's
`<stem>_apk-packaging-evidence.zip` and a dev prerelease's
`<stem>_packaging-evidence.zip` each hold the build's `mapping.txt` and
`native-debug-symbols.zip`. A build cannot be redone for them: the dev native
library is not byte-identical when rebuilt on a later day.

- A Java stack: R8 names each frame's source `r8-map-id-<id>`, and the
  `# pg_map_id:` line at the top of the matching `mapping.txt` holds the same
  id. Run `retrace mapping.txt stack.txt` with the SDK's command-line tools.
- A native tombstone: unzip `native-debug-symbols.zip`, check that
  `llvm-readelf -n arm64-v8a/libr47zen.so.dbg` prints the tombstone's build ID,
  copy that file to a directory as `libr47zen.so`, and run
  `ndk-stack -sym <that directory> -i tombstone.txt` from the pinned NDK
  ([native symbols](https://developer.android.com/build/include-native-symbols):
  "To restore symbol names in crash reports yourself, use the ndk-stack tool").

## Reading CI History

A run's `conclusion`, in the run list and in `gh run list`, is its last
attempt's. A failure that a rerun turned green reads as a success, so a count
of failures from the run list leaves out every flake a rerun hid. Count each
attempt instead: list the runs whose `run_attempt` is above 1, then read each
earlier attempt and its failed jobs:

```bash
gh api 'repos/ppigazzini/r47zen/actions/workflows/android-ci.yml/runs?per_page=100' \
  --jq '.workflow_runs[] | select(.run_attempt > 1) | "\(.id) \(.run_attempt)"'
gh api repos/ppigazzini/r47zen/actions/runs/<id>/attempts/<n>/jobs \
  --jq '.jobs[] | select(.conclusion == "failure") | .name'
```

The list is paged (`&page=2` and on); `total_count` says how many runs there
are.

## CI Change Rules

- Keep the lane split explicit. Do not hide lint, instrumentation, or packaging
  evidence behind one generic build step.
- Keep upstream resolution shared across downstream jobs so the workflow talks
  about one authoritative core revision per run.
- Keep logs uploadable even on failure. Build and emulator issues are harder to
  triage when the workflow stops before publishing its logs.
- Keep the collector in `collect-pgo-profile.yml` alone, so one collection
  serves each lane's build and test job; the plain host workload runner stays in
  `linux-ci.yml`'s `host-workload-regressions`, not in `android-ci.yml`.
- Keep emulator-only ABI overrides temporary and scoped to the Android test
  lane.
- Keep the `android-tests` pre-emulator Gradle work in one focused task graph
  unless staged-native prep becomes incrementally cheap enough to justify
  splitting it again.
- Keep full Android fixture coverage in `ProgramFixtureInstrumentedTest`; if
  runtime regresses, inspect bounded READP timeout handling and reduce repeated
  Gradle startup or release-lane overhead before cutting fixture coverage.
- Keep both lanes on the one wrapper-owned build path,
  `build_android.sh --collect-host-pgo`, so neither ships nor tests a non-PGO
  release library: the wrapper fails a release build whose compile database
  does not record the collected profile, and
  `run_shipped_build_smoke_contract.sh` fails a build job that names a profile
  of its own or a test job that does not run on the build job's.
- Keep the protected release workflow on the same full Android test envelope as
  the release-path dev-prerelease lane: lint, JVM tests, Android test
  packaging, and connected instrumentation must all pass before publication.
- Keep compiler-result caching in the Linux and Windows simulator lanes unless
  it is being replaced by an equivalent cache with the same warm-build benefit.
- Keep store-release signing in the dedicated protected workflow. Do not fold
  production secrets into `.github/workflows/android-ci.yml`.
- Keep the dev-prerelease lane signed with dedicated prerelease key material
  and keep it separate from production `R47_RELEASE_*` signing inputs.
- Keep every signing key in a job that runs no upstream code: build unsigned,
  then sign in a job that checks out only this repository. The signing scope
  and isolation contracts fail a change that moves a key back; move the work,
  not the contract.
- Keep the Play upload keyless and in `upload-to-play`. A stored
  service-account key would be a long-lived copy of a credential that
  federation issues for minutes; the signing scope contract fails one.
- Keep the Android artifact identity separate from the upstream-only simulator
  package identity.
- Update this page when job names, release gating, artifact names, or local
  reproduction commands change.
