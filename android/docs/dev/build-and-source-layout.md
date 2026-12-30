# Build And Source Layout

This page is the canonical Android ownership, build, and rebuild contract for
this repository. Do not split that contract into a second guide.

Read `project-and-upstream.md` first. This page starts after the project,
upstream, and ownership boundary are already established.

Use this page for build entry points, source ownership, staged-input boundaries,
and checkout-sensitive root surfaces. Read
`ci-and-release-workflow.md` for the GitHub Actions lane split and
`upstream-interface-surfaces.md` for the Android-facing upstream
interface map. Read `tests-and-contracts.md` for the contract-to-test and
rerun-lane map.

## Build At A Glance

- `scripts/upstream-sync/upstream.sh` resolves and hydrates upstream inputs.
- `scripts/android/build_android.sh` is the canonical full Android build path.
- `scripts/android/build_sim_assets.sh` rebuilds the required `build.sim`
  outputs.
- `scripts/android/stage_native_sources.sh` and related helpers refresh
  `android/.staged-native/cpp`.
- Gradle and CMake then compile the Android app against the staged native tree.
- The upstream Meson graph already hard-enables `b_lto=true` for the desktop
  `c47` and `r47` simulator executables in `src/c47-gtk/meson.build`.
- The Android-owned `r47zen` CMake target keeps one shared library load
  path and applies target-scoped ThinLTO compile and link flags on the
  release-native configs, `Release` and `RelWithDebInfo`, using `lld` for the
  link step.

## Python Maintainer Tooling

- The grouped contract lane under `scripts/r47_contracts/` is maintained
  through the repo root `pyproject.toml` and runs with `uv run --locked
  --group dev ...`, on the Python `requires-python` names as its floor;
  `run_contract_suite.sh` sets `UV_PYTHON` to that floor, because uv would
  otherwise pick the newest interpreter on the machine.
