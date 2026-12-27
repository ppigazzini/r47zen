# CI And Release Workflow

This page explains the GitHub Actions lane split for the Android overlay, the
separate protected production-release workflow, what each job verifies, which
artifacts it publishes, and how to reproduce the same checks locally.

Read `project-and-upstream.md` first and
`build-and-source-layout.md` second. This page assumes the project and build
ownership boundary is already clear.

Read this page when a task touches `.github/workflows/android-ci.yml`, Android
build scripts, packaging evidence, instrumentation coverage, or release
publication. Read `tests-and-contracts.md` for the contract-to-suite map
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
  [version rules](writing.md#version-numbers), a forgotten "open the next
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
release to a Play track. [`upload-to-play`](#release-environments-and-google-play) owns it.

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
tools) only while their tasks run. It excludes the native build's top-level
tasks, since it resolves nothing from a repository, but AGP's per-ABI CMake
tasks still run, so it needs a staged tree and the NDK; it runs in an empty
Gradle user home, as a fresh runner starts: a warm cache made Gradle take a
platform's `.pom` where a clean one fetches its `.module`, and the release
lane, which restores no cache, refused the file a warm run had written. That
home is one fixed directory in `/tmp`, emptied as each run starts and ends, not
a new temporary one per run: on WSL `/tmp` is held in RAM, and each run killed
before its exit trap kept its own 1.7 GB home there. It stays out of the home
directory, which on WSL is a virtual disk that does not shrink. `generateThirdPartySpdx`, which every build
that merges assets runs, reads the file for each runtime module's SHA-256
([SPDX inventory](#spdx-inventory)), and Gradle writes it only when a build
ends, so a seed run first builds the release APK with that task skipped: it
skips itself in a run that writes the file from nothing, and fails in any other
run without the file. The runs after the seed start from the seeded file, run the
task, and add what they resolve.
Commit its diff with the bump, after reading it:
Gradle records whatever the repositories serve at that moment.
`dependency-verification.yml` runs the script on a clean runner whenever a
Gradle dependency surface changes, uploads the file it writes as the
`verification-metadata` artifact, and fails while the committed file differs.
Dependabot's Gradle pull requests do not write the file, so each needs that
artifact pushed on top; so does a bump made on a host whose downloads Maven
Central rate-limits, since the script fetches every dependency again. aapt2 is
resolved per host OS and the file holds the Linux one; a build on another OS
needs `--dependency-verification lenient`.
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
GMP as the app's `STATIC_LINK`, with its tarball's SHA-256, a CPE, and a purl,
and xlsxio as `BUILD_TOOL_OF`, since none of its code ships. This is the
shape the SPDX project's own Gradle plugin writes. The packaging evidence runs
`r47_contracts/spdx_inventory.py` on the inventory each artifact carries; it
fails a GMP entry that lacks the SHA-256, the purl, or a CPE at its version, the
name a scanner matches GMP's CVEs by. Each publish job holds the GMP tarball it attaches to that SHA-256.

That check holds the facts and runs on the standard library alone, since a
signing job runs it. The format is held apart: `r47_contracts/published_schemas.py`
holds the inventory to the JSON Schema SPDX publishes, which refuses a misspelled
key or a word outside an enumeration. `android-build-test-package` runs it on the
inventory inside the APK it built, after it uploaded that APK, because the check
runs packages from PyPI. `android-release.yml` does not run it: a production
release needs its pair's `-dev` release, which `android-ci.yml` publishes only
after that job passed, on an inventory the same Gradle task wrote.
`test_published_schemas_contract.py` holds the step's place and the schema's bytes.

## Jobs

Each workflow has a table, one row a job. The workflow's own comments, and the
header of each script a step runs, say how a job does it and why;
`test_ci_page_jobs_contract.py` holds each table to the workflow's `jobs:`, both
ways, and each graph on this page to the jobs' `needs:`. A local rerun of `-`
means the job needs what only CI holds: a secret, an environment, an arm64
runner, or another job's artifact. A job that stages, generates, or hydrates
reruns through `build_android.sh`, not Gradle alone, and a rerun of one Gradle
step takes the `-P` properties that step passes in the workflow, which holds
them. [tests and contracts](tests-and-contracts.md#which-lane-to-run-first) says which lane to
run first for a change.

### `android-ci.yml`

Its triggers and gating are [above](#workflow-triggers-and-gating), and its graph
at the [top](#workflow-graph). `ci-required` is the one aggregate verdict, and
even it is not a required status check: `main` takes direct pushes, so every
workflow on this page reports and none blocks a push.

| job | what it does or proves | local rerun |
|---|---|---|
| `resolve-upstream-core` | calls `resolve-upstream-core.yml`: one upstream URL and commit for the run | `bash scripts/upstream-sync/upstream.sh resolve --latest` |
| `upstream-release-gate` | decides whether the run builds and publishes a `-dev` release; its `publishes` output gates the publish, the 16 KB smoke, and the minSdk row | - |
| `upstream-simulator-sanity` | upstream's own suite on the synced core, before Android enters | `make test` |
| `python-contracts` | the Python contract suite and the host CI contracts, the run that gates; the provenance drift report in the summary ([tests and contracts](tests-and-contracts.md)) | `bash scripts/r47_contracts/run_contract_suite.sh`, `bash scripts/android/run_workflow_contracts.sh` |
| `collect-pgo-profile` | the host-core PGO profile, through `collect-pgo-profile.yml` | `./scripts/android/build_android.sh --pgo-profile-only` |
| `android-build-test-package` | the unsigned dev APK and bundle built with that profile; the format, hardening, clang-tidy, lint, minSdk, and detekt gates; the APK's SPDX inventory against SPDX's JSON Schema; upstream's suite on the app's configuration; the keypad fixture drift report | `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh` |
| `upstream-suite-arm64` | upstream's suite built for the app's arm64 target, run on an arm64 runner: the one job that runs the arm64 code the app ships | on an arm64 Linux machine, `bash scripts/workload-regressions/run_upstream_suite_android_config.sh`, as its header says |
| `sign-dev-prerelease` | signs that APK on a runner that runs no upstream code, collects its packaging evidence, and holds the signer to the prerelease pin off a pull request | - |
| `android-tests` | the JVM tests, the coverage gate, both mutation spot checks, the instrumented tests, and the shipped-build smoke on an emulator, on the code the dev APK ships; the 16 KB and minSdk rows on a publishing run | the Gradle command its JVM-test step runs, then `bash scripts/android/run_connected_android_tests.sh` on an emulator, with the environment its header lists |
| `publish-main-snapshot` | publishes the pair's `-dev` prerelease from `main`, after the build, the device tests, and the simulator sanity lane | - |
| `ci-required` | the aggregate verdict: every job succeeded, or the gate said there is nothing to test | - |

### `android-release.yml`

The protected production workflow, dispatched by hand.
[cutting-a-release.md](cutting-a-release.md) is the procedure for
dispatching it, recovering from a refusal, and re-releasing a past build.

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
  SRC[package-core-source<br/>git and the GMP fetch, no secrets]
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

| job | what it does or proves | local rerun |
|---|---|---|
| `resolve-release-inputs` | turns the ref, `dry_run`, and `play_track` into one `mode`, and refuses what no mode allows | `scripts/android/resolve_release_mode.sh` |
| `resolve-upstream-core` | calls `resolve-upstream-core.yml`: upstream HEAD, or the full commit `upstream_commit` pins | `bash scripts/upstream-sync/upstream.sh resolve --latest` |
| `require-green-ci` | refuses a commit pair whose `-dev` release carries no APK, so android-ci passed what the release ships; a dry run only warns | - |
| `collect-release-pgo-profile` | the release's PGO profile, through `collect-pgo-profile.yml` | `./scripts/android/build_android.sh --pgo-profile-only` |
| `build-production-release-bundle` | the unsigned release APK and bundle with that profile, the version `check_next_release.sh` allows, and upstream's stock suite | `R47_RELEASE_CHANNEL=prod ./scripts/android/build_android.sh --run-sim-tests` |
| `verify-production-release` | lint, the JVM tests, the instrumented tests, and the shipped-build smoke on an emulator, on the code the release ships | as `android-tests` |
| `sign-production-release` | signs the APK and bundle with the release upload key: the one job bound to the `production-release` environment | - |
| `sign-dry-run` | a dry run's signer: the same steps, with a key it makes and throws away | - |
| `verify-signed-artifacts` | holds each signed artifact to its packaging evidence and the signer pin, before anything is published | - |
| `package-core-source` | archives upstream's tree at the release's core commit, and copies beside it the GMP tarball whose SHA-256 the defaults pin | `bash scripts/android/archive_core_source.sh`, `bash scripts/android/fetch_gmp_source.sh` |
| `publish-production-release` | checks the core archive names the release's core and the GMP tarball is the one the APK's inventory records, attests the artifacts, and publishes the GitHub release, a draft until every file is up | - |
| `upload-to-play` | uploads the bundle to the chosen Play track, keyless; never in a dry run | - |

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
each of their needs to have succeeded. [`sign-dry-run`](#android-releaseyml) signs the same bytes with a key it
generates and throws away, binding no environment and naming no secret.
`verify-signed-artifacts` then holds the artifacts to that key's certificate in
place of the tracked pin. `test_release_mode_contract.py` runs the mode script
for every combination of the three inputs and simulates each job's condition as
GitHub runs it, so each mode runs exactly its jobs, and a refused one nothing
after the resolve job; `scripts/android/run_release_dry_run_contract.sh` holds
the rest, each on seeded copies first. A dry run checks the lane's steps, not
the release key, the environments, the attestation, or Play;
[cutting a release](cutting-a-release.md#dry-run) gives the command.

### `linux-ci.yml`

Runs on a push to `main` or `github_ci`, a pull request, a nightly schedule, a
Sunday schedule for `fuzz-core`, and a dispatch, which may pin
`upstream_commit`. Nothing requires it; it reports.

| job | what it does or proves | local rerun |
|---|---|---|
| `resolve-upstream-core` | calls `resolve-upstream-core.yml`: one upstream URL and commit for the run | `bash scripts/upstream-sync/upstream.sh resolve --latest` |
| `upstream-resolver-policy` | the resolver's pin policy, and a fetch that retries a transient error | `bash scripts/upstream-sync/test_resolver_policy.sh`, `bash scripts/upstream-sync/test_fetch_retry.sh` |
| `nightly-change-gate` | skips a scheduled rebuild of a pair already built, and the nightly rebuild on the Sunday schedule | - |
| `linux-simulator` | builds upstream's Linux simulator | `make dist_linux` |
| `host-workload-regressions` | the host harnesses and staged-tree contracts ([tests and contracts](tests-and-contracts.md#host-regression-and-build-contracts)) and the host CI contracts | the row's script, as the tests page lists it |
| `fuzz-core` | fuzzes each reader of a file a user hands the calculator, 15 minutes a reader, on the Sunday schedule and on dispatch | `bash scripts/workload-regressions/build_fuzz_core.sh` |
| `record-nightly-marker` | records the pair as built after a green schedule run or `main` push | - |

### `windows-ci.yml`

Runs on a push to `main` or `github_ci`, a nightly schedule, and a dispatch,
which may pin `upstream_commit`; not on a pull request. Nothing requires it.

| job | what it does or proves | local rerun |
|---|---|---|
| `resolve-upstream-core` | calls `resolve-upstream-core.yml`: one upstream URL and commit for the run | `bash scripts/upstream-sync/upstream.sh resolve --latest` |
| `nightly-change-gate` | as in `linux-ci.yml` | - |
| `windows-simulator` | builds `make dist_windows` under MSYS2 UCRT64 and bundles the stripped runtime with the `c47.cmd` and `r47.cmd` launchers | - |
| `record-nightly-marker` | as in `linux-ci.yml` | - |

### `codeql.yml`

Runs on a push or pull request on `main` and a weekly schedule; findings go to
the Security tab, and nothing requires it.

| job | what it does or proves | local rerun |
|---|---|---|
| `analyze` | CodeQL with `build-mode: none`, a job per language: repo-owned C, the repo's Python, and the workflows; Kotlin is not scanned, since CodeQL needs a real Kotlin compile | - |
| `resolve-upstream-core` | on the weekly schedule alone: calls `resolve-upstream-core.yml`: one upstream URL and commit for the run | `bash scripts/upstream-sync/upstream.sh resolve --latest` |
| `analyze-core` | on the weekly schedule alone, `security-extended` over `src` and `dep/decNumberICU` at the resolved commit, most of the C the app ships | - |

### `privacy-policy-pages.yml`

Runs on a daily schedule, a push to `main` that touches a site input, and a
dispatch; it publishes the [Pages site](#the-pages-site).

| job | what it does or proves | local rerun |
|---|---|---|
| `resolve-upstream-core` | calls `resolve-upstream-core.yml`: one upstream URL and commit for the run | `bash scripts/upstream-sync/upstream.sh resolve --latest` |
| `manual` | the cropped manual, built only when its inputs changed | `bash scripts/docs/prepare_manual_site.sh` |
| `screens` | the calculator screens and the device the home page shows, rendered from the resolved core | `bash scripts/site-screens/render_site_screens.sh` |
| `build` | checks the manual and the screens, and stages the site: the policy, the manual, the screens, the home page, and the developer docs last | `bash scripts/docs/stage_pages_home.sh`, `uv run --locked --only-group docs zensical build --strict -f android/mkdocs.yml` |
| `deploy` | deploys the site to GitHub Pages, from `main` only | - |

### `docs-lint.yml`

Runs on a push to `main` or `github_ci`, a pull request, a weekly schedule, and
a dispatch.

| job | what it does or proves | local rerun |
|---|---|---|
| `docs-lint` | the docs rot gate ([writing](writing.md#the-gates)), the developer docs site built with `--strict`, then, on a push or pull request, the commit rules over each commit it adds | `bash scripts/docs/run_docs_lint.sh`, `uv run --locked --only-group docs zensical build --strict -f android/mkdocs.yml`, `bash scripts/docs/check_commit_message.sh --range origin/main..HEAD` |
| `external-links` | every external link in tracked markdown answers, on the schedule and on dispatch | `bash scripts/docs/check_external_links.sh` |

### `shell-lint.yml`

Runs on a push to `main` or `github_ci`, a pull request, and a dispatch.

| job | what it does or proves | local rerun |
|---|---|---|
| `shellcheck` | shellcheck at info severity and `shfmt -i 4 -ci -d` over `scripts/**/*.sh`, with the one shellcheck release `SHELLCHECK_VERSION` pins | `.venv/bin/pre-commit run shellcheck --all-files`, then `shfmt` the same way |
| `workflow-lint` | actionlint and zizmor over the workflows, the composites, and `.github/dependabot.yml`, then a checkout fixture zizmor must fail, so `persist-credentials: false` is zizmor's to hold | `.venv/bin/pre-commit run zizmor --all-files` |

### `actions-lock.yml`

Runs on a push to `main` or `github_ci` and a pull request on `main` that touch
`.github/`, a weekly schedule, and a dispatch.

| job | what it does or proves | local rerun |
|---|---|---|
| `verify` | `gh actions-lock --verify`: the lockfile covers every workflow and each pin verifies upstream; on a push or pull request, no locked action moved to another repository unnamed ([Actions lockfile](#actions-lockfile)) | - |

### `toolchain-smoke.yml`

Runs on a push or pull request that touches the host toolchain installers, and
on a dispatch.

| job | what it does or proves | local rerun |
|---|---|---|
| `toolchain-smoke` | the host toolchain installers on a clean runner | `bash scripts/android/smoke_host_toolchain.sh` |

### `dependency-verification.yml`

Runs on a push to `main` or `github_ci` or a pull request that touches a Gradle
dependency surface (the build scripts, `gradle.properties`, the version
catalog, the wrapper properties, the metadata file, or the script), and on a
dispatch. Nothing requires it; it reports.

| job | what it does or proves | local rerun |
|---|---|---|
| `resolve-upstream-core` | calls `resolve-upstream-core.yml`: one upstream URL and commit for the run | `bash scripts/upstream-sync/upstream.sh resolve --latest` |
| `regenerate-verification-metadata` | regenerates `verification-metadata.xml` on a clean runner, from a staged tree, uploads it as the `verification-metadata` artifact, and fails when it differs from the committed file ([Dependency verification](#dependency-verification)) | `bash scripts/android/prepare_native_build_inputs.sh`, then `bash scripts/android/update_dependency_verification.sh` |

### `prune-dev-releases.yml`

Runs on a daily schedule and a dispatch.

| job | what it does or proves | local rerun |
|---|---|---|
| `prune` | deletes aged `-dev` pre-releases ([Dev pre-release retention](#dev-pre-release-retention)) | - |

### `resolve-upstream-core.yml`

Called by every workflow that builds or scans upstream code or builds its manual.

| job | what it does or proves | local rerun |
|---|---|---|
| `resolve` | one upstream URL and commit per run, refusing any mode but `latest` unless a commit pin is passed | `bash scripts/upstream-sync/upstream.sh resolve --latest` |

### `collect-pgo-profile.yml`

Called by `android-ci.yml`'s `collect-pgo-profile` and `android-release.yml`'s
`collect-release-pgo-profile`.

| job | what it does or proves | local rerun |
|---|---|---|
| `collect` | collects the host-core PGO profile and outputs its artifact ID | `./scripts/android/build_android.sh --pgo-profile-only` |

## Release Environments And Google Play

Play Console still owns the publication inputs that no workflow holds:

- the privacy-policy URL field, set to
  `https://ppigazzini.github.io/r47zen/privacy-policy.html`, the page
  `privacy-policy-pages.yml` publishes from the in-app asset (see
  [The Pages Site](#the-pages-site))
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

## The Pages Site

The site holds the home page, `android/site/index.html`, at
`https://ppigazzini.github.io/r47zen/`, with the launcher icon's drawing source,
`android/app/icon-source/r47zen.svg`, as its logo, and the calculator screens it
shows; the privacy policy the app shows, unchanged, at
`https://ppigazzini.github.io/r47zen/privacy-policy.html`, the URL in Play
Console's privacy-policy field; and upstream's cropped manual at
`https://ppigazzini.github.io/r47zen/manual/C47_R47_calc_Crop.pdf`, the URL
Settings opens. `run_pages_home_contract.sh`, `run_site_screens_contract.sh`,
`run_privacy_policy_single_source_contract.sh`, and `run_manual_site_contract.sh`
hold the workflow to the four.

The site also holds the developer docs, `android/docs/dev/` built by zensical
from `android/mkdocs.yml`, at `https://ppigazzini.github.io/r47zen/docs/`, with
`llms.txt` and `llms-full.txt` there; the [writing page](writing.md#doc-pages)
says how the pages and the site's nav keep one set of sections in one order. The
`build` job builds them with `--strict` after the home page, so a docs build
that fails holds back the deploy, policy page included, and `docs-lint` builds
them the same way on every push, so a branch meets the failure first. The theme
loads no font from another origin; a page holding a diagram loads Mermaid from
`unpkg.com`.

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

## Composite Actions And Dependabot

Four composite actions carry setup shared by several jobs:
`./.github/actions/sync-upstream-core` (syncs and hydrates the commit
`resolve-upstream-core` named, its inputs reaching the shell through `env`, and
outputs its URL, commit, and C47 release; the Android lanes, the PGO collector,
and `linux-ci.yml`'s `linux-simulator` and `host-workload-regressions` use it,
while `fuzz-core`, `analyze-core`, `regenerate-verification-metadata`, and the
Pages `manual` and `screens` jobs call `upstream.sh sync` in a step of their
own, as the Windows simulator lane does, since it runs in MSYS2, where the
composite's `bash` would be Git for Windows),
`./.github/actions/setup-signing-tools` (the pinned build-tools, fresh, for the
signing jobs, `sign-dry-run` included; see [Signing
isolation](#signing-isolation)), `./.github/actions/setup-android-sdk` (writable
SDK root, license acceptance, the pinned SDK packages from
`android/r47-defaults.properties`, installed through `retry_with_backoff` from
`scripts/lib/common.sh` because a cache miss downloads several GB and a dropped
connection is transient, and their cache, whose key covers every input the
install step reads and which the action saves itself right after the install)
and `./.github/actions/setup-xlsxio-toolchain` (builds the pinned xlsxio commit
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
[Repository settings](#repository-settings) says how to look for. Dependabot reads
the file on GitHub alone, so `test_published_schemas_contract.py` holds it to
SchemaStore's JSON Schema for it, which refuses a misspelled key or ecosystem. The
schema is a copy: an option Dependabot adds fails there until the copy moves, as
the header of `r47_contracts/published_schemas.py` says how.

Its `uv` entry runs only while Dependabot's updater can install the
`requires-python` floor: an updater that cannot stops with
`tool_version_not_supported` before reading a dependency, and the entry comes out
until it can. Its `uv` ecosystem takes the list from the Python one, which this
prints; check it before raising the floor again:

```bash
curl -fsSL https://raw.githubusercontent.com/dependabot/dependabot-core/main/python/lib/dependabot/python/language.rb |
    sed -n '/PRE_INSTALLED_PYTHON_VERSIONS_RAW = /,/freeze/p'
```

## Action Pins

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
  `android-release.yml`; that and `actions/cache/restore` in
  `privacy-policy-pages.yml` and `collect-pgo-profile.yml`; and those two and
  `actions/cache/save` in `dependency-verification.yml`. The last three call
  `setup-xlsxio-toolchain` and `setup-android-sdk`. The other workflows'
  composite cache actions are already recorded, since those workflows use the
  same `actions/cache` commit.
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
(in the `run_workflow_contracts.sh` group) holds each to one value, and its
header lists them: every third-party action, the tools Shell Lint downloads
against their hook revs, ruff, uv's version and checksum, the Python version,
the runner labels, and Dependabot's scan of the composites.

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
the uv version and checksum in every `setup-uv` step; the `python` group ruff or
ty in `uv.lock`, not the hook rev. Such a pull request fails this contract until
the other copy moves in the same pull request. The `github-actions` entry scans
`/`, which reads `.github/workflows` alone, and `/.github/actions/*`, the
composites, where `setup-android` lives: one group per directory, so a pin both
share, such as `actions/cache`, arrives in two or more pull requests that fail
apart and pass merged. `group-by: dependency-name` would not help: it splits
`actions/cache`, `cache/restore`, and `cache/save` into three. Dependabot reads
its configuration from `main` alone, so this shape is unproven until a bump runs
there.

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
| environments `production-release` and `play-upload`, each with a custom deployment branch policy naming only `main` | the release key and the Play identity reach only [`sign-production-release`](#android-releaseyml) and [`upload-to-play`](#release-environments-and-google-play) | `gh api repos/ppigazzini/r47zen/environments/<name>/deployment-branch-policies` |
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
- the emulators' API levels and hardware profile. The emulators' own ABI is no
  default: it is `x86_64`, the hosted runner's, which the shipped-shape smoke
  builds pass as `-Pr47.abiFilters=x86_64`
- the ABIs of the instrumented test builds, `R47_DEFAULT_ANDROID_TEST_ABI_FILTERS`
- `xlsxio` source URL and commit
- the GMP version, its tarball's SHA-256, and the mirrors that serve it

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
  APK, plus the versioned GitHub release assets published from those bundles and
  from `core-source`, the core's source archive and the GMP tarball; a dev
  prerelease attaches both too
- the unsigned `*-unsigned` hand-off bundles each build job uploads for its
  signing job, on a short retention (`retention-days` in each upload step)

Android names come from `scripts/android/resolve_android_artifact_metadata.sh`,
which both Android workflows and `build_android.sh` call, and
`scripts/android/run_version_naming_contract.sh` locks them:

- a published file is `r47zen_<version>_<upstream short>_<android short>.<ext>`:
  the version first, then both short commits, joined by `_`, so a SemVer
  reader takes the version field exactly
  ([version rules](writing.md#version-numbers)). The production version is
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
- Keep both lanes on the one wrapper-owned build path, `build_android.sh` with
  the lane's one collected profile in `R47_PGO_PROFILE_PATH`, so neither ships
  nor tests a non-PGO release library: the wrapper fails a release build whose
  compile database does not record the collected profile, and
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