- The `dev` group in `pyproject.toml` is the tool set: `pytest`, `hypothesis`,
  `pre-commit`, `ruff`, `ty`, `fontTools`, `pyyaml`, `valgebra` with
  `annotated-types`, and `valgebra-jsonschema`. The schemas' PEP 728 `closed=True` TypedDict is stdlib
  `typing` from Python 3.15, which is why 3.15 is the floor and ruff's
  `runtime-evaluated-base-classes` names `typing.TypedDict`. Dependabot's
  updater installs 3.15, so its `uv` entry proposes these too ([CI and release
  workflow](ci-and-release-workflow.md#composite-actions-and-dependabot)).
- A Python move is one commit: `requires-python`, ruff's `target-version`, ty's
  `python-version`, and every `setup-python` move together, and
  `run_action_pin_consistency_contract.sh` fails until all four agree.
- The font-policy and visual-policy derivers, the font-policy test, and the
  provenance ledger read the shipped calculator fonts through `fontTools`, so a
  partial Python setup is not enough for the full contract lane.

## Build-Relevant File Layout

- `upstream.source`: the tracked upstream URL and ref; a local pin goes in the
  git-ignored `upstream.lock`.
- `src/`, `dep/decNumberICU`, `res/fonts/`, `meson.build`, and
  `meson_options.txt`: the hydrated upstream inputs the build reads.
- `build.sim/`: the Meson build of the simulator, whose generated tables the
  staged core compiles against.
- `scripts/upstream-sync/upstream.sh`: resolve and hydrate the upstream core.
- `scripts/android/build_android.sh`, `scripts/android/build_sim_assets.sh`,
  and `scripts/android/stage_native_sources.sh`: the full build, its
  `build.sim` step, and its staging step.
- `scripts/r47_contracts/data/r47_physical_geometry.json` and
  `scripts/r47_contracts/data/r47zen_ui_contract.json`: the two hand-kept
  inputs the geometry derivers in `scripts/r47_contracts/` read
  ([tests and contracts](tests-and-contracts.md#python-contract-suite)).
- `android/app/src/main/java/io/github/ppigazzini/r47zen/`: the Kotlin shell
  ([Kotlin shell architecture](kotlin-shell-architecture.md)).
- `android/app/src/main/cpp/r47zen/`: the native glue
  ([native core and JNI](native-core-and-jni.md)).
- `android/.staged-native/cpp/`: the staged build-only copy of the core.
- `android/gradle/wrapper/`: the tracked Gradle wrapper the build runs.
- `android/app/build.gradle`: the app's build script, in Groovy, on AGP's
  defaults: Kotlin built in, and the new DSL. It stays Groovy while Gradle and
  AGP support it: a Kotlin rewrite would change no APK byte, and every script
  that reads it as text would move with it.
- `android/r47-defaults.properties`: the toolchain and SDK pins.

## Build Flow

```mermaid
flowchart TD
    A[upstream.source or upstream.lock]
    B[scripts/upstream-sync/upstream.sh]
    C[Hydrated upstream root inputs]
    D[scripts/android/build_sim_assets.sh]
    E[build.sim outputs and generated assets]
    F[scripts/android/stage_native_sources.sh]
    G[android/.staged-native/cpp]
    H[Gradle plus CMake]
    I[debug APK or test artifacts]

    A --> B --> C --> D --> E --> F --> G --> H --> I
```

## Checkout-sensitive root surfaces

Public and partial checkouts do not always keep the full upstream-shaped root
tree present at rest. `scripts/upstream-sync/upstream.sh` and
`scripts/android/build_android.sh` hydrate or verify the required root inputs
for the active lane.

Do not treat the absence of one root file in one checkout as proof that the
Android contract changed. Verify whether the surface is checked in locally,
hydrated on demand, or only exercised in CI before updating the docs.

## Checked-in defaults

- machine-readable Android tool defaults live in
  `android/r47-defaults.properties`, one `R47_DEFAULT_*` key each: the compile,
  target, and minimum SDK, the compile SDK minor, build tools, NDK, CMake, the
  Gradle and AGP versions, the shipped ABI filter, the hosted test and 16 KB
  test API levels and the test ABI filters, the pinned xlsxio URL plus
  commit, and the GMP release with its tarball's SHA-256 and mirrors, among
  others. Read the values from the file; a page that
  copies one is wrong the day the key moves.
- three kinds of reader parse that file: Gradle through
  `java.util.Properties`, `build_android.sh` by sourcing it as shell, and most
  other scripts through `r47_default` in `scripts/lib/common.sh`, which refuses
  a key that is missing, empty, or set twice. They read a line alike only when
  it is plain, so `test_defaults_file_contract.py` holds every line to a
  comment, a blank, or `KEY=value` with a value of letters, digits, and
  `._:/@+,-`, each key set once, and the keys both ways to the code: a key
  nothing names is dead, and a key the code names must be in the file.
- two of those keys are about Java and they are not interchangeable. Read the
  values from the file; what matters here is which is which:
  - `R47_DEFAULT_ANDROID_BUILD_JDK_VERSION` is the JDK the Gradle Java toolchain
    in `android/app/build.gradle` resolves: javac and the JVM unit tests run on
    it, and the Kotlin compile reads its JDK home. That makes it a requirement
    on the host rather than a description of it: a host with no matching
    installation fails with "Cannot find a Java installation on your machine"
    instead of silently compiling on whatever `JAVA_HOME` points at. It does not
    choose the JDK that runs Gradle, AGP, and the Kotlin compiler: `JAVA_HOME`
    does, or `java` on `PATH` when it is unset, and no tracked file pins either
    on a host. CI makes the two equal through
    the `actions/setup-java` steps that
    `run_build_jdk_pin_coherence_contract.sh` holds to this key, so a host that
    launches Gradle on another JDK runs a build CI never ran.
    `./scripts/android/build_android.sh --doctor` reports it as the `build jdk`
    row, searching every installation Gradle would, not just `JAVA_HOME`.
  - `R47_DEFAULT_ANDROID_JAVA_VERSION` is the language and bytecode level the
    app is compiled *to* (`sourceCompatibility`, `targetCompatibility`, and the
    Kotlin `jvmTarget` AGP derives from them; verified by reading the emitted
    class-file major version, not inferred). Its reach is narrow. The app has
    no Java source of its own, which `find android/app/src -name '*.java'`
    shows by printing nothing, so `sourceCompatibility` governs only the
    ViewBinding classes AGP generates; it does not affect Kotlin source. What
    the key moves is the class-file format of everything compiled, which D8,
    or R8 in a minified release, compiles into dex; no JVM runs on a device. A
    higher level can let the Kotlin compiler use a newer Java feature
    directly, and can force a higher `minSdk`. The Java versions and d8 pages
    in [the toolchain references](official-references.md#toolchain-references)
    state each of these.

    The key stays below the build JDK because moving it changes shipped dex,
    and only a device or emulator runs dex: here, the connected lane. The
    Kotlin compiler is not what holds it there: with the key raised to the
    build JDK, `:app:compileDebugKotlin` on the KGP the catalog's `kotlin`
    entry names emits that JDK's class-file major version. That compile is
    the only step measured at that level; D8, R8, and the connected lane are
    not. Move the key only when `:app:assembleDebug`, `:app:assembleRelease`
    (which runs R8), and the connected lane pass on the new value, and confirm
    the level with `javap -v` on a class `:app:compileDebugKotlin` emitted.
- settings-owned repositories via `android/settings.gradle`
- version catalog `android/gradle/libs.versions.toml`, which owns the AGP
  plugin coordinate, the Kotlin Gradle plugin version, and the AndroidX and
  Material library versions.
  `run_toolchain_pin_coherence_contract.sh` holds `R47_DEFAULT_ANDROID_AGP_VERSION`
  equal to it.
- Jetifier explicitly disabled in `android/gradle.properties`
- base `namespace` and `applicationId` `io.github.ppigazzini.r47zen`
- the app, JVM-test, instrumentation-test, and instrumentation-host sources
  (`main`, `test`, `androidTest`, and `instrumentationHost`) live under
  `app/src/**/java/io/github/ppigazzini/r47zen` so manifest, layout, and JNI class
  wiring stay aligned with that checked-in identity
- debug builds add `applicationIdSuffix ".debug"`
- release version inputs come from `r47.versionCode`, `r47.versionName`, and
  `r47.coreVersion`; without the first two, Gradle reads the next release's
  numbers from `R47_DEFAULT_ANDROID_VERSION_CODE` and
  `R47_DEFAULT_ANDROID_VERSION_NAME` in `android/r47-defaults.properties`
- the About line names both commits, as the published file names do:
  `R47 Zen <versionName> (<versionCode>), <android8>`, then
  `Core: C47 custom build <core8>`. `<android8>` comes from
  `r47.sourceCommit`; a build without it reads its own tree and adds `-mod`
  for uncommitted changes. `r47.upstreamVersion`, which `build_android.sh`
  takes from `scripts/android/read_upstream_version.sh`, is the core's
  `VERSION1` only when upstream's tag of that name points at the core commit,
  and then the core line reads `Core: C47 <version>, <core8>`. Upstream sets
  `VERSION1` when it cuts a release and keeps it until the next, so a commit
  between releases carries the last release's number, and upstream's own
  build names it `custom build <commit>`. `SettingsPreferenceSummaryTest`
  locks the format, `run_version_naming_contract.sh` the tag check
- release minify and resource shrinking default to on via
  `r47.releaseMinify` and `r47.releaseShrinkResources`
- `r47.releaseChannel=dev` switches the release install identity to `.dev`,
  appends `-<token>` to `versionName`, making it a SemVer pre-release of the
  next release (the CI token is `<run>.<attempt>`; without one it is the core
  commit), defaults `testBuildType` to
  `release`, and uses dedicated prerelease signing when the full
  `R47_PRERELEASE_*` or `r47.prerelease*` input set is present. Without it AGP
  writes `app-release-unsigned.apk`, which is how CI builds the dev APK before
  `sign-dev-prerelease` signs it; `build_android.sh` reads the file name from
  `output-metadata.json` rather than assuming one
- release native debug symbols default to `FULL` via
  `r47.releaseNativeDebugSymbolLevel`

## Dependency update cadence

- Update `android/r47-defaults.properties` when SDK, NDK, CMake, build-tools,
  hosted-emulator, xlsxio, or GMP pins change, then rerun `./scripts/android/build_android.sh --doctor`
  before a broader build.
- Review AGP compatibility and JDK requirements whenever a new AGP stable line
  is adopted; keep `android/gradle/libs.versions.toml` and
  `android/r47-defaults.properties` aligned when that happens. AGP states a
  minimum JDK, not a maximum, so "AGP requires JDK N" is not evidence that the
  build JDK must be N: raising
  `R47_DEFAULT_ANDROID_BUILD_JDK_VERSION` past it is a measurement (compile,
  JVM unit tests, coverage gate, lint, `assembleDebug`), not a reading.
- Review compile and target SDK levels when Android publishes the next stable
  API level, and keep local plus hosted test lanes on explicit API images.
- Review NDK and CMake pins when Android's AGP/NDK guidance or CMake release
  notes move, and rerun packaging checks before landing the update.
- Kotlin is pinned as the `kotlin` entry in `android/gradle/libs.versions.toml`.
  `android/build.gradle` puts that Kotlin Gradle plugin (KGP) on the root
  buildscript classpath, the route the
  [AGP 9.0 release notes](https://developer.android.com/build/releases/agp-9-0-0-release-notes)
  give for running AGP's built-in Kotlin on a KGP newer than the one AGP
  depends on, and declares AGP `apply false` beside it so KGP on that
  classloader sees AGP's classes. Its compiler must read the Kotlin metadata
  of every catalog library: kotlinx-serialization is built with a newer Kotlin
  than AGP's own KGP reads, and on that KGP `:app:compileDebugUnitTestKotlin`
  refuses it. Gradle upgrades a KGP older than AGP's to AGP's, so the entry
  can only raise the compiler; `./gradlew buildEnvironment` prints the
  resolution as `kotlin-gradle-plugin:<AGP's> -> <catalog's>`. No contract
  holds the pair. JetBrains states the Gradle and AGP range each KGP fully
  supports
  ([toolchain references](official-references.md#toolchain-references));
  no contract compares the pins to it. Prove an AGP or `kotlin` bump with lint,
  the JVM unit tests, detekt, and `:app:compileDebugAndroidTestKotlin`; running the
  instrumented tests is the connected lane's.
- Review the xlsxio pin only when upstream font-generation behavior, security
  fixes, or CI breakage require it.
- GMP is pinned by release, by the SHA-256 of its `gmp-<version>.tar.xz`, and
  by the mirrors that serve it, the `R47_DEFAULT_GMP_` keys.
  `scripts/android/fetch_gmp_source.sh` fetches the tarball into
  `~/.cache/r47/gmp` and refuses one with another SHA-256;
  `scripts/android/build_gmp.sh` builds it with the compiler and flags its
  caller names, into `~/.cache/r47/gmp/build/<key>`, the key a hash of every
  input, so a build reuses another's GMP only when all of them match.
  `run_gmp_build_contract.sh` holds both. The app's `CMakeLists.txt` runs
  `build_gmp.sh` at configure time, and every host harness through
  `r47_host_gmp` in `scripts/lib/common.sh`
  ([native core and JNI](native-core-and-jni.md#gmp) says which GMP each build
  links, and why). The configure options are
  `build_gmp.sh`'s own, and its header gives the reason for each. One is a
  gap: GMP's arm64 assembly is off, because GMP 6.3.0's carries no BTI
  property and `check_native_hardening.sh` refuses a library that lost BTI. A
  GMP release that adds it is the time to turn the assembly on, and
  `check_native_hardening.sh` then decides.

  The SHA-256 is all a build checks, so the commit that moves the pin checks
  the signature: it downloads the new `gmp-<version>.tar.xz` and its `.sig`
  from [GMP](official-references.md#native-and-build-integration), runs
  `gpg --verify` with the key GMP names, and carries the `VALIDSIG` line and
  the tarball's `sha256sum` in its body. Review the pin when GMP ships a
  release; it ships seldom, and its site lists each one.

### The minSdk floor

The app installs on Android 7.0, API 24, and up, and that floor is the
maintainer's decision: it may fall and never rises, so no dependency update may
need more. `app/build.gradle` reads `minSdk` only from
`R47_DEFAULT_ANDROID_MIN_SDK`, with no property to override it, and
`test_min_sdk_floor_contract.py` holds that key at 24 or below and refuses
`tools:overrideLibrary` in any tracked manifest or Gradle file. AGP's manifest
merger refuses a library on the app's classpath that asks for more, but merges
the instrumented-test APK's libraries without that check, and that APK installs
on the minSdk emulator row. `./gradlew :app:checkLibraryMinSdk` reads the
manifest of every library on the release and instrumented-test runtime
classpaths and fails on one above the floor; android-ci runs it through
`scripts/android/run_library_min_sdk_seed.sh`, which first sees it refuse a
seeded library that asks for minSdk 26 on each classpath. A library's
manifest is all the task reads: a plain JAR has none, and a call it makes to a
newer API shows only on the minSdk row.

## Repository ownership map

[project and upstream](project-and-upstream.md#clean-overlay-checkout-before-hydration) says
which paths this repo tracks and which a sync hydrates, its
[ownership table](project-and-upstream.md#ownership-table) who owns each,
and its [source zones](project-and-upstream.md#source-zones) which page
owns each script directory and source file. Two build facts it leaves to
this page:

- `android/` also owns the notice text the packages ship: the notice
  inventory Android packaging reads, the notices the simulator CI artifacts
  carry, and the rule for copying notice text from a hydrated
  upstream submodule such as `dep/jimtcl` when one joins the package evidence.
- New repo-owned automation goes under `scripts/` and its feature folders,
  never under `tools/`, `src/`, or another upstream-shaped folder: git ignores
  those, and a sync writes upstream's tree there.
- Shell runs tools and checks their exit codes. Code that parses or builds a
  structured format beyond one field read is Python, in a typed `.py` file
  beside the script that runs it with `python3 -I`, so `ruff`, `ty`, and a
  test that feeds it a fixture all reach it;
  `run_embedded_python_contract.sh` refuses a Python program embedded in a
  script, a workflow, or a composite action. JSON in shell goes through `jq`.
  A new check on a workflow's jobs, needs, or outputs reads them through
  `scripts/r47_contracts/_workflows.py`, which parses the YAML, rather than
  matching its text.
- A script's header names each `R47_*` variable it reads, and what it
  changes, so the header, not a page, is where a script's settings and test
  seams are listed; check 13 of the docs lint holds that
  ([writing](writing.md#the-gates)).

## Android Root Dependency Split

When auditing top-level stale paths for Android, do not use repo-wide activity
as proof that Android still needs a path. The current Android lane has a
narrower dependency set.

Current full-lane hard dependencies:

- the hydrated upstream root Meson inputs `meson.build`,
  `meson_options.txt`, and `dep/meson.build`, because the Android-owned helper
  configures the root Meson build graph directly for `build.sim`
- hydrated upstream `dep/decNumberICU`, because Android staging and the staged
  native CMake build both consume it

Current full-lane Android-owned build entry:

- `scripts/android/build_sim_assets.sh`, which reconfigures `build.sim` with
  `-DRASPBERRY=false -DDECNUMBER_FASTMUL=true` and runs `ninja sim`. When the
  explicit test mode is enabled, it also builds `testPgms`, stages
  `build.sim/src/generateTestPgms/testPgms.bin` into `res/testPgms/`, and runs
  `meson test -C build.sim --print-errorlogs`.

Root surfaces outside the Android lane:

- `Makefile`
- `tools/onARaspberry`
- `subprojects/gmp-6.2.1.wrap` and `subprojects/packagefiles/gmp-6.2.1`, the
  firmware's GMP, which upstream's `meson.build` builds only on a cross build

Current `--android-only` lane behavior:

- skips the script's own resolve, hydration, `ninja sim` build of
  `build.sim`, and clean
- first checks the staged tree against current canonical `src/c47`,
  `dep/decNumberICU`, generated outputs under `build.sim`, canonical fonts
  under `res/fonts`, and refuses a stale one
- then runs Gradle, whose `prepareStagedNativeInputs` runs before every native
  build in any lane: it takes the upstream commit the build passes, or resolves
  one (`--auto --write-lock`) when none is passed, hydrates missing paths,
  reconfigures `build.sim` through Meson, builds the generated tables with
  ninja, and re-stages. So this lane needs `meson`, `ninja`, `xlsxio_xlsx2csv`,
  `m4`, and a resolvable upstream like the full one; it does not execute
  `Makefile`

Root surfaces that never justify an Android ownership claim:

- the upstream `dist` and `distS` release-packaging scripts
- upstream DMCP SDK submodule paths under `dep/DMCP_SDK` and
  `dep/DMCP5_SDK`, which the Android lane never stages, even after
  `scripts/upstream-sync/hydrate_submodules.sh` has fetched them
- cross-build helper tools such as `tools/add_pgm_chsum`, `tools/modify_crc`,
  `tools/gen_qspi_crc`, and `tools/size.py`

## Build entry points

Public maintainer entry points:

- `./scripts/upstream-sync/upstream.sh sync --latest --write-lock` is the
  authoritative upstream hydration entry point, and running it again is how a
  checkout moves to a newer upstream HEAD. It reads Git-tracked defaults from
  `upstream.source` and resolves the latest commit from the configured upstream
  ref; `--auto`, the default, which `build_android.sh` and CI use, takes an
  `upstream_commit` in the Git-ignored local `upstream.lock` first. Because
  `--write-lock` writes the synced commit there, a checkout synced once with
  `--auto --write-lock` stays at that commit on every later `--auto` sync and
  build, with only a stderr note to say so. It writes the resolved
  upstream tree into the working tree. It leaves out every path in
  `REPO_OWNED_RESTORE_PATHS`, so it never writes a file this repo tracks, staged
  or not, and a tracked edit needs no `--force`; shared upstream-shaped root
  files such as `Makefile`, `meson.build`, `meson_options.txt`, `dep/`,
  `docs/code/meson.build`, `subprojects/`, and `tools/` stay upstream-owned. It
  writes only the files whose content differs, so an unchanged file keeps its
  mtime and a changed one gets the current time, and it removes the files its
  last sync wrote that the commit no longer holds. A manifest in the git
  directory (`r47-upstream-manifest.json`) records what each sync wrote, and
  `scripts/upstream-sync/apply_upstream_archive.py` writes the tree; a sync
  refuses to overwrite a hydrated file edited since, or a file of yours where
  the commit adds one, unless `--force`, and writes nothing when it refuses.
  The upstream paths a build rewrites in place, the staged `testPgms.bin` and
  upstream's own `constantsVerification.txt`, are in
  `UPSTREAM_BUILD_REWRITTEN_PATHS` and do not count as edits. A sync that stops
  halfway is resumed by the next one, without `--force`.
  `--write-lock` writes the resolved state to `upstream.lock` only once the tree
  is complete. `upstream.sh hydrated-commit` prints the commit the last complete
  sync wrote. `run_upstream_sync_contract.sh` holds each rule.
- `scripts/upstream-sync/hydrate_submodules.sh <commit> [<url>]` checks out
  each submodule at the commit upstream pins, which a sync, built on
  `git archive`, leaves out. A submodule already checked out at that commit is
  left alone, edits and all, with no network; any other is fetched beside the
  old checkout and swapped in only once checked out, so a failed fetch, offline
  or not, keeps the old one. `build_android.sh` runs it on every full build.
- `./scripts/android/build_android.sh` is the authoritative Android debug-build
  entry point. It detects Java and the Android NDK, resolves one shared
  upstream commit through `scripts/upstream-sync/upstream.sh`,
  syncs that resolved core with `sync --if-missing --commit`, which skips only
  when every path `UPSTREAM_REQUIRED_DIRS` and `UPSTREAM_REQUIRED_FILES` name in
  `upstream.sh` (among them `src/c47`, the root Meson inputs, `dep/decNumberICU`,
  the `Makefile`, and `tools/onARaspberry`) and the canonical calculator fonts
  are present and the last complete sync wrote that commit,
  so the commit the build stamps is the tree it builds, runs
  `scripts/android/build_sim_assets.sh` to reconfigure `build.sim` through
  Meson and build `ninja sim`,
  stages native inputs into
  `android/.staged-native/cpp`, regenerates staged native metadata there,
  requires the canonical calculator font assets under repo-root `res/fonts`, writes
  `android/local.properties`, and runs Gradle `clean`, skipped when the staged
  inputs' fingerprint is unchanged and `android/app/.cxx` exists, then
  `assembleDebug`, or `assembleRelease` and `bundleRelease` when
  `R47_RELEASE_CHANNEL` is set, through the repo `./gradlew` launcher backed by
  the tracked wrapper runtime under `android/gradle/wrapper/`. Missing wrapper
  files are a repo-integrity failure, not a signal to fall back to host Gradle.
  It also exposes `--doctor`: the script resolves the SDK, the NDK, CMake, and
  the pins as a build does, then hands them to
  `scripts/android/build_doctor.py`, which runs on `python3` (a host without one
  is told so first), reports every row, and exits 1 when the host lacks what the
  build cannot provide: the build JDK, the SDK platform and build tools, the NDK
  (a missing one on its row, not a stop before the report; another installed one
  warns that it is not the pin), CMake at the pinned version (a `cmake` on
  `PATH` of another version fails AGP, so it fails the row), `meson`, `ninja`,
  `python3`, `pkg-config`, `m4`, which GMP's `configure` needs, and the GTK 3,
  FreeType, and GMP packages upstream's Meson requires, which
  `scripts/android/install_linux_build_deps.sh` installs on Debian or Ubuntu.
  xlsxio, on `PATH` or in the prefix a full build installs it to
  (`R47_XLSXIO_PREFIX`, by default the cache), the font source, and the staged
  inputs, which a full build provides, report without failing, except that the
  xlsxio row fails when xlsxio is still to be built and `pkg-config` finds no
  minizip. Beside it come `--run-sim-tests` to run upstream's stock suite from
  the full build, through `scripts/android/build_sim_assets.sh --run-tests` (the
  suite on the app's own configuration is
  `run_upstream_suite_android_config.sh`), and `--android-only`, which skips the
  script's own native steps and refuses stale staged native inputs. The script
  reads its flags into one mode, full, `--android-only`, `--doctor`, or
  `--pgo-profile-only`, and refuses a combination it would not honor before it
  resolves anything: `--doctor` beside any other flag, `--android-only` beside
  `--run-sim-tests` or a PGO flag, and `--pgo-profile-only` beside packaging
  verification. Every step runs from `main`, so an edit to the script during a
  build cannot run in it. `--collect-host-pgo` is a full-build-only flag: the
  wrapper runs the host-side PGO collector after staging and the clean and
  before Gradle, and builds with the profile it collected. `--pgo-profile-only`,
  what CI's profile jobs run, stops after the collection, before Gradle. A build
  with `R47_PGO_PROFILE_PATH` set, as CI's build jobs run, builds with that
  file. Either way a release build fails unless the newest release
  `compile_commands.json` of every packaged ABI records `-fprofile-use=<that
  profile>`; `--host-pgo-output-dir` chooses the emitted `.profdata` location.
  `R47_RELEASE_CHANNEL=dev` builds the dev release APK and bundle, as android-ci
  does, and `R47_RELEASE_CHANNEL=prod` the production ones, as
  `android-release.yml` does; both leave the program-load test bridge out, and
  both are unsigned unless signing inputs are set. With no channel the wrapper
  builds the debug APK. It also forwards optional extra Gradle arguments from
  `R47_GRADLE_ARGS`, split on blanks; CI passes its daemon and console flags
  there. Hosted CI's emulator ABI override is
  `R47_CONNECTED_ANDROID_TEST_ABI_FILTERS`, which
  `run_connected_android_tests.sh` reads. Add `--verify-packaging` with
  `R47_RELEASE_CHANNEL=dev` when you want the local build to write the same
  release evidence files CI publishes for Android APK artifacts. On the default
  debug build it fails: that APK carries the instrumentation host and
  `gwpAsanMode`, which the collector refuses.
- `./scripts/android/build_android.sh --android-only` is the faster
  Android-only path. It skips the script's resolve, hydration, `ninja sim`, and
  clean, and refuses to continue unless
  `android/.staged-native/cpp/STAGED-INPUTS.properties` still matches the
  canonical root, generated inputs, and the current calculator font source. It does not skip Meson or
  re-staging: Gradle's `prepareStagedNativeInputs` runs both, as in every lane
  that builds native code.
- `./scripts/android/build_android.sh --run-sim-tests` runs upstream's stock
  suite from the full build path, as the release lane does. It stages
  `res/testPgms/testPgms.bin` before the suite runs, and is intentionally
  incompatible with `--android-only`.
- `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --collect-host-pgo`,
  then `bash scripts/workload-regressions/run_upstream_suite_android_config.sh`,
  is the CI-matching Android build lane in one run: CI splits it into a profile
  job, `--pgo-profile-only`, and a build job with `R47_PGO_PROFILE_PATH`. The
  wrapper builds the APK and bundle with the collected profile, and the script
  runs upstream's suite as the app builds the core, with that profile
  ([tests and contracts](tests-and-contracts.md#upstream-suite-on-the-apps-configuration)).
- `cd android && ./gradlew assembleDebug` refreshes a stale staged tree itself:
  `prepareStagedNativeInputs` runs before the native build. Its prerequisites
  are those of that task, `meson`, `ninja`, `xlsxio_xlsx2csv` on `PATH` (or
  in the xlsxio cache a full build fills), `m4` for the GMP build its CMake
  configure runs, and a resolvable upstream, not a current staged tree.
- `cd android && ./gradlew lint` is the maintained Android Lint lane when
  Kotlin, Java, manifest, resource, or Android Gradle files change. Lint is not run
  automatically by `assembleDebug`, so CI and local maintainer verification
  need to call it explicitly. `android/app/lint.xml` holds only the
  suppressions whose reason holds for every file; one with a local reason sits
  at its site, as `tools:ignore` in XML or `@SuppressLint` in Kotlin, next to
  the comment that justifies it.
- `cd android && ./gradlew :app:bundleRelease` or
  `cd android && ./gradlew :app:assembleRelease` is the module-local release
  lane, with the same prerequisites as `assembleDebug`. Release
  builds remain unsigned unless all `r47.releaseStore*` and `r47.releaseKey*`
  inputs are supplied together.
- `cd android && ./gradlew :app:testDebugUnitTest` validates the Robolectric
  and fixture-backed Android JVM suite.
- `cd android && ./gradlew :app:assembleDebugAndroidTest` compiles and
  packages the instrumentation suite, and `stageProgramFixtureAssets` stages
  the upstream `PROGRAMS` fixtures into the test APK's assets under
  `program-fixtures/PROGRAMS`. The app APK never carries them, and a lint,
  unit-test, or assemble run never stages them; the tests read them through
  the instrumentation context. The storage tests launch
  `StorageAccessTestActivity` and open documents of `RecordingDocumentProvider`,
  both from `src/instrumentationHost`, which has to be in the app's manifest: it
  joins the debug source set always and the release one only with
  `-Pr47.includeInstrumentationHost=true`, which the instrumented lanes pass, so
  a release androidTest build without it does not compile. The same manifest sets
  `android:gwpAsanMode="always"`, so the debug build and every instrumented run
  crash on a heap error GWP-ASan samples. `collect_packaging_evidence.sh` fails a
  signed APK whose manifest declares either test host or sets `gwpAsanMode`,
  whatever its variant, so it also fails the debug APK. The
  JVM tests host on a plain `ComponentActivity`.
  `:app:connectedDebugAndroidTest` requires a device or emulator and
  `-Pr47.includeProgramLoadTestBridge=true`, without which most instrumented
  classes find no bridge natives, and `-Pr47.abiFilters=arm64-v8a,x86_64` is the
  supported override when that emulator is `x86_64`. The current required emulator-backed coverage includes
  the repo-owned `scripts/android/run_connected_android_tests.sh` wrapper,
  which runs one selection per class: each non-fixture instrumentation class on
  its own, then the whole `ProgramFixtureInstrumentedTest` class, which covers
  the host workload set,
  [tests and contracts](tests-and-contracts.md#host-regression-and-build-contracts), under GNU `timeout --kill-after`. A comma-joined class filter runs only its
  first class under `connectedReleaseAndroidTest`, so no filter names two.
  The wrapper skips a class whose `@SdkSuppress` floor is above the device's API
  level; every other selection is required: a timeout fails the lane rather than
  degrading coverage, and so does a selection that reports success having
  executed no test or reports a class other than the one it asked for. Only a
  selection whose APK install stalled, before any test started, [runs once
  more](tests-and-contracts.md#android-instrumentation-contract-suite). Each
  selection starts from an empty results directory and is counted on its own
  results, which the wrapper then keeps under
  `androidTest-results/selections/<selection>`. The wrapper runs
  `connectedReleaseAndroidTest` when the build type is `release` (the default on
  the `dev` channel, which is how CI runs it) and `connectedDebugAndroidTest`
  otherwise. `ProgramFixtureInstrumentedTest` loads each program through the
  Android `READP` path, and its `MANSLV2.p47:stop` case is bounded: once the
  harness observes real run activity it presses `R/S` on the same key buffer as
  the live keypad. The required emulator coverage also includes
  `DisplayLifecycleInstrumentedTest`, which proves that background save and a
  Settings-style pause or resume preserve the visible packed LCD snapshot on a
  staged `SPIRALk` graph, and `SystemBarInsetsInstrumentedTest`, which proves
  with fullscreen off that the calculator and the Settings screen stay out of
  the system bars.
- `ProgramFixtureInstrumentedTest` also treats LCD redraw activity from the JNI
  snapshot as valid run evidence for fast-returning fixtures such as
  `GudrmPL.p47`, matching the host workload harness instead of requiring only
  step, pause, wait, or `VIEW` markers.
- `MANSLV2.p47` solves cos x = x to 1000 digits and converges by itself, so
  both the host and the Android lanes run it twice. `MANSLV2.p47` runs to its
  end and must leave in Y the root's first 999 digits after "0.", the Dottie
  number's, which `test_manslv2_root_contract.py` computes apart from the core
  and holds the harness's and the Android test's copies to. `MANSLV2.p47:stop`
  must show post-load activity, then stop on a pushed `R/S` inside a maintained
  budget, a fifth of the converging run, and end with no calculator error but
  "Solver abort" (`ERROR_SOLVER_ABORT`), which that `R/S` raises when it lands
  inside the solver. A fixture name with a colon is a second scenario on the
  file before it.
- `make sim` is the canonical root simulator and generator validation path for
  the upstream-shaped desktop lane. Android full builds drive the same
  `build.sim` Meson/Ninja targets through `scripts/android/build_sim_assets.sh`
  rather than routing through the root Makefile. Each `android-ci.yml` run that
  the release gate lets build runs upstream's suite on the upstream commit it
  resolves as upstream builds it, in `upstream-simulator-sanity`; instrumented,
  to train the PGO profile, in `collect-pgo-profile`; as the app builds the
  core, in the build job, through `run_upstream_suite_android_config.sh`; and as
  the app builds it for arm64, in `upstream-suite-arm64`. The release lane runs
  the instrumented one, in `collect-release-pgo-profile`, and the first, through
  `./scripts/android/build_android.sh --run-sim-tests`, which stages the
  generated `testPgms.bin` into `res/testPgms/` before running `meson test -C
  build.sim`; the app-configuration run there would be a new gate on a release,
  the maintainer's to add.

Internal helpers:

- `scripts/upstream-sync/upstream.sh` owns the grouped upstream resolution and
  sync implementation. Document the grouped path directly when the task is
  about upstream resolution or restore-boundary internals.
- `scripts/android/build_android.sh` owns the grouped Android build
  implementation.
- `scripts/android/build_sim_assets.sh` owns the Android full-lane
  `build.sim` Meson/Ninja generation step, plus the optional simulator-native
  test lane when `--run-tests` is set, and is normally invoked by
  `scripts/android/build_android.sh` or
  `scripts/android/prepare_native_build_inputs.sh`. The second, which Gradle's
  `prepareStagedNativeInputs` runs before every native build, passes
  `--generated-only`: ninja builds just the generated tables the staged core
  compiles against (`r47_sim_generated_files` in `scripts/lib/common.sh`,
  which `stage_native_sources.sh` and `compute_staged_native_inputs.sh` read
  too), not `sim`. Upstream's `vcs.h` target is always dirty, so `ninja sim`
  recompiles every simulator object on each run; the tables alone are a no-op
  when current.
- `prepare_native_build_inputs.sh`, which Gradle's `prepareStagedNativeInputs`
  runs, hydrates a checkout that lacks an upstream path it needs through
  `upstream.sh sync` of the resolved commit, never a partial archive of the
  missing paths, so `upstream.sh hydrated-commit` names the commit the tree
  holds and an edited hydrated file is refused, not overwritten. It labels the
  staged core with the commit it resolved, so it refuses one that differs from
  the commit the last sync recorded, an override or a lock moved since, and
  `build_android.sh --android-only` refuses to stamp an upstream commit that
  does not start with the staged core version: either would put a commit in an
  APK's metadata that its native code does not hold.
- `scripts/android/stage_native_sources.sh` stages canonical native inputs into
  `android/.staged-native/cpp` and is normally invoked by
  `scripts/android/build_android.sh`.
- `scripts/android/generate_staged_native_metadata.sh` refreshes
  `STAGED-SOURCE-MANIFEST.txt` and `staged_native_sources.cmake` inside the
  build-only staging root. It is an internal helper, not a primary maintainer
  entry point. The core's sources in that list are upstream's own `c47_src` in
  `src/c47/meson.build`, read by `r47_core_c47_sources` in `scripts/lib/common.sh`,
  which the harness builds read too: `src/c47` also holds
  `reservedRegisterLookupGenerator.c`, a developer tool with its own `main()` that
  upstream does not compile, so a glob of the directory would link it into the
  app.
- `scripts/android/compute_staged_native_inputs.sh` fingerprints the canonical root,
  generated, and calculator-font inputs behind `--android-only`
  freshness checks and writes `STAGED-INPUTS.properties` during staging.
- `scripts/android/stage_program_fixture_assets.sh` stages canonical upstream
  `res/PROGRAMS` fixtures for instrumentation coverage; the
  `stageProgramFixtureAssets` task in `android/app/build.gradle` runs it into
  the androidTest assets. The host PGO collector and the workload harness read
  the hydrated `res/PROGRAMS` instead.
- `scripts/site-screens/render_site_screens.sh` builds
  `scripts/site-screens/site_screens.c` and `site_screen_svg.c` with the glue and
  the staged core the same way, one object per source in parallel, then runs each
  scene `scripts/site-screens/scenes.txt` lists into an SVG for the Pages site.
  The scenes call upstream functions such as `fnEqNew`, `setEquation`, and
  `fnEditMatrix` directly, and one loads `res/PROGRAMS/FactRec.p47`, so an
  upstream rename or a dropped program breaks this render first; the Pages lane
  then republishes the live screens
  ([ci-and-release-workflow.md](ci-and-release-workflow.md#the-pages-site)).
  It then runs `:app:testDebugUnitTest --rerun` on `SiteDeviceSvgTest`, so it
  needs a JDK and the Android SDK, and lays the stack screen into the device the
  test draws with `scripts/site-screens/compose_device_svg.sh`.
- `scripts/keypad-fixtures/export_upstream_keypad_fixtures.sh` owns the grouped
  keypad-fixture exporter implementation; it compiles
  `scripts/keypad-fixtures/keypad_fixture_exporter.c` with the glue and the
  staged core, one object per source in parallel, and runs it. The build is
  `keypad_host_build` in `scripts/keypad-fixtures/keypad_host_build.sh`, which
  the softkey and main-key parity contracts build through too, so the three read
  the same scenes. Like the app's CMake build, it compiles `softmenus.c` with
  `r47zen/softkey_capture_redirect.h` and the glue with
  `R47_SOFTKEY_CAPTURE_REQUIRED`, so the softkey capture records there as in
  the app ([upstream interface surfaces](upstream-interface-surfaces.md#softkey-capture)); the other
  host builds of the glue leave both out, and the capture records nothing. It writes the
  tracked test resources, or `--output-dir`. Each scene names the label mode
  the app's scene entry, `r47_fill_keypad_snapshot`, resolves it in. A scene
  in a mode other than ON that shows what ON shows in its state fails the
  export, so each mode's scene tests that mode. A scene sets its state through
  the core's functions, or presses keys through `r47_send_sim_key`, the app's
  key path, as the parity contract's `seq-` states do: CONST by g +, FLAGS by
  f 3, the register browser by g up, alpha entry in PEM by f R/S and f XEQ.
  `scripts/keypad-fixtures/report_keypad_fixture_drift.sh` exports to
  `android/build/keypad-fixtures-export` and reports what differs from the
  tracked scenes; it fails on a failed export, a scene it cannot read, or drift
  with no upstream move. The exporter refuses an upstream commit that is not the
  staged core's.
- `scripts/android/run_connected_android_tests.sh` owns the grouped hosted
  emulator instrumentation wrapper. It runs each non-fixture Android test class
  as a selection of its own and the whole `ProgramFixtureInstrumentedTest`
  class, which runs each program fixture it names, as a last one, each
  selection under GNU `timeout`; all are required. First it marks Android's
  "Viewing full screen" confirmation seen
  (`settings put secure immersive_mode_confirmations confirmed`): on Android 7
  that system window covers the app and the system refuses a test's tap on it.
- `scripts/workload-regressions/run_workload_regressions.sh` owns the grouped
  workload-regression implementation: it compiles the host harness once, one
  object per source in parallel, runs each required fixture in its own host
  process, and applies the same outer timeout-and-kill safety net to each of
  them. This is
  the focused host compatibility harness, not the normal pull-request owner of
  the collector-driven host-core PGO contract.
- `scripts/workload-regressions/collect_host_pgo_profile.sh` owns the
  host-core PGO collector: it trains an instrumented upstream `testSuite` build
  on upstream's whole suite, the `testSuiteList.txt` its `ninja test` runs, run by
  upstream's `tools/runTestSuite.py` with a process for each test file, plus the
  imported `.p47` fixtures and `gmp_pgo_training.c`, and merges the indexed
  `.profdata` the release native build consumes. All three link the GMP
  `build_gmp.sh` builds with the instrumented flags, the `testSuite` through a
  `gmp.pc` the collector writes, since upstream's `meson.build` takes GMP from
  pkg-config. LLVM keys a static
  function's counters by the path the compiler was given, and the `testSuite`
  build passes upstream sources relative to its build directory while the
  Android build passes the absolute staged path, so the collector renames the
  `src/c47` and `dep/decNumberICU` keys to the staged path before the final
  merge, and fails when it finds none to rename; without it, no static
  function's counters from the suite would be looked up. Its `--help` names the
  corpus and the profiling-runtime shim the NDK makes necessary; it normally
  runs through `scripts/android/build_android.sh --collect-host-pgo`.
- `scripts/package-notices/generate_simulator_notice_artifacts.sh` owns the
  grouped simulator-package notice implementation.

## Canonical versus staged native inputs

Canonical inputs for shared core work:

- `src/c47`
- `dep/decNumberICU`
- generated outputs under `build.sim`
- Android-only code under `android/app/src/main/java`
- Android bridge, HAL, and stub code under `android/app/src/main/cpp/r47zen`
- the GMP release `android/r47-defaults.properties` pins, which
  `build_gmp.sh` builds outside the tree, never staged

Staged Android inputs built by CMake:

- `android/.staged-native/cpp/c47`
- `android/.staged-native/cpp/decNumberICU`
- `android/.staged-native/cpp/generated`

Staging strips the `src/` and `dep/` prefixes: `src/c47/assign.c` stages as
`android/.staged-native/cpp/c47/assign.c`, and `dep/decNumberICU/` as
`android/.staged-native/cpp/decNumberICU/`. A staged path is not an upstream
path, and the staged copy is replaced on the next build.

Development rule:

- Change the canonical root sources for shared calculator behavior.
- Change the build-only staged tree directly only when working on staging logic
  or generated metadata.
- Change tracked Android-specific code under
  `android/app/src/main/cpp/r47zen` for shims, stubs, and bridge logic.

Build-safety rule:

- The synced upstream `src/**` tree, including `src/**/meson.build`, is
  authoritative for the shared native build graph.
- `scripts/upstream-sync/upstream.sh sync --auto --write-lock` and hosted CI
  write the resolved upstream tree leaving out the repo-owned paths of
  `REPO_OWNED_RESTORE_PATHS`, so that list must never name `src/**` or other
  shared upstream-shaped root files such as `Makefile`, `meson.build`,
  `meson_options.txt`, `dep/`, `docs/code/meson.build`, `subprojects/`, or
  `tools/`: a path on it is one upstream never writes.
- `scripts/upstream-sync/upstream.sh verify-restore-boundary` is the focused
  guard for that contract, and `sync` runs the same check before it fetches or
  writes anything. It guards the list from both sides: no entry may re-own an
  upstream root surface, and every tracked root file must appear in it. The
  second half matters because a tracked root file left out of the list is
  written over with upstream's copy on the next sync, with no diff to review;
  upstream carries its own `AGENTS.md` and `CLAUDE.md`, so those two are the
  live case.
- Android-only native fixes belong under
  `android/app/src/main/cpp/r47zen` or in staging logic, not in tracked
  root `src/**` overrides.
- The app-module paths `r47_app_module_core_paths` in `scripts/lib/common.sh`
  lists, the places under `android/app/src/main/cpp` a copy of the core or of
  its staging metadata would take, hold no tracked file and must stay absent:
  `build_android.sh` fails when one is present before it stages and after its
  Gradle run, `--doctor` fails its row, and android-ci.yml's
  `Verify Android staging stays build-only` step checks again.

## Android build flow

1. `scripts/upstream-sync/upstream.sh sync --auto --write-lock` validates
  that the restore list stays off upstream-owned root surfaces and still covers
  every tracked root file, writes the resolved upstream core and the ignored
  upstream-owned root build inputs into the working tree, leaving the tracked
  Android-port files alone, removes the files upstream no longer holds, and,
  once the tree is complete, refreshes the local ignored `upstream.lock` with
  the commit used for that run.
2. `scripts/android/build_android.sh` runs `scripts/android/build_sim_assets.sh`, which
  reconfigures `build.sim` through Meson with Android-owned options and then
  builds `ninja sim` directly.
3. `scripts/android/stage_native_sources.sh` copies the synced core tree,
  `dep/decNumberICU`, generated outputs, `vcs.h` (the core commit, which the
  core's VERSION screen shows after `custom build`), `r47_backup_version.h` (the state
  file versions `restoreCalc()` takes, read from `saveRestoreBackup.c`) into
  `android/.staged-native/cpp`, then regenerates
  `STAGED-SOURCE-MANIFEST.txt`, `staged_native_sources.cmake`, and
  `STAGED-INPUTS.properties` there.
4. `android/app/build.gradle` invokes CMake at
   `android/app/src/main/cpp/CMakeLists.txt` and passes
   `-DR47_STAGED_CPP_DIR=<repo>/android/.staged-native/cpp`.
5. CMake regenerates the staged metadata when needed, selects `-DOS32BIT` or
  `-DOS64BIT` from `ANDROID_ABI`, has `scripts/android/build_gmp.sh` build GMP
  for the ABI with the library's compiler and flags, and builds the `r47zen`
  shared library from the build-only staged core, explicit decNumberICU
  sources, generated files, and Android bridge files without using recursive
  globs, linked with GMP's static archive.
6. Gradle adds the generated files below to every variant through
  `androidComponents`' `addGeneratedSourceDirectory`. Each task writes a
  directory of its own, so whatever reads a file depends on its task through
  that output, with no `preBuild` hook to carry the order. One task class,
  `GenerateAssets`, writes the six asset generators' files: copies of the files
  named and text the build computes.

  | task | writes | from |
  |---|---|---|
  | `copyGplLicense` | asset `COPYING` | the root `COPYING` |
  | `generateRuntimeFontAssets` | assets `fonts/` | the three fonts in `res/fonts`, hydrated from upstream |
  | `generateRepoNoticeAssets` | assets `repo-notices/`, with `NOTICE-INDEX.json` | `android/compliance/repo-notices/components.json` and the files it names |
  | `generateXlsxioLicense` | asset `LICENSE.txt` | `android/compliance/repo-notices/source-texts/xlsxio-mit.txt` |
  | `generateThirdPartySpdx` | asset `THIRD-PARTY.spdx.json` | the runtime modules and the verification metadata; see [CI and release workflow](ci-and-release-workflow.md#spdx-inventory) |
  | `generateSourceManifest` | asset `SOURCE` | the Android, upstream, and xlsxio repositories and commits |
  | `generate<Variant>LibraryLicenseAssets` | assets `library-licenses/` | the OSS licenses plugin's output for the variant |
  | `generateUpstreamGlyphNames` | Kotlin `UpstreamGlyphNames.kt` | the glyph defines in upstream's `src/c47/fonts.h` |
  | `stageProgramFixtureAssets` | device-test assets `program-fixtures/` | upstream's `PROGRAMS` fixtures |
7. Gradle packages the debug APK as
  `android/app/build/outputs/apk/debug/app-debug.apk`.
8. When the caller requests packaging verification, the repo-owned helper
  `scripts/android/collect_packaging_evidence.sh` copies that APK to the
  published Android debug artifact name
  `r47zen-<upstream short>-<android short>-debug.apk` and writes ABI,
  zipalign, ELF `LOAD` segment, SHA256, and provenance evidence beside it. The
  expected ABI list comes from `R47_VERIFY_PACKAGING_ABIS` when set, else a
  non-empty `-Pr47.abiFilters=...` override forwarded through `R47_GRADLE_ARGS`,
  else `R47_DEFAULT_ANDROID_ABI_FILTERS`, the list Gradle builds when the override
  is empty; with that key missing or empty the build stops, as Gradle does.
  `resolve_packaging_expected_abis` in `scripts/lib/android_abis.sh` owns the
  rule, and `scripts/android/run_packaging_abis_contract.sh` holds it. On the debug APK the collector then
  fails its manifest check, since debug carries the instrumentation host and
  `gwpAsanMode`; the dev channel's APK passes it.

## Local Start-To-End Pipeline

Use this order for the local maintainer flow the repo expects from a clean
shell:

1. Run `./scripts/android/build_android.sh --doctor` to confirm the JDK, SDK,
   NDK, CMake, and the host tools and libraries upstream's Meson needs; on
   Debian or Ubuntu, `bash scripts/android/install_linux_build_deps.sh`
   installs the host packages it names.
2. Run `./scripts/upstream-sync/upstream.sh sync --latest --write-lock` to
  hydrate the authoritative upstream core at upstream HEAD,
   the upstream-shaped root build inputs, and the canonical calculator font
   tree.
3. If `xlsxio_xlsx2csv` is not installed system-wide, export the cached pinned
   helper before the simulator lane:

   ```bash
   export PATH="$HOME/.cache/r47/xlsxio/$(sed -n 's/^R47_DEFAULT_XLSXIO_COMMIT=//p' android/r47-defaults.properties)/bin:$PATH"
   ```

4. Run `make test` for the root simulator and native suite. It runs upstream's
   `clean` first, which removes `build.sim` and the generated sources;
   `make repeattest` runs the same suite on the build already there. Each test
   process writes its outputs (`backupTest.cfg` and `c47*Test.*` files, plus
   plot bitmaps and `*.REGS.TSV` tables for some suites) into a folder of its
   own under `build.sim/src/testSuite/parallel`; `make test N=1` runs the whole
   list in one process, which writes them into the repository root. They are
   upstream's test artifacts, git-ignored, safe to delete, and recreated by the
   next run.
5. Run `./scripts/android/build_android.sh` for the full Android lane. That regenerates
   `build.sim`, refreshes `android/.staged-native/cpp`, writes
  `android/local.properties`, and assembles the APK through `./gradlew`: debug,
  or release, with its bundle, when `R47_RELEASE_CHANNEL` is set.
6. Run the Android JVM and instrumentation-assembly lane from `android/` with
  `./gradlew`:

   ```bash
   cd android
   ./gradlew --max-workers 8 \
     :app:testDebugUnitTest :app:assembleDebugAndroidTest
   ```

   Host `gradle` is not a supported fallback. If `./gradlew` or
   `android/gradle/wrapper/` is missing, restore the tracked wrapper files.

7. Check `adb devices`. Only run `:app:connectedDebugAndroidTest` when at least
   one device or emulator is attached, with
   `-Pr47.includeProgramLoadTestBridge=true`. If the emulator is `x86_64`, add
   `-Pr47.abiFilters=arm64-v8a,x86_64`.
8. When the task needs runtime proof on a real 16 KB target, run the focused
  connected-device lane:

  ```bash
  bash ./scripts/android/run_16kb_runtime_smoke.sh
  ```

  The script fails unless the target reports `16384`-byte pages, then runs the
  explicit activity-recreation lifecycle probe.

Practical note:

- `./scripts/android/build_android.sh --doctor` finds the pinned xlsxio a full build installed, but
  `make test` still needs `xlsxio_xlsx2csv` on `PATH` unless it is installed
  system-wide.

## CI lane

The GitHub Actions workflow at `.github/workflows/android-ci.yml` keeps the same
ownership model as the local build. `ci-and-release-workflow.md` owns the full
lane split, per-job descriptions, artifact names, and release gating; this
section records only the build-layout details that live here.

- Each consuming job recreates its own `Load shared Android defaults` step,
  which runs `scripts/android/project_defaults.sh`: every key of
  `android/r47-defaults.properties` becomes an output named by the key without
  `R47_DEFAULT_`, lowercased, so `R47_DEFAULT_ANDROID_NDK_VERSION` is read as
  `steps.defaults.outputs.android_ndk_version` and a new key needs no workflow
  edit. `test_defaults_file_contract.py` fails a step that copies a key by hand
  and a read of an output nothing writes. Step outputs stay local to the
  current job unless they are promoted through `jobs.<job_id>.outputs` and
  consumed via `needs.<job_id>.outputs.*`.
- The Windows simulator lane keeps any bootstrap step that runs before
  `msys2/setup-msys2` on an explicit host shell, then uses the job-level
  `msys2 {0}` default only after MSYS2 is installed.

The CI lane verifies packaged ABIs and 16 KB alignment. Runtime execution on a
16 KB target runs `scripts/android/run_16kb_runtime_smoke.sh`: every android-ci
run that publishes, and a dispatch with `sixteen_kb_smoke`, run it on the `x86_64`
`google_apis_ps16k` image at `R47_DEFAULT_ANDROID_16KB_TEST_API_LEVEL`, and a
maintainer can run it on a connected 16 KB device. This is not a store-release lane.

Store-release signing lives in the separate protected workflow
`.github/workflows/android-release.yml`, which is manual-dispatch only. Its
build job holds no signing input; `sign-production-release`, the one job bound
to the `production-release` environment, signs the unsigned outputs with
`scripts/android/sign_android_artifacts.sh`. See the signing isolation section
of `ci-and-release-workflow.md`.

## Release and packaging policy

This section keeps the build-configuration policy that lives with the build
layout. See `ci-and-release-workflow.md` for the CI lane split, the signed
dev-prerelease publication, the protected production release workflow, artifact
names, and release gating.

- The Android app keeps the default checked-in lane debug-first. Release work is
  opt-in and remains a maintainer lane.
- `android/app/build.gradle` defines release signing from
  `r47.releaseStoreFile`, `r47.releaseStorePassword`, `r47.releaseKeyAlias`,
  and `r47.releaseKeyPassword`. Supplying only some of those values is a hard
  configuration error. The shipped bytes never take this path: both CI lanes
  build unsigned and sign outside Gradle. In CI only `verify-production-release`
  supplies them, with a throwaway keystore, for its test installs.
- Release builds default `minifyEnabled` and `shrinkResources` to `true` and
  request `ndk.debugSymbolLevel "FULL"`.
- `android/app/src/main/baseline-prof.txt` is the app's baseline profile: two
  wildcard rules over its own package, so ART compiles the app's code ahead of
  time from the first launch, on a phone that installed the APK outside Play
  too, through ProfileInstaller. AGP expands the rules and follows R8's renames
  into the APK's and the bundle's `baseline.prof`, beside the rules the
  libraries ship. It is written by hand, not generated: a generator needs a
  device to run the app on, and the whole package is small enough to compile
  whole. `test_art_profile_contract.py` holds the file to the package, and
  `build_android.sh` runs `scripts/android/check_art_profile.py` after every
  release build, which fails unless the compiled profile holds rules for the
  app's classes and ProfileInstaller ships.
- `bundleRelease` is the canonical AAB command. `assembleRelease` remains
  available when an APK is required for local inspection or GitHub distribution.
- `scripts/android/collect_packaging_evidence.sh` is the canonical provenance
  collector for both CI and local packaging checks. For debug it verifies ABI
  contents, zip alignment, and ELF `LOAD` segment alignment. For release it also
  accepts a bundle, mapping file, and native-symbol archive so provenance can
  travel with the output.

## When to rebuild from the top

Use `./scripts/android/build_android.sh` after any of the following:

- a sync from upstream
- changes under `src/c47`
- changes under `dep/decNumberICU`
- changes that affect generated files
- changes to `scripts/android/stage_native_sources.sh`
- changes to `android/app/src/main/cpp/CMakeLists.txt`
- changes that alter Android packaging or the JNI bridge surface

## Practical maintenance rules

- Treat the debug APK as a derived artifact, not as the source of truth.
- Keep `android/settings.gradle`, `android/gradle/libs.versions.toml`, and the
  app module in sync when dependency ownership changes.
- Keep `README.md`, `android/r47-defaults.properties`,
  `android/gradle/libs.versions.toml`, and CI defaults aligned when toolchain
  versions or package identity change.
- If a change affects both the canonical root tree and the staged Android tree,
  change the canonical owner first and restage the build-only Android tree.
- Keep the Android artifact identity and the upstream-only simulator package
  identity aligned across workflow code, release notes, and docs.
- A Kotlin warning fails the compile in every source set:
  `android/app/build.gradle` sets `allWarningsAsErrors` on each Kotlin compile
  task, with the return-value checker in check mode, so a discarded result of a
  function its library marks must-use, a `trim()` whose result is dropped,
  fails too; full mode, which would also mark this app's own status-returning
  side-effect calls, is not on. The JVM tests, the one source set with kotest on its classpath, opt
  in to kotest's experimental property API there, once.
- `knownR47Properties` in `android/app/build.gradle` lists every `r47.*` Gradle
  property the build reads. Configuration fails on a passed name the list
  lacks, so a mistyped `-Pr47.*` is refused instead of ignored, and on a
  boolean that is not exactly `true` or `false`; every read goes through
  `readOptionalProperty` or `readBooleanProperty`, which refuse a name the
  list lacks. `run_gradle_properties_contract.sh` holds the list to the reads
  and to every `-Pr47.*` a tracked script or workflow passes, offline. A knob
  nothing passes and no page names is deleted, not kept for a maybe.
- A helper two scripts need lives in `scripts/lib`, and no script outside it
  defines a function of the same name: `run_common_lib_contract.sh` fails on a
  copy. `scripts/lib/common.sh`'s `r47_fetch_upstream_commit` is the one way a
  script makes an upstream commit local: it owns the `r47-c43-upstream` remote's
  name, points it at the URL it is given, and fetches only a commit not already
  present, since every CI lane syncs first and a fetch per build ran the
  upstream host into its rate limit (HTTP 429). `r47_android_sdk_root` is the
  one way a script finds the Android SDK: `ANDROID_HOME` or `ANDROID_SDK_ROOT`
  as set, refused when both are set and differ, so a script and Gradle cannot
  each use another SDK; with neither, `sdk.dir` in `android/local.properties`,
  then `~/.android/sdk` and `~/Android/Sdk`, the first that holds an SDK
  directory. A script's `--android-sdk-root` wins. `r47_staged_cpp_dir` is the
  staged tree's one path, the `R47_ANDROID_STAGED_CPP_DIR` Gradle exports or
  `android/.staged-native/cpp`, and `r47_font_asset_files` the font inputs every
  script checks in `res/fonts`; `build.gradle`'s `runtimeFontAssetNames` is held
  to its fonts. `r47_compile_objects` compiles a list of sources one object each,
  a compiler per processor, since one compiler given every source takes them one
  after another; the workload, graph, clipboard, and bridge harnesses build the
  core through it.
