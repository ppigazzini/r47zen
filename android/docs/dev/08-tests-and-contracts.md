# Tests And Contracts

This page maps the maintainer verification surfaces, the contracts they lock,
and the smallest rerun lane that should move with each kind of change.

Read `01-build-and-source-layout.md` first. This page assumes the build,
ownership, and CI lane split are already clear.

Read this page when a task changes geometry, keypad snapshots, JNI seams,
storage flow, READP program loading, runtime cadence, or CI verification.

## Verification Flow

```mermaid
flowchart TD
    A[Contract or behavior changes]
    B{Changed surface}
    C[Python geometry and visual-policy contracts]
    D[JVM contract and parity tests]
    E[Instrumentation seams and runtime execution]
    F[Host workload regression and thread harnesses]
    G[Full Android build and CI lanes]

    A --> B
    B -->|geometry, label, visual policy| C
    B -->|decoder, renderer, keypad, runtime, keyboard| D
    B -->|READP, SAF, graph redraw, device runtime| E
    B -->|pause, wait, progress, calculator thread, DMCP HAL| F
    C --> G
    D --> G
    E --> G
    F --> G
```

## Contract Inventory

| Contract surface | Source of truth | Focused verification surfaces | First rerun lane |
| --- | --- | --- | --- |
| shell geometry, top-right menu bounds, and LCD frame | `scripts/r47_contracts/derive_shell_geometry.py`, `R47Geometry.kt` | `scripts/r47_contracts/test_shell_geometry_contract.py`, `ReplicaOverlayGoldenTest.kt`, `MainShellThemeTest.kt` | grouped `scripts/r47_contracts` validation lane, then `:app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayGoldenTest --tests io.github.ppigazzini.r47zen.MainShellThemeTest` |
| key-label and visual policy constants | `scripts/r47_contracts/derive_key_label_geometry.py`, `scripts/r47_contracts/derive_key_visual_policy.py`, `scripts/r47_contracts/data/r47zen_ui_contract.json`, `KeyRenderSpec.kt`, `KeyRenderPainter.kt`, `MainKeyFrame.kt`, `MainKeySpecBuilder.kt`, `CalculatorKeyView.kt`, `CalculatorSoftkeyPainter.kt` | `scripts/r47_contracts/test_key_label_geometry_contract.py`, `scripts/r47_contracts/test_key_visual_policy_contract.py`, `CalculatorKeyViewRenderSpecTest.kt`, `CalculatorSoftkeyPainterCanvasTest.kt` | grouped `scripts/r47_contracts` validation lane, then focused JVM render-spec tests when the Kotlin builder or shared painter stage moved |
| keypad font policy and C47 font coverage | `scripts/r47_contracts/data/r47_key_font_policy_contract.json`, `scripts/r47_contracts/derive_key_font_policy.py`, `KeypadFonts.kt`, `ReplicaKeypadLayout.kt`, `CalculatorKeyView.kt`, `MainKeyTextMeasure.kt`, `CalculatorSoftkeyPainter.kt`, `KeyRenderPainter.kt`, `C47TextRenderer.kt` | `scripts/r47_contracts/test_key_font_policy_contract.py`, `CalculatorKeyViewFontSelectionTest.kt`, `C47TextRendererTest.kt` | grouped `scripts/r47_contracts` validation lane, then `:app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.CalculatorKeyViewFontSelectionTest --tests io.github.ppigazzini.r47zen.C47TextRendererTest` |
| key labels drawn from the font's pixels (the Keypad Layout setting Smooth Labels) | `ScaledPixelText.kt`, `PixelLabelScaler.kt`, `TriangulationMagnifier.kt`, `DesignPixelGuards.kt`, `AreaReducer.kt`, `KeyRenderPainter.kt`, `KeypadFonts.kt`, `ReplicaOverlayController.kt`, `MainActivityPreferenceController.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `scripts/r47_contracts/derive_key_font_policy.py` | `PixelLabelScalerTest.kt`, `PixelLabelLawsTest.kt`, `ScaledPixelTextTest.kt`, `ScaledPixelFontTest.kt`, `SmoothLabelsKeypadTest.kt`, `MenuLabelMarkerTest.kt`, `CalculatorKeyViewFontSelectionTest.kt`, `ReplicaOverlayControllerLabelModeTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `scripts/r47_contracts/test_key_font_policy_contract.py` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.PixelLabelScalerTest --tests io.github.ppigazzini.r47zen.PixelLabelLawsTest --tests io.github.ppigazzini.r47zen.ScaledPixelTextTest --tests io.github.ppigazzini.r47zen.ScaledPixelFontTest --tests io.github.ppigazzini.r47zen.SmoothLabelsKeypadTest --tests io.github.ppigazzini.r47zen.MenuLabelMarkerTest --tests io.github.ppigazzini.r47zen.CalculatorKeyViewFontSelectionTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayControllerLabelModeTest`, then the grouped `scripts/r47_contracts` lane |
| top-label lane solve and alpha-case label export | `TopLabelLaneLayout.kt`, staged `assign.c` and `items.c`, `keypad_scene.c`, `ReplicaKeypadLayout.kt`, `CalculatorKeyView.kt`, `MainKeySpecBuilder.kt` | `TopLabelLaneLayoutTest.kt`, `TopLabelLaneLayoutPropertyTest.kt`, `KeypadTopLabelLayoutTest.kt`, `scripts/r47_contracts/test_alpha_case_export_contract.py` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.TopLabelLaneLayoutTest --tests io.github.ppigazzini.r47zen.TopLabelLaneLayoutPropertyTest --tests io.github.ppigazzini.r47zen.KeypadTopLabelLayoutTest`, then the grouped contract scripts for the alpha-case export |
| `assign.c` layout tables, `items.c` display vocabulary, shared keyboard-layout JSON, and Android local override boundary | `scripts/r47_contracts/derive_keyboard_layout_contract.py`, `scripts/r47_contracts/data/r47_keyboard_layout_contract.json`, root `src/c47/assign.c`, root `src/c47/items.c`, and `keypad_scene.c` | `scripts/r47_contracts/test_keyboard_layout_contract.py`, `KeyboardLayoutContractRenderTest.kt` | grouped `scripts/r47_contracts` validation lane, then `:app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.KeyboardLayoutContractRenderTest` when Android-local label export, render parity, or the shared contract payload moved |
| overlay geometry replay for unchanged keypad scenes | `MainActivity.kt`, `ReplicaOverlayController.kt`, `ReplicaOverlay.kt`, `ReplicaKeypadLayout.kt` | `MainKeySnapshotRenderTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| keypad scene export manifest and decoder | `KeypadSnapshot`, exported keypad fixtures, `keypad_scene.c` | `KeypadFixtureContractTest.kt`, `KeypadSnapshotDecoderTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| softkeys against what upstream's softkey code draws | the staged `softmenus.c`, `keypad_scene.c`, `softkey_capture.c` | `scripts/android/run_softkey_parity_contract.sh`, which fails on its enforced classes only and counts the rest | the script after a full build, or `host-workload-regressions` in `linux-ci.yml` |
| main-key labels against what upstream's GTK caption code shows | `keypad_scene.c`, upstream's `src/c47-gtk/gtkGui.c` | `scripts/android/run_main_key_parity_contract.sh`, which fails on a difference no class explains and counts the rest | the script after a full build, or `host-workload-regressions` in `linux-ci.yml` |
| the softkey capture: what it records of upstream's softkey draw, and which fills take a key out of it | `softkey_capture.c`, `softkey_capture_redirect.h`, `hal/lcd.c`, the staged `softmenus.c` | `scripts/android/run_softkey_capture_contract.sh` on synthetic draws, the capture classes of `run_softkey_parity_contract.sh` on upstream's own, and the fill reports in `run_keypad_generation_contract.sh` | the first script after a full build, then the parity lane; `host-workload-regressions` in `linux-ci.yml` runs all three |
| exported keypad fixtures against the core of today | `android/app/src/test/resources/keypad-fixtures/`, the staged core, `keypad_scene.c` | `scripts/keypad-fixtures/report_keypad_fixture_drift.sh`, which compares through `report_keypad_fixture_drift.py`: it lists what drifted, up to 12 changes a scene, and fails on a failed export, a scene it cannot read, or drift with no upstream move, which it can tell apart only until upstream next moves after a re-export | the `android-ci.yml` build job, which marks the step and not the job, or the script after a full build; on drift, re-export with `export_upstream_keypad_fixtures.sh`, re-derive the keyboard-layout and font-policy goldens, which read the fixtures, once each move is root-caused, and run `:app:testDebugUnitTest`, which runs `KeypadTopLabelLayoutTest.kt` on the new scenes |
| rendered keypad and softkey semantics | `ReplicaKeypadLayout.kt`, `CalculatorKeyView.kt`, `CalculatorSoftkeyPainter.kt`, `SoftkeyMarks.kt`, `KeyRenderSpec.kt`, `ReplicaOverlayController.kt`, `KeypadLabelModes.kt`, `KeypadFonts.kt` | `CalculatorKeyViewRenderSpecTest.kt`, `CalculatorKeyViewFontSelectionTest.kt`, `ExportedKeypadFixtureRenderTest.kt`, `CalculatorSoftkeyPainterContractTest.kt`, `CalculatorSoftkeyPainterCanvasTest.kt`, `SoftkeyLabelCorpusTest.kt`, `SoftkeyTextContrastTest.kt`, `ReplicaOverlayGoldenTest.kt`, `ReplicaOverlayControllerLabelModeTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| the main screen against Google's accessibility checks, in every label mode | `ReplicaKeypadLayout.kt`, `CalculatorKeyView.kt`, `ReplicaOverlay.kt`, `KeySpeech.kt`, `MainActivity.kt`, `KeypadLabelModes.kt` | `AccessibilityChecksInstrumentedTest.kt` | the `android-tests` job of `android-ci.yml`, or `scripts/android/run_connected_android_tests.sh` on an emulator |
| physical keyboard: Android events to X11 keysyms, GTK's handler on the calculator thread, and first-key shell focus routing | `PhysicalKeyboardInput.kt`, `PhysicalKeyboardInputController.kt`, `pc_keyboard.c`, `hal/keys.c`, `ReplicaOverlay.kt` | `PcKeysTest.kt`, `test_physical_keyboard_contract.py`, the PC cases of `calculator_thread_harness.c`, `ReplicaOverlayVisualPolicyTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.PcKeysTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayVisualPolicyTest`; `bash ./scripts/r47_contracts/run_contract_suite.sh`; `bash ./scripts/workload-regressions/build_calculator_thread_harness.sh` |
| calculator thread, key buffer, service queue, and display loop | `CalculatorEngine.kt`, `NativeDisplayRefreshLoop.kt`, `NativeKeypadSnapshotStore.kt`, `jni_lifecycle.c`, `jni_display.c`, `hal/keys.c`, `host_services.c`, `keypad_scene.c` | `build_calculator_thread_harness.sh`, `scripts/workload-regressions/build_bridge_tsan_harness.sh`, `NativeDisplayRefreshLoopTest.kt`, `NativeKeypadSnapshotStoreTest.kt`, `GraphRedrawInstrumentedTest.kt`, `KeypadTouchInstrumentedTest.kt`, `run_workload_regressions.sh` | the two harnesses first, then the focused JVM tests, then the host workload lane when long runs moved |
| what `hal/keys.c` assumes about who sleeps (upstream's `sys_sleep` callers against `calculatorAtRest`) | `hal/keys.c`, upstream `src/c47/c47.c` and `src/c47/programming/input.c` | `run_upstream_hal_contract.sh` | `bash ./scripts/android/run_upstream_hal_contract.sh "$PWD/src"` after an upstream sync |
| developer performance HUD preference, configurable sample-window slider, snapshot transport, and shell visibility | `DeveloperPerformanceSnapshot.kt`, `NativeDisplayRefreshLoop.kt`, `MainActivityPreferenceController.kt`, `MainActivity.kt`, `ReplicaOverlay.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/strings.xml` | `NativeDisplayRefreshLoopTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `ReplicaOverlayGoldenTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.NativeDisplayRefreshLoopTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayGoldenTest` |
| graph LCD touch gate (proven `CM_GRAPH` path with `-MNU_PLOT_FUNC` and `-MNU_GRAPHS`), multi-touch pointer continuity, post-start continuation deadband for stationary-finger jitter, bounded queued-pan backlog capping (`<= 4.0f` normalized backlog per axis), bounded per-apply pan splitting (`<= 1.0f` normalized per native apply), widened pinch queue clamp (`0.4f..2.5f`), native oversized-input rejection, transactional finite graph-bounds commit checks (`+/-1.0e38f`), restore-time graph-bounds sanitization after `restoreCalc()`, and LCD graph-touch settings copy | `ReplicaOverlay.kt`, `MainActivityPreferenceController.kt`, `MainActivity.kt`, `GraphGestureAccumulator.kt`, `android/app/src/main/cpp/r47zen/jni_input.c`, `android/app/src/main/cpp/r47zen/jni_lifecycle.c`, `android/app/src/main/cpp/r47zen/jni_program_load_test.c`, `android/app/src/main/res/values/strings.xml` | `GraphGestureAccumulatorTest.kt`, `ReplicaOverlayGoldenTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `GraphTouchStressInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.GraphGestureAccumulatorTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayGoldenTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest && ./gradlew :app:assembleDebugAndroidTest :app:connectedDebugAndroidTest --tests io.github.ppigazzini.r47zen.GraphTouchStressInstrumentedTest` |
| stop delivery during long-running execution: `R/S` and `EXIT` on the FIFO, and what upstream's polls do with them | `hal/keys.c`, upstream `exitKeyWaiting` in `src/c47/c47Extensions/addons.c`, `runProgram` in `src/c47/programming/lblGtoXeq.c`, `fnPause` in `src/c47/programming/input.c`, `ProgramLoadTestBridge.kt`, `jni_program_load_test.c` | `calculator_thread_harness.c`, `scripts/workload-regressions/run_workload_regressions.sh`, `ProgramFixtureInstrumentedTest.kt`, `DisplayLifecycleInstrumentedTest.kt` | the calculator thread harness first, then the host workload lane, then `:app:assembleDebugAndroidTest` plus `:app:connectedDebugAndroidTest` |
| settings lifecycle and activity recreation LCD preservation | `MainActivity.kt`, `CalculatorEngine.kt`, `jni_upcalls.c`, `jni_lifecycle.c`, `ProgramLoadTestBridge.kt` | `DisplayLifecycleInstrumentedTest.kt`, `scripts/android/run_16kb_runtime_smoke.sh`; on the host, the save, OFF, parking, and stop cases of `calculator_thread_harness.c`; on the JVM, `NativeFileRequestGateTest.kt` and `FactoryResetControllerTest.kt` | the calculator thread harness and `:app:testDebugUnitTest` first, then `:app:assembleDebugAndroidTest` plus `:app:connectedDebugAndroidTest`, or `bash ./scripts/android/run_16kb_runtime_smoke.sh` when 16 KB runtime proof matters |
| settings behavior copy, main-shell menu copy, follow-up copy-popup parity, developer performance HUD copy, fixed dark shell and popup theme invariants, the explicit checked settings-switch orange-track and blue-thumb tint mapping, adaptive settings host layout, and dependent keypress haptic default-toggle plus custom-duration copy | `SettingsActivity.kt`, `SettingsSwitchPreference.kt`, `MainActivity.kt`, `DisplayActionController.kt`, `android/app/src/main/cpp/r47zen/jni_clipboard.c`, `android/app/src/main/cpp/r47zen/hal/gui.c`, `android/app/src/main/res/layout/settings_activity.xml`, `android/app/src/main/res/layout-w600dp/settings_activity.xml`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/strings.xml`, `AndroidManifest.xml`, `android/app/src/main/res/values/themes.xml` | `DisplayActionControllerTest.kt`, `SettingsActivityThemeTest.kt`, `SettingsPreferenceSummaryTest.kt`, `SettingsLinkTest.kt`, `MainShellThemeTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.DisplayActionControllerTest --tests io.github.ppigazzini.r47zen.SettingsActivityThemeTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest --tests io.github.ppigazzini.r47zen.SettingsLinkTest --tests io.github.ppigazzini.r47zen.MainShellThemeTest` |
| Paste Number: clip text to tokens, the one service request, every refusal, tokens to stack values against the live core, and a paste across a computation | `PasteNumber.kt`, `DisplayActionController.kt`, `android/app/src/main/cpp/r47zen/jni_input.c`, `host_services.c` | `PasteNumberTest.kt`, `DisplayActionControllerTest.kt`, `CalculatorAnswersTest.kt`, `scripts/workload-regressions/clipboard_overflow_harness.c`, `calculator_thread_harness.c`, `ClipboardRoundTripInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.PasteNumberTest --tests io.github.ppigazzini.r47zen.DisplayActionControllerTest`; `bash ./scripts/workload-regressions/build_clipboard_overflow_harness.sh` |
| keypad haptic gate, Android-default toggle versus custom `0..100 ms` override, and press-only keypad cadence | `HapticFeedbackController.kt`, `ReplicaKeypadLayout.kt`, `MainActivity.kt`, `SettingsActivity.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/strings.xml`, `AndroidManifest.xml` | `HapticFeedbackControllerTest.kt`, `ReplicaKeypadLayoutHapticsTest.kt`, `SettingsPreferenceSummaryTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.HapticFeedbackControllerTest --tests io.github.ppigazzini.r47zen.ReplicaKeypadLayoutHapticsTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest` |
| beeper volume normalization and audio settings dispatch | `MainActivityPreferenceController.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `MainActivity.kt` | `MainActivityPreferenceControllerTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest` |
| LCD display theme normalization, inverse polarity, palette contrast, palette ownership, and the LCD raster | `LcdThemePolicy.kt`, `PackedLcdRaster.kt`, `ReplicaOverlay.kt`, `MainActivityPreferenceController.kt`, `MainActivity.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/arrays.xml`, `android/app/src/main/res/values/strings.xml` | `LcdThemePolicyTest.kt`, `PackedLcdRasterTest.kt`, `ReplicaOverlayLcdOrderTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `scripts/r47_contracts/test_lcd_palette_owner_contract.py` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.LcdThemePolicyTest --tests io.github.ppigazzini.r47zen.PackedLcdRasterTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayLcdOrderTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest`, then the grouped `scripts/r47_contracts` lane |
| system-bar and cutout insets on every screen, fixed shell-menu copy, orange-blue touch-target placement, copy-popup shape, first-touch discovery-hint dismissal, and any retained discovery-hint surfaces | `MainActivity.kt`, `DisplayActionController.kt`, `WindowModeController.kt`, `SystemBarInsets.kt`, `ReplicaOverlay.kt`, `android/app/src/main/res/values/strings.xml`, `android/app/src/main/res/values/themes.xml` | `DisplayActionControllerTest.kt`, `MainShellThemeTest.kt`, `ReplicaOverlayVisualPolicyTest.kt`, `SystemBarInsetsTest.kt`, `WindowModeControllerTest.kt`, `SystemBarInsetsInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.DisplayActionControllerTest --tests io.github.ppigazzini.r47zen.MainShellThemeTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayVisualPolicyTest --tests io.github.ppigazzini.r47zen.SystemBarInsetsTest --tests io.github.ppigazzini.r47zen.WindowModeControllerTest`, then the `SystemBarInsetsInstrumentedTest` connected selection |
| SAF picker, where each picker starts, document transfer, the copy of the core's prints, work-directory tree persistence, and the saved manual's grant | `StorageAccessCoordinator.kt`, `DocumentTransfer.kt`, `DataFolderMirror.kt`, `ProviderLookup.kt`, `NativeFileRequestGate.kt`, `SettingsActivity.kt`, `WorkDirectory.kt`, `SavedManual.kt`, `FactoryResetController.kt`, `jni_storage.c`, `hal/io.c` | `StorageAccessCoordinatorTest.kt`, `PickerStartTest.kt`, `DocumentTransferTest.kt`, `NamedDocumentOpenerTest.kt`, `DataFolderMirrorTest.kt`, `NativeFileRequestGateTest.kt`, `SettingsWorkDirectoryTest.kt`, `WorkDirectoryTest.kt`, `WorkDirectoryProviderTest.kt`, `SavedManualTest.kt`, `FactoryResetControllerTest.kt`, `StorageAccessCoordinatorInstrumentedTest.kt`, `DocumentLoopInstrumentedTest.kt`, `scripts/android/run_hal_io_contract.sh` | JVM tests first, then `:app:assembleDebugAndroidTest` and instrumentation when the Android-only seam moved |
| program load and run through Android READP | `android/app/build.gradle` `stageProgramFixtureAssets` (androidTest assets only), `ProgramLoadTestBridge.kt`, `jni_program_load_test.c`, staged `PROGRAMS` fixtures | `ProgramFixtureInstrumentedTest.kt`, `FactorsInstrumentedTest.kt` | `:app:compileReleaseAndroidTestKotlin` first for harness edits, then the grouped `ProgramFixtureInstrumentation` connected selection through `scripts/android/run_connected_android_tests.sh` |
| pause, wait, and progress under the DMCP HAL in `PC_BUILD` mode, plus per-fixture numeric program results | `hal/keys.c`, staged core, workload harness, imported `.p47` fixtures | `scripts/workload-regressions/run_workload_regressions.sh`, `host_workload_regression.c` (liveness for every fixture plus an X-register oracle: `NQueens.p47` seeded with `N = 8` must return the independently verified valid 8-queens solution) | the `host-workload-regressions` lane in `linux-ci.yml` (no emulator), then `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --run-sim-tests --collect-host-pgo` when the collector-driven CI contract moved |
| Android HAL compatibility with upstream `PC_BUILD` helper exports | `android/app/src/main/cpp/r47zen/hal/io.c`, `android/app/src/main/cpp/r47zen/hal/lcd.c`, staged core headers under `src/c47/hal/` | `:app:buildCMakeRelWithDebInfo`, `:app:externalNativeBuildRelease`, and latest-upstream scratch reproduction after `upstream.sh sync --latest` plus `hydrate_submodules.sh` when the staged core moved. A signature change fails the build, but a changed *meaning* behind an unchanged signature does not: `scripts/android/run_keypad_generation_contract.sh` is the behavioral half for `hal/lcd.c`, and locks the `bitblt24` blit semantics documented in `src/c47/hal/lcd.h`; `scripts/android/run_hal_io_contract.sh` locks the write-failure report and the `SNAP` offer of `hal/io.c`, and `clipboard_overflow_harness.c` holds `fnSNAP` to what the offer reads | rerun the narrow native Gradle build first, then `run_keypad_generation_contract.sh` and `run_hal_io_contract.sh`, then the latest-upstream Android build lane when new upstream HAL symbols appear |
| upstream's own cases as the app builds the core: mini-gmp, the GMP names, R47, and the release's compiler and flags | `r47zen/gmp_names.h`, the staged mini-gmp, the release's `compile_commands.json`, upstream's `src/testSuite` | `scripts/workload-regressions/run_upstream_suite_android_config.sh` ([below](#upstream-suite-on-the-apps-configuration)) | an `R47_RELEASE_CHANNEL=dev` build, then that script; the `android-ci.yml` build job runs it, and builds it for arm64 for `upstream-suite-arm64` to run |
| upstream sync restore boundary | `scripts/upstream-sync/upstream.sh` | `scripts/upstream-sync/upstream.sh verify-restore-boundary` | `bash ./scripts/upstream-sync/upstream.sh verify-restore-boundary` |
| which upstream bytes the derived goldens came from | `scripts/r47_contracts/data/upstream_provenance.json`, `scripts/r47_contracts/upstream_provenance.py`, the `UPSTREAM_R47_*_PATH` constants in `scripts/r47_contracts/_repo_paths.py` | `scripts/r47_contracts/test_upstream_provenance_contract.py` | grouped `scripts/r47_contracts` validation lane; coverage fails there, drift only reports |

`Theme.R47` and `Theme.R47.PopupMenu` are intentional fixed-dark contracts.
If a future change makes the shell or popup menus follow the device light or
dark setting again, treat that as a regression and restore
`SettingsActivityThemeTest.kt` and `MainShellThemeTest.kt` before merging.

## Python Contract Suite

The canonical R47 contract suite lives under `scripts/r47_contracts/`.
The maintained entry point is
`bash ./scripts/r47_contracts/run_contract_suite.sh`.
That runner uses the repo-managed Python environment through
`uv run --locked --group dev ...` so `ruff`, `ty`, and the `fontTools`-backed font
derivation scripts all use the same maintained dependency set. The `dev` group
includes the `test` group, which holds `pytest` and `hypothesis` for the
property tests.
The `python-contracts` job in `android-ci.yml` calls that runner, so the
keyboard-layout audit stays in the standard execution lane.
`pyproject.toml` owns the `ruff` rule set (`select = ["ALL"]` plus a short
documented `ignore`, and `S101` excused for the test files, which assert, as
pytest expects), and the runner passes no `--select`: a CLI selector
overrides the configured `select` and discards the configured `ignore` with it,
so an ignored rule would come back only in that lane. Keeping the selector in
one file also means a `ruff` bump lands the same new rules in the hook and the
suite at once. The runner also runs `ruff format --check`, so a file committed
without the hooks still fails unformatted, and `ty` with the rules
`pyproject.toml`'s `[tool.ty.rules]` raises to errors beyond its defaults. The
suite's `ruff` and `ty` read every Python file under `scripts/`, not only the
contracts: Python a shell script needs, such as the
sync's tree writer, lives in a `.py` file the script runs with `python3 -I`,
and is checked there.
`run_embedded_python_contract.sh` keeps it there: no script, workflow, or
composite action runs a Python program from a heredoc, a pipe, or a multi-line
`-c` string; a one-line `-c`, one field read, is a command and stays.
If a one-off maintainer check needs an untracked package, prefer
`uv run --with <packages list> ...` instead of mutating `pyproject.toml`.
Only pin the dependency in `pyproject.toml` when the package becomes part of a
maintained repo lane such as a checked-in contract, repeatable local workflow,
or CI-owned verification surface.
It keeps two canonical checked-in source files:
`scripts/r47_contracts/data/r47_physical_geometry.json` for measured
physical-R47 geometry and
`scripts/r47_contracts/data/r47zen_ui_contract.json` for the implemented
Android logical canvas, chrome, key-surface, label layout, and solver policy.
The font pass adds a third checked-in contract document,
`scripts/r47_contracts/data/r47_key_font_policy_contract.json`, for the shipped
C47 font asset names, lane fallback policy, runtime cmap expectations, and the
live keypad-label coverage corpus that backs the standard-first keypad rule.
Each `font_fallback_policy` array is ordered by runtime preference, not
alphabetically.
The same JSON keeps `numeric` in `font_assets` and lane `font_coverage` as a
measured font alias for coverage evidence, but `numeric` is not part of the
runtime fallback arrays.
`run_contract_suite.sh` runs the suite with pytest, which runs every
`scripts/r47_contracts/test_*.py`, so no list decides what runs, and fails a
run that collects no test. `scripts/r47_contracts/conftest.py` fails the run on
a skip, of a test or of a module, its `EXCUSED_SKIPS` table does not name with
a reason, since a skipped test proved nothing. `pyproject.toml`'s
`[tool.pytest]` turns on pytest's `strict` mode, so an unknown key or marker
and an xfail that passes fail too.

To check an external GIMP export, pass its JSON path to
`validate_geometry_dataset.py`; no GIMP dataset is tracked in this repository.
Its analysis refuses an export with no entry, an entry whose family is outside
the `Family` type in `_contract_data.py`, and an export missing a family it
analyzes, so an export that spells a family otherwise fails instead of being
skipped.

Five helper modules serve the suite:
`scripts/r47_contracts/_kotlin_sources.py` finds the Kotlin file that declares
each type a contract reads, by its top-level declaration rather than its path,
so a file moved into a package keeps its contract, and a name declared twice or
not at all fails the contract that asked;
`scripts/r47_contracts/_kotlin_consts.py` reads `const val` expressions out of
those files; `scripts/r47_contracts/_workflows.py` loads each workflow with
PyYAML as the runner reads it and lists the `needs` each job reads, and
`scripts/r47_contracts/_expressions.py` evaluates a `${{ }}` expression as the
runner does, refusing a form it does not read rather than reading it as true,
so a CI contract checks what a workflow does rather than how it is spelled; and
`scripts/r47_contracts/runtime_fonts.py` finds the font files the font and
visual-policy derivers read, hydrated `res/fonts` first, then the app's assets.

The two hand-maintained inputs have a declared shape, and the loader is the
gate. `scripts/r47_contracts/_contract_data.py` owns a valgebra schema for each:
`PhysicalGeometry` and `AndroidUiContract`, each a tree of closed `TypedDict`s
its readers index with static types. `load_physical_geometry` and
`load_android_ui_contract` validate the file as they read it, so a missing or
unknown key, a wrong type, a JSON `true` where a number belongs, or a malformed
`#AARRGGBB` color fails once with its path as a `ContractDataError`, before any
deriver runs. So does a value a field's own rule forbids, which the UI
contract's types state as refinements: a size at zero or below
(`PositiveNumber`), a share outside (0, 1] (`Ratio`), a color channel outside
0..255 (`Alpha`), and a coordinate space other than `logical_canvas`. A rule
across fields, such as a minimum not above its maximum or two alphas summed,
stays a check in `validate_geometry_dataset.py`, since a type cannot spell it.
`load_contract_document` stays schema-free for the validator CLI, which
accepts foreign dataset paths; the UI-contract checks it runs on the canonical
dataset alone read that dataset through `load_physical_geometry`, and read
both inputs by their types. The derived goldens are not shape-checked
on purpose: the whole-document re-derivation their tests perform is the
stronger claim. The geometry and UI-contract derivers and their tests read
through these loaders, so `run_contract_suite.sh` exercises the gate on every
run. The schema catches shape and those field rules: a value of the right type
and range with the wrong number is still the numeric contracts' job.

A checked-in contract JSON is verified at two layers so it is not a
self-blessing snapshot. A `*_payload_matches_contract_json` test is only a
**freshness** guard: it proves the committed JSON is a faithful re-derivation,
but on its own it is circular because re-running the deriver re-blesses any
change. Each such snapshot must therefore also have a **correctness** oracle --
tests that root in facts outside the snapshot (the real upstream `assign.c` /
`items.c` rows, the real font files on disk, documented keypad constants, or the
Kotlin constants) so a re-blessed wrong value fails even when the freshness
guard passes. `test_keyboard_layout_contract.py` (per-key value assertions) and
`test_key_font_policy_contract.py` (font file names and paths, fallback
validity, and keypad constants) follow this pairing; a new snapshot contract
must add its correctness oracle before it is trusted.

`run_contract_suite.sh` is the complete list of modules the grouped Python lane
runs. What each one locks:

- `validate_geometry_dataset.py`: structural and spacing checks for the
  physical dataset plus Android UI contract validation against `R47Geometry.kt`,
  `R47KeypadPolicy.kt`, `CalculatorKeyView.kt`, `SettingsMenuGlyph.kt`, and
  `ReplicaOverlay.kt`; this covers the
  native-only `chrome.lcd_windows.native` contract, the top-right
  `chrome.main_menu_button` rectangle, the native `400 x 240` aspect-ratio
  lock, integer width and height for native mode, and the rule that
  `chrome.lcd_windows` exposes only the native LCD window
- `derive_touch_grid.py`: shared touch-grid payload derivation from measured key
  centers
- `derive_shell_geometry.py`, `derive_key_label_geometry.py`, and
  `derive_key_visual_policy.py`: the payloads the three tests below compare
  with the Kotlin constants; each runs on its own first, so a deriver that
  raises fails the lane before its test does
- `test_shell_geometry_contract.py`: logical canvas, the visible main-menu
  button rectangle, the native LCD rectangle, the native LCD aspect-ratio and
  centered integer-bounds contract, and shell constants against
  `R47Geometry.kt`
- `test_key_label_geometry_contract.py`: key-label and key-surface constants,
  the shared render-spec vocabulary, the main-key left-anchored body-layout
  seam, the shared `KeyRenderPainter` stage, and softkey render-spec geometry
  fields, against `CalculatorKeyView.kt`, `MainKeySpecBuilder.kt`,
  `MainKeyFrame.kt`, `CalculatorSoftkeyPainter.kt`, `KeyRenderSpec.kt`,
  `KeyRenderPainter.kt`, `R47KeypadPolicy.kt`, and
  `R47Geometry.kt`
- `test_key_visual_policy_contract.py`: visual-policy constants against
  `R47KeypadPolicy.kt`
- `derive_keyboard_layout_contract.py`: the four R47 variant tables from
  `assign.c`, representative `assign.c` rows, the current `items.c` display
  vocabulary for the audited slice, Android static and formatter assists, and
  representative exported keypad scenes, all derived from the live tree into the shared
  `scripts/r47_contracts/data/r47_keyboard_layout_contract.json` payload
- `derive_key_font_policy.py`: runtime font asset paths, each held to the
  `KeypadFonts` constant its face loads from, Unicode cmaps, fallback-owner
  snippets, and lane-by-lane keypad label coverage against the
  exported keypad fixtures; it also holds `KeypadFonts.STANDARD_NATIVE_EM_PX` to
  the hydrated standard font's em over its design-grid pitch, the size at which
  `ScaledPixelText` draws one grid cell per pixel
- `test_key_font_policy_contract.py`: the checked-in keypad font-policy JSON
  against the live Python-derived payload and Kotlin owner snippets. Its
  freshness guard has two parts. Each font must keep every code point the JSON
  records, read from the font file itself, so a lost glyph fails, whichever
  label needs it. And the JSON must equal the derivation, with only the fonts
  upstream changed since the provenance ledger recorded them capped at the code
  points the JSON records. A code point such a font gains passes, so a font that
  grows upstream does not stop every lane behind `python-contracts`, and any
  other change fails, but for a hand edit of such a font's own fields, which
  passes until the JSON is re-derived. The ledger's drift report names the JSON:
  re-derive it, and record with `--record` in that commit; both record commands
  refuse a golden that is not what its deriver makes of the tree
- `test_alpha_case_export_contract.py`: staged core alpha-label export rules in
  `assign.c`, `items.c`, and `keypad_scene.c`, plus the Kotlin alpha-layout
  handling in `CalculatorKeyView.kt` and `ReplicaKeypadLayout.kt` and the
  primary label's fit in `MainKeyFrame.kt` and `MainKeyTextMeasure.kt`
- `test_keyboard_layout_contract.py`: `assign.c` layout-truth rules, `items.c`
  shift and display vocabulary for the audited slice, representative generated
  `assign.c` semantics, the Android single-badge `HOME` or `MyM`, blank-G,
  visible-space `·_·` placeholder, and formatter assists (among them GTK's AIM
  cut of `SUP UP` and `SUB DN` to `SUP` and `SUB`), and drift between
  the live payload and the checked-in `r47_keyboard_layout_contract.json`
  document
- `test_lcd_packed_row_contract.py`: `LCD_ROW_SIZE_BYTES` in `hal/lcd.h`
  against the Kotlin `PACKED_ROW_SIZE_BYTES`, and the packed buffer size as row
  stride times pixel height
- `test_lcd_palette_owner_contract.py`: every LCD palette base color is
  written once, in the `LcdTheme` entries of `LcdThemePolicy.kt`, in the one
  notation `"#RRGGBB".toColorInt()`, and no other `src/main` Kotlin file or
  resource copies one in any color notation; it proves the scanner on seeded
  copies first. Black is exempt, and a copy of a resolved palette is out of
  its reach
- `test_settings_default_reads_contract.py`: every read of a setting, a
  `get*` call whose key is the `KEY_` constant of a preference that declares a
  default in `root_preferences.xml`, or a change handler's `key`, passes a named
  `DEFAULT` constant, not a literal of its own; every such setting has a `KEY_`
  constant, and the scanner is proven on seeded literals first. A
  `ShellSettings` descriptor's read forwards its own `default`, so each
  descriptor's construction must name a `DEFAULT` constant instead, seeded
  with a literal first. A read through another variable or another helper is
  out of its reach
- `test_spdx_inventory_contract.py`: `spdx_inventory.py`, which the packaging
  evidence runs on each artifact's `THIRD-PARTY.spdx.json`, passes
  `data/spdx_inventory_fixture.json`, cut from a generated inventory, and fails
  each seed: a Google module located on Central, a purl with no
  `repository_url`, no SHA-256, an unread license (Guava's empty
  `listenablefuture` excepted), PCG left out, a package nothing relates, a
  relationship to no package, a second `DESCRIBES`. It also holds the group rule
  to subgroups, the plugin block's groups to `r47GoogleMavenGroups`, the
  generator to the checker's two repository URLs, PCG's notice to the header
  upstream ships, and `check_compliance_assets.sh` to running the check
- `test_page_alignment_16k_contract.py`: `page_alignment_16k.py`, which the
  packaging evidence runs on what ships, passes a GNU_RELRO that ends where its
  LOAD ends (the 0.3.0 dry run's library) or on a 16 KB boundary and fails one
  that ends mid-page or lies in no LOAD; it passes a `BundleConfig.pb` whose
  uncompressed native libraries are `PAGE_ALIGNMENT_16K`, as bundletool 1.18.3
  dumps the real one, and fails 4 KB, unset, and absent; and the evidence script
  runs both
- `test_launcher_icon_contract.py`: the launcher icon the app ships draws its
  drawing source, `android/app/icon-source/r47zen.svg`: both full icons have the SVG's
  paths in order and in its colors, the adaptive foreground has them but the
  background, and `ic_launcher_background` is the SVG's background. The
  foreground's inset and the viewports are out of its reach
- `test_keypad_snapshot_wire_contract.py`: key count, the main keys' share of
  it, labels per key, label-slot order, total meta length, and every meta lane
  offset agree between
  `keypad_fixture_bridge.h`, `KeypadSnapshot.kt`, and the exported fixture
  manifest, each scene flag is the same bit in the header and in Kotlin,
  with none on one side alone, and each layout class the same number. Each label mode the header names is the
  `MainKeyDynamicMode` of its code, and every Kotlin code is a native mode, so
  a renumbered mode, which the core would read as ON, fails here; a seeded
  renumbering and an empty parse fail first. Each softkey mark upstream's
  `radioButtonCatalog.h` numbers is a `SoftkeyMark` of the same code, both
  ways, and its `NOVAL` is the decoder's `NO_VALUE`, so a mark upstream adds
  fails here rather than draw as `UNKNOWN`; a seeded new mark, a renumbered
  one, and an empty parse fail first. The header is read through
  `_keypad_wire.py`, the one place a Python reader of the fixtures takes the
  layout from, so no deriver or test keeps a slot or offset of its own; a
  seeded header with a meta lane inserted and two slots swapped must move
  every index that reader derives. It also runs the drift report,
  `report_keypad_fixture_drift.py`, on a seeded copy of the scenes: a label
  changed under the same upstream commit fails, the same label after an
  upstream move passes, and the report prints the label JSON-quoted
- `test_jni_registration_contract.py`: the `RegisterNatives` table in
  `jni_registration.c` and `CalculatorEngine`'s `external fun` set are equal, and
  each entry binds the implementation with the same name suffix; every
  `bindMethod` in the glue names a `@Keep` `CalculatorEngine` method with the same
  JNI signature, checked on a seeded drift first; and only
  runtime init, once, and the instrumentation bridge reference `r47_force_refresh`,
  the forced full redraw, in any glue source or header, checked on seeded
  references first. It does not hold the glue's other redraws.
- `test_physical_keyboard_contract.py`: the data of `pc_keyboard.c`, the port of
  upstream's GTK key handler, against `gtkGui.c`. Each of its four row tables equals,
  field by field and in order, the R47 rows the app's build compiles of the
  `gtkGui.c` chain it copies, so a row under an undefined symbol such as
  `RASPBERRY` is not among them, proven on a guarded row the test seeds into a copy
  of `gtkGui.c`, and a call left unparsed or a conditional it does not know fails; its keysym table names
  `gdkKeyMap`'s items and keysyms in order, and its `deadKeysMap` is `gtkGui.c`'s;
  its Ctrl commands bind the letters `gtkGui.c`'s Ctrl switch binds, to the same
  calls, but the screen, menu, and X register images, which must stay defined in
  GTK's own `hal/lcd.c` and named in the port's header;
  every keysym `PcKeys` sends is one it defines, with the same value; and every
  keysym it defines, and its table's legacy keysyms and code points, are X11's, by
  the character for a one-character name and against `/usr/include/X11/keysymdef.h`
  from `x11proto-dev`, which `python-contracts` installs. Each check fails first on
  a seed. The handler's logic is not held
  here; the PC cases of `calculator_thread_harness.c` run it.
- `test_robolectric_sdk_owner_contract.py`: no `robolectric.properties` sets
  `sdk`, `minSdk`, or `maxSdk`, and no JVM test `@Config` does but
  `ApiLevelArmsTest.kt`, whose levels must lie from
  `R47_DEFAULT_ANDROID_MIN_SDK` up to below the target, so every other Robolectric
  class runs at the targetSdk; it proves its scanner and its level reader on
  seeded text first
- `test_contract_schemas.py`: both hand-maintained inputs pass their schemas
  as tracked, and mutated copies are refused at load: an unknown key, a
  missing key, JSON `true` for a measurement, a family outside `Family`, a
  non-hex color, and a value each UI-contract field rule forbids, such as a
  negative width, a ratio of 7 or 0, an alpha of 256 or -1, or a zero
  period; `validate_geometry_dataset.analyze` finds nothing in the
  canonical dataset and refuses a dataset with no entry, a matrix key moved
  7 px under a misspelled family, and a dataset with no `enter` entry
- `test_deriver_laws_contract.py`: hypothesis properties, run derandomized
  with no example database, on the pure helpers a golden or a gate rests on:
  the font golden's codepoint ranges expand back to their codepoints and are
  sorted, disjoint, and maximal; the touch grid's centerline boundaries are
  one more than the centers, increasing, frame each center, and move with a
  translation; a Kotlin ARGB constant's int32 wrap stays in range, congruent
  modulo 2^32, with the range's edges as explicit examples; the 16 KB gate's
  varint reader decodes an independent encoder's bytes; and a module group
  resolves from Google's repository exactly when it is a listed group or its
  subgroup, never a mere prefix
- `test_lane_coverage_contract.py`: every tracked `*.sh` runs in a lane, its
  name appearing outside a comment in a workflow, a composite action,
  `.pre-commit-config.yaml`, or a script a lane runs, or is named in its
  `EXCUSED` table with a reason; an excuse for a script a lane runs is stale;
  every `scripts/**/*.sh` a lane names exists; and every
  `STAGED_TREE_CONTRACTS` member is a `linux-ci.yml` step. A seeded walk shows
  a comment reaches nothing
- `test_workflow_model_contract.py`: every tracked workflow loads with its
  triggers under `on`, and no job needs an undefined job or reads the result or
  output of a job it does not need, or an output that job does not declare, over
  every `needs` read in `.github/workflows/`, failing when it finds none; seeded
  workflows prove each refusal; and the evaluator reads `&&`, `||`, `!`, `==`,
  and an unset property as the runner does and refuses a function it does not
  know
- `test_release_mode_contract.py`: `resolve_release_mode.sh` prints `github`,
  `play`, or `dry-run` for each accepted combination of ref, `dry_run`, and
  `play_track`, and refuses a dry run with a track and a real release off
  `main`; then, for each combination, a simulation of `android-release.yml` as
  GitHub runs it, a job without a status function skipped behind any skipped
  ancestor, runs exactly the mode's jobs: no release key, publish, or upload in
  a dry run, no dry-run signer or upload in `github`, everything after the
  resolve job skipped when it refuses. Seeded first: the release key in a dry
  run, an upload in `github`, and a publish without `always()`
- `test_required_jobs_contract.py`: `ci-required` in `android-ci.yml` needs
  every job the workflow defines but those its `EXEMPT` table names with a
  reason, and an exemption for a job it needs or that does not exist is stale;
  its step reads the results from `toJSON(needs)`, not a list of its own; and
  that step, run on planted results, passes when every job succeeded or the
  release gate skipped the lane, fails when any needed job failed, was skipped,
  or was canceled, and exits 2 on an empty context
- `test_build_android_modes_contract.py`: `build_android.sh` refuses each
  combination of flags it would not honor, in either order, with its own
  message as all it prints and exit 1, so it resolved nothing first:
  `--doctor` beside another flag, `--android-only` beside `--run-sim-tests` or
  a PGO flag, `--pgo-profile-only` beside packaging verification, flag or
  environment, and an option without its value; an unknown argument prints the
  usage and exits 1, and `--help` exits 0. Against the script before the mode
  was parsed first it fails: each refusal came after the JDK and NDK were
  resolved, and `--doctor` with another flag ran the doctor
- `test_build_doctor_contract.py`: `build_doctor.py`, run as
  `build_android.sh --doctor` runs it, on a stub host: an SDK with the pinned
  platform, build tools, and CMake, stub tools alone on `PATH`, and a stub JDK
  of a major no real one has, so the host's own cannot stand in. The full stub
  passes with every row; then each seed takes one requirement away and
  must change exactly its rows and the exit status: a failed row for what the
  build cannot provide, such as another platform minor, a `cmake` of another
  version on `PATH`, or a retired native path back; a changed row and exit 0
  for a non-pinned NDK and for what a full build provides, such as xlsxio in
  its prefix, a missing font, a lock upstream moved past, or stale staged
  inputs
- `test_publish_github_release_contract.py`: `publish_github_release.sh`,
  run with a stand-in `gh` that records its calls, makes exactly the calls
  each case needs, in order: a new release is created as a draft, uploaded to,
  then published, the production one marked latest; an existing one is edited
  to the new target first, and its files are replaced on a re-cut, or always
  when it is still a draft; a failed upload publishes nothing; a missing file
  or a usage error calls no `gh`. The dev lane publishes a prerelease through
  it and the production lane a release it clobbers only on `allow_overwrite`.
  Seeded by hand before it landed: a publish before the upload, a create
  without `--draft`, an edit that keeps the old target, a draft not replaced,
  no file check, the workflows that ran `softprops/action-gh-release`, and
  each lane's kind or clobber changed; each failed it
- `test_sparse_checkout_contract.py`: every job that checks out only some
  files lists each repository script its steps run, with `bash`, `sh`,
  `python3`, or `source` or as a command, and each file beside a listed script
  that the script names outside its comments, or a Python one in a string or
  an import, to a fixed point. The release's publish job runs only on
  dispatch, so a list one file short would fail there first. Seeded first: a
  script that calls an unlisted neighbor, which calls a third, beside a comment,
  a docstring, and heredoc prose that name files and count for nothing
- `test_kotlin_direction_contract.py`: each main Kotlin file's imports cross
  packages only as its `DIRECTION` table allows, `core.model` importing no other
  package and `shell` any, and nothing under `core` imports Android or the
  generated `R`, `BuildConfig`, or view bindings; files joined when one names
  another's top-level type or object outside a comment or string form no cycle
  but those its `ALLOWED` table names, each still a cycle. Seeded first: a new
  cycle, a stale entry, an upward import, an Android import in `core`, and a
  package the table lacks
- `test_kotlin_sources_contract.py`: `kotlin_sources_declaring` finds a
  declaration in a package directory, returns files once each in the order of
  their names, and refuses a name declared twice, a name declared nowhere, and a
  nested or longer name, on synthetic source trees
- `test_defaults_file_contract.py`: every line of
  `android/r47-defaults.properties` is a comment, a blank, or `KEY=value` with
  a plain value, each key set once, so Gradle, the shell, and `r47_default`
  read it alike; every key is named by a tracked script, workflow, or Gradle
  file, and every `R47_DEFAULT_` key those name is defined. Seeded first: a
  `$(...)`, a backslash, a space, an empty value, a lowercase key, a repeated
  key, and a pair of sets that differ both ways. Every workflow job's
  `defaults` step runs `scripts/android/project_defaults.sh` and copies no key
  by hand, and every `steps.defaults.outputs` read names an output it or the
  step writes; an old output name, a hand copy, and a read with no defaults
  step are seeded first
- `test_min_sdk_floor_contract.py`: `R47_DEFAULT_ANDROID_MIN_SDK` is set once,
  at 24 or below; `app/build.gradle` reads `minSdk` only from it, with no
  `r47.minSdk` property; and no tracked manifest or Gradle file uses
  `tools:overrideLibrary`. Seeded first: a default of 26, a second default, the
  property override, and an override attribute are each refused
- `test_device_test_api_contract.py`: the major of
  `R47_DEFAULT_ANDROID_TEST_API_LEVEL`, the emulator image the instrumented tests
  run on, reaches `R47_DEFAULT_ANDROID_TARGET_SDK`, seeded first with 36 under
  37; android-ci keeps a row that runs the instrumented set at
  `R47_DEFAULT_ANDROID_MIN_SDK`, gated, under its own AVD; and that row, the
  16 KB smoke, and the dev publish all run on `upstream-release-gate`'s
  `publishes` output, so every published pair has run both rows; and every
  emulator step boots, and every AVD cache key names, the profile
  `R47_DEFAULT_ANDROID_TEST_AVD_PROFILE` gives, seeded with a literal profile, a
  missing one, and a key without it
- `jni_core_reach.py` is a tool, not a test: `build_calculator_thread_harness.sh` runs
  it over the glue it compiles, because it needs the staged core's objects, for
  the reach check and, with `--direction`, for the glue's direction against
  `data/glue_upward_edges.txt`
- `test_upstream_provenance_contract.py`: the provenance ledger covers exactly
  the upstream inputs the contract modules declare (see below)

These Python tests are the first contract surface to inspect when a geometry or
label rule change begins in the checked-in calculators-specific payloads rather
than in Android runtime glue.

### Upstream Provenance Ledger

`scripts/r47_contracts/data/upstream_provenance.json` records which upstream
bytes the committed goldens were derived from: one entry per upstream input,
carrying its path and `sha256`. The derivers that read each input and the
goldens and test modules it feeds are the surface map in
`scripts/r47_contracts/upstream_provenance.py`, kept in code only.
`upstream_provenance.py` reads the ledger through a closed valgebra schema
(`Ledger`): a ledger with an unknown key, another schema version, or a
`sha256` that is neither 64 hex digits nor the empty string an unhydrated input
records is refused as a `ProvenanceError` rather than read leniently.

This exists because the freshness guard is circular. The goldens re-derive from
live inputs that arrive with no commit here, so re-running a deriver re-blesses
whatever the tree currently says, including a wrong change. The ledger is the
out-of-band record that makes `did upstream actually move this input?` a
question the tree can answer.

It keys on content, never on commit archaeology: `upstream.sh` fetches upstream
shallow, so the local object store holds a single upstream commit and
`git log -- <path>` cannot attribute a per-file change here. The recorded
`upstream_commit` is a watermark for the snapshot as a whole.

The ledger also records the upstream HAL files the Android HAL follows, which no
golden derives from: every header in `src/c47/hal/`, GTK's and the suite's
`lcd.c` and `io.c`, the simulator HALs that change first in the same merge, and
GTK's key handler in `gtkGui.c`, which `pc_keyboard.c` ports and whose logic no
contract holds; `run_upstream_hal_contract.sh` already hashes GTK's `hal/keys.c`
whole.
Upstream redefined `BLT_SET` (492298ff) and the `lcd_buffer` polarity (1560394c)
with every signature unchanged, so a changed hash is the only sign. Each names
the file under `android/app/src/main/cpp/r47zen/hal/` to re-read and the
contract or harness that holds it (`hal_surfaces()`). A moved HAL file is never
cleared by `--record-if-unaffected`: its verdict asks for that re-read, then
`--record`.

Two findings, gated differently on purpose:

- **coverage** - the suite reads an upstream input the ledger omits, or the
  ledger lists one nothing reads any more. A repo-side mistake, deterministic,
  and a hard failure through `test_upstream_provenance_contract.py`. The
  declared set is introspected from the `UPSTREAM_R47_*_PATH` constants in
  `scripts/r47_contracts/_repo_paths.py` and the font assets in
  `scripts/r47_contracts/derive_key_font_policy.py`, so a new upstream input
  cannot enter the suite without the ledger noticing, plus the HAL files above;
  the contract test holds that each upstream HAL header is among them.
- **drift** - a recorded input moved. Normal under a tracks-latest-HEAD policy,
  so it is reported and never fails a lane by itself. The report names the
  goldens and test modules the moved bytes put in question, from the surface
  map in `upstream_provenance.py`; the contract test holds that every module
  of the suite that names an input is listed against it, and that every input
  has a test module.

```bash
# report drift and coverage (exit 0); the contract suite runs this last
PYTHONPATH=scripts uv run --locked --group dev python -m r47_contracts.upstream_provenance

# the same, with the verdict on any drift: goldens unaffected, or what changed;
# runs the derivers and guarding tests, writes nothing; android-ci's summary
PYTHONPATH=scripts uv run --locked --group dev python -m r47_contracts.upstream_provenance \
    --classify-drift

# re-record in the commit that re-blesses a golden - a deliberate act; refuses
# while a golden is not what its deriver makes of the tree
PYTHONPATH=scripts uv run --locked --group dev python -m r47_contracts.upstream_provenance \
    --record --upstream-commit <sha>

# re-record a move that changed no golden; refuses otherwise
PYTHONPATH=scripts uv run --locked --group dev python -m r47_contracts.upstream_provenance \
    --record-if-unaffected
```

Re-recording erases the evidence that something moved, so do it only after the
independent correctness tests pass and the drift is root-caused, and name the
upstream commit in the commit body. Regenerating without that is laundering.
`--record-if-unaffected` is the root cause for the common case, an upstream edit
that changed nothing a golden reads. It refuses when a golden a moved input
feeds differs from HEAD, so a golden re-blessed in the working tree cannot pass
as unaffected. It refuses when such a golden differs from what its deriver makes
of the moved bytes, since a freshness guard may pass a move that changed its
golden, as the font guard passes a gained code point. And it refuses when a test
module guarding a moved input fails. When it records, it prints each moved input
with the goldens it found unchanged and the tests it ran. Without it the same
`moved` lines print on every run until a real change arrives, and that change
then looks like the others. `--classify-drift` makes the same judgment and
writes nothing, so android-ci's job summary ends a drift report with
"moved, goldens unaffected" or "moved, and it matters" and the reason; a move
that changes a golden stands out without anyone re-recording.
`--check-drift` exits non-zero on drift for deliberate maintainer use; do not
gate a lane on it.

## Android JVM Contract Suite

The focused JVM suite under `android/app/src/test/java/io/github/ppigazzini/r47zen/` is the
main parity surface for Kotlin-side decoder, renderer, lifecycle, and input
contracts.

Its Robolectric classes run at the SDK the app targets: no class but
`ApiLevelArmsTest.kt` names an `sdk` in `@Config`, so Robolectric takes the
targetSdkVersion of the merged manifest, which `R47_DEFAULT_ANDROID_TARGET_SDK`
sets. `RobolectricSdkTest.kt` fails when a default class's framework is any
other level, and `test_robolectric_sdk_owner_contract.py` fails on another class
or a `robolectric.properties` that pins one. `ApiLevelArmsTest.kt` runs every
`Build.VERSION.SDK_INT` arm in the shell, in `HapticFeedbackController`,
`StorageAccessCoordinator`, `WindowModeController`, and `ReplicaOverlay`, against
the framework at 24, `minSdk`, below O, R, and S, and at 30, at or above O and R
and below S; the target covers the side above all three. Seeding the
pulse's, the picker's start folder's, or the pan slop's arm down to N turns its
test red; the pan slop's then reads a classification API 24 lacks. From API 36 Robolectric's sandbox
needs `java.base/jdk.internal.access` exported, which `app/build.gradle` passes
to every unit-test JVM. A targetSdk newer than the pinned Robolectric supports
fails every Robolectric class, which is the signal to bump Robolectric with it.

Beside it, `scripts/android/run_detekt.sh` runs detekt's default rule set, with
type resolution (`:app:detektMain` and `:app:detektTest`), over the main,
unit-test, and instrumented-test Kotlin sources. `android/app/detekt.yml` turns
one more rule on, `ForbiddenMethodCall` on `Class.getDeclaredField`,
`getDeclaredMethod`, and their plurals: a test reads the app's state through a
`@VisibleForTesting` member, which the compiler checks and lint's
`VisibleForTests` keeps out of production code, never by a name that only a run
checks. A read the public API cannot make suppresses the rule at its site,
beside its reason; one does, a framework clip with no items. Each
`android/app/detekt-baseline-<variant>.xml` lists the findings the code carried
when that task was adopted, size, complexity, and style ones with a few
exception-handling and unused-parameter ones; a new finding fails, and so does an entry no
finding matches anymore; `run_detekt_baseline_contract.sh` sees both fail on
seeded baselines. The plain `detekt` task skips every rule that needs
types, so Gradle runs the two typed tasks in its place. It is a static check, not
a test: it bounds function and class size, complexity, and magic numbers in new
code, finds unused code, and proves nothing about behavior.

Each JVM test file and what it locks; `run_docs_lint.sh` fails when a test
source is missing from this page:

- `DisplayActionControllerTest.kt`: the main and Copy menus carry upstream's copy
  items and the dark popup theme; each copy kind asks the calculator for its text;
  a refused copy says so in a toast and a queued one says nothing;
  a menu item the controller does not know is left to Android; Settings and
  Picture in Picture route; Paste Number tolerates an empty clip, sends the whole
  number as one request, refuses a clip that is not one number without touching
  the core, and says so when the request is refused
- `PasteNumberTest.kt`: clip text to tokens: signs after the digits they negate,
  both imaginary forms, what Copy X writes, a comma as a radix mark only where it
  cannot be grouping, space around the number but not between digits, only ASCII
  digits, and a refusal of anything that is not one number or is past the scan
  limit
- `KeypadFixtureContractTest.kt`: asserts that the exported keypad-fixture
  manifest still matches `KeypadSnapshot` contract values such as scene version,
  metadata length, key count, and labels-per-key, that it lists exactly the
  scene files beside it, so a scene no test reads cannot hide there, that
  every label mode the core resolves reaches a scene, and that the USER
  scene's assigned labels carry the f and g menu roles and reach the
  7-glyph name the core's `validateName` allows
- `KeypadSnapshotDecoderTest.kt`: asserts the fixed metadata-lane decode and
  label fallback behavior of `KeypadSnapshot.fromNative(...)`
- `KeypadSnapshotDecoderPropertyTest.kt`: a Kotest `checkAll` property test
  from a fixed seed that proves `KeypadSnapshot.fromNative(...)` stays total for
  an arbitrary, possibly malformed, `meta`/`labels` pair -- never throws, falls
  back to `EMPTY` on short `meta`, and never indexes out of bounds for any key
  code; and that every overlay code decodes once to one mark: `NO_VALUE` to
  none, each code `SoftkeyMark` numbers to that mark, any other to `UNKNOWN`. A
  failure is shrunk to the smallest failing input before it is reported
- `MainKeySnapshotRenderTest.kt`: locks that an unchanged snapshot does not
  reset a rendered key, alpha-layout behavior, layout-class-sensitive keypad
  rendering, render-spec stability for rejected snapshots, and
  controller-owned same-snapshot replay after a scaling change and after PiP
  exit
- `KeypadSnapshotRefreshGateTest.kt`: the refresh gate skips an unchanged
  snapshot until it is reset, and lets every snapshot through when disabled
- `KeypadTopLabelLayoutTest.kt`: the keypad applies the placements the lane
  solver returns, keeps outer labels inside the overlay and a scaled label's
  glyph bottom on its siblings', and, with the shipped fonts, lays out every
  exported scene of printed legends unscaled at three phone sizes under every
  menu marker, and centered under every marker that takes no width; the
  exported USER scene, `user-menus-scene`, must reach the solver's
  scaling there with the inter-group gap, the screen edges, and the one-step
  f and g scale rule holding in every lane, measured on the label bounds the
  keys draw rather than on the solver's model of their widths
- `TopLabelLaneLayoutPropertyTest.kt`: the lane solver's invariants as kotest
  properties over random rows of one to seven keys, solvable ones and ones
  cramped between screen edges with marker outlines no scale can shrink:
  one placement per key, every scale in `[0, 1]` on the solver's ladder, a
  fitting row untouched, and the `2 * gap` rule on a row it can lay out.
  `mutation_spot_check.sh` holds a mutant to the first two
- `TopLabelLaneLayoutTest.kt`: the top-label lane solver's spacing,
  corridor, screen-edge, and scale rules, on the plain JVM, including which
  escalation step resolves a row and two Kotest sweeps over dense rows; two
  more sweeps hold the width a label's marker adds without scaling: it places
  a group exactly as the same width of text does while nothing scales, and a
  dense row keeps every rule on bounds that count it whole; and a sweep of
  labels whose glyph advances round to whole units at each scale, as hinted
  text does, keeps every rule on the widths the labels draw
- `CalculatorKeyViewFontSelectionTest.kt`: locks the Android-local
  standard-first policy so primary, top-label, and fourth-label text stay on
  the standard calculator font and only fall back to the tiny font when the
  standard face is unavailable; the Python font-policy contract keeps the
  shipped font data, lane fallback chains, and keypad corpus in sync with that
  JVM proof surface. It also holds a font-set swap on a key already set: the
  next label update gives every label the new standard typeface
- `ScaledPixelTextTest.kt`: the key labels drawn from the font's pixels. The
  in-memory raster of every printable ASCII character and of the key labels
  with thin strokes (the imaginary units' tails, the roots, the arrows) is
  whole pixels only and equals the font drawn as antialiased vector text at
  eight times the native size and sampled at each cell's center, out to ten
  cells past the raster on every side, so no pixel is lost, none to the
  raster's frame, and none is added; every printable ASCII character, and each
  of those labels, has its baseline on the same raster row; scaled to 1.9x,
  2.4x, and 3.4x, every source pixel peaks at half coverage or more and the
  label's ink stays within 3% of the source's; the scaled label's ink lands
  within one source pixel of the vector label's for each alignment and a
  narrowed label; a label is rasterized once and scaled once; and only a font
  set with Smooth Labels on and a standard face draws a label as a bitmap. It
  runs on the host's renderer, not a device's
- `SmoothLabelsKeypadTest.kt`: both Smooth Labels options on the assembled
  keypad: every scene the fixtures export, laid out on FHD+, HD+, and QHD+
  phones in the default marker style, and the default scene in every other style
  on FHD+. Each key is drawn as laid out, and every label it draws is recorded,
  as a text call with the option off and, with it on, as what the same label
  becomes, in the same order. On, every label in the standard face is a bitmap
  and any other label the same text call. Each text call and each bitmap is
  matched to the label of the key's render spec, softkeys' included, that draws
  it. Every text call's paint is linear, and its outline, laid out from its pen,
  spans the label's measured ink span to 0.001 px. Every label's ink, drawn, is
  centered on that span, a primary label's on its key, and a boxed f or g
  label's in its box, the same room either side: as text, within 0.4 px,
  measured where the coverage crosses half; as a bitmap, within the half pixel
  its snap costs, plus half the difference between its design width and its
  measured span, itself under 0.1 px. Text is measured only where a design pixel
  is two device pixels or more. Without the pen offset, or with a smoothed label
  aligned by its advance, the test fails. A stroke is a run of design pixels
  whose two ends are the same on the two lines either side, and its center is
  measured where coverage crosses half on each edge, so weight does not move it.
  On, every stroke of every smoothed label lies within 0.1 px of the design
  scaled by the label's size, and the bitmap within half a pixel of where the
  design's ink, aligned on the label's anchor, puts it. Off, every stroke lies
  within half a pixel of where the platform's own advances put it, and of where
  the design puts it: every key paint is linear, so the advances are the font's
  own. It runs on the host's renderer, whose advances can differ from a device's
- `PixelLabelLawsTest.kt`: the laws `TriangulationMagnifier` and `AreaReducer`
  state, as kotest properties over random glyphs up to 7 by 7 and device
  scales. The magnifier makes the image four times each side, gives every
  pixel a sixteenth between paper and ink and no other level, keeps a blank
  glyph paper and a full one ink inside a three-pixel border, and commutes
  with transposition, a half turn, and a mirror; the reducer makes the image
  its scaled size, keeps its total ink within byte rounding, is the image
  rounded at scale 1, and reads past the edge as paper. `mutation_spot_check.sh`
  holds a mutant to the mirror law and one to byte rounding
- `PixelLabelScalerTest.kt`: the label scaler's four steps together on the
  plain JVM, at scale 4, where the result is the 4x image itself, unless a test
  says otherwise. A lone pixel becomes an octagon, its 4x block less the
  corners; a one-pixel diagonal stays one edge-connected stroke; a 1:1
  staircase is the same one pixel along the diagonal, so straight; a
  two-rows-per-step staircase, as in the 7, is beveled while the inner four
  pixels of every ink pixel stay ink; a solid block keeps its weight within 3%
  at 1.9x, 2.4x, and 3.4x; a one-pixel stroke at every phase of the device grid
  keeps its darkest pixel at 0.9 or more at those scales; no ink appears more
  than one source pixel from the glyph; and a lone pixel and a diagonal keep
  half coverage for every source pixel at those scales. Without the octagon the
  lone-pixel tests fail, and with bilinear doublings the diagonal and staircase
  tests fail
- `ScaledPixelFontTest.kt`: every code point the standard font maps, read from
  the font's own cmap, so a glyph upstream adds is held the day it lands. At
  1.9x, 2.4x, and 3.4x, a scaled glyph keeps every design pixel at half
  coverage or more, puts no ink more than one font pixel from its pixels, and
  leaves every paper pixel between two ink pixels in its row or column a device
  pixel under half ink; the font's ink stays within 3% of the design's. Without
  the pinned pixel centers or the paper gaps of `DesignPixelGuards.kt` its gap
  check fails
- `C47TextRendererTest.kt`: locks the shared text-paint flags, fitted-text
  minimum scale, and the equivalence between the fitted-label path and a direct
  label-spec build at the resolved final size
- `MenuLabelMarkerTest.kt`: holds the menu-label marker to the platform's own
  underline. `BAR_TOP_EM` and `BAR_THICKNESS_EM` equal the standard font's
  underline metrics as `Paint` reads them at the target SDK; every unscaled
  marked label of every exported scene, laid out at FHD+, draws pixel for pixel
  what one `drawText` with the paint's underline draws across the label's ink
  span, the platform's underline running on under the trailing letter gap; a
  Kotest sweep over label scales 0.3 to 1.0 holds the bar to the unscaled weight
  and distance under the line-box bottom, and on the USER scene at three phone
  sizes every bar of a lane has one top and one weight, within the third-decimal
  rounding of whole-pixel key views; a marker exists exactly where the scene's f
  or g role says the label opens a menu, read from the roles and not through the
  code under test; a key draws its marker as a rect at the spec's bounds and
  draws no bitmap; and with Smooth Labels on, a key draws its labels as bitmaps
  and every style's marker as a vector shape. For the two boxes: `CAP_HEIGHT_EM`
  equals the ink height of "H" as `Paint.getTextBounds` measures it; on the
  default and USER scenes every box holds its label's ink above the baseline and
  its ink span, centers on the caps as the ink of "H" at the label's size places
  them, stays above its key body, and carries the same stroke at every label
  scale; at FHD+, HD+, and QHD+ the boxes keep the intragap between f and g and
  twice it between keys, measured on the drawn boxes; the outline and the filled
  box reach 3:1 on the shell's black and reverse video's black text 4.5:1 on its
  box, by `WcagContrast`; reverse video draws its box before its label; and a
  change to a box lays the keypad out again, moving labels, while a change back
  restores every placement. For the tab: a Kotest sweep over scales, sizes, and
  label widths, shrinking off so a failure reports the in-range case, keeps it
  on the bar's center line, centered under the label, and `TAB_WIDTH_EM` of the
  unscaled size; on every exported scene at FHD+, HD+, and QHD+ every tab fits
  inside its label and all tabs share one length, within what one pixel of key
  width carries, solver-shrunk USER labels included; it moves no label and asks
  for no layout on the USER scene; and every style's marker reaches 3:1 on the
  shell's black
- `KeyInputTest.kt`: every keypad slot's code is a valid `KeyCode` and no two
  slots share one; `KeyCode` refuses 0, -1, and `Int.MIN_VALUE`; and no press
  equals a release or a cancel, which are not keys
- `KeyRenderSpecSlotTest.kt`: locks the typed Kotlin label-slot and adornment-
  slot accessors while preserving the stable serialized `id` strings consumed
  by the Python and JSON-backed contract surfaces
- `ExportedKeypadFixtureRenderTest.kt`: proves exported keypad fixtures apply to
  both main keys and softkeys in the live renderer path, over every scene the
  exporter writes: besides the keypad layouts, CONST, mass conversion pairs,
  system flags as check boxes, FLAGS with CPXj, the matrix editor, KEYG's key
  numbers, the register browser, alpha entry with the blocked-double-press
  tick and in PEM, ASSIGN's rivets over MyAlpha, and TVM
- `SiteDeviceSvgTest.kt`: draws the replica, the default keypad fixture and
  `MainMenuGlyphView` on the shell at the fit size, through
  `SvgRecordingCanvas.kt`, and writes `android/app/build/site/device.svg`, the
  Android calculator the Pages site shows; it holds the LCD window it records to
  the place `ReplicaChromeLayout` projects it, at scale 1. `SvgRecordingCanvas.kt`
  writes each rect, rounded rect, line, circle, path, and glyph the canvas draws
  as a filled SVG path in the canvas's matrix, a text underline or
  strike-through as the rect `Canvas.drawText` draws, and records where a bitmap
  lands; it records no shadow, shader, or clip, so the SVG shows only what those
  calls draw
- `SvgRecordingCanvasTest.kt`: holds the underline and the strike-through
  `SvgRecordingCanvas.kt` records, at each text alignment, in the default
  typeface and in the C47 standard font the keypad labels use, to the pixels the
  platform's `Canvas.drawText` changes on the same bitmap, within the one pixel
  antialiasing blurs an edge into; it covers the decorations only, not the
  glyph outlines or the other shapes
- `KeyboardLayoutContractRenderTest.kt`: loads the shared
  `r47_keyboard_layout_contract.json` classpath resource, keeps representative
  exported keypad scenes aligned with that shared payload, and proves
  `CalculatorKeyView` still renders the contract-owned primary, shifted, and
  static single-label states for keys `11`, `12`, `35`, `36`, and `37`
- `CalculatorKeyViewRenderSpecTest.kt`: locks the spec-layer main-key body
  bounds, including the left-anchored percent-width body layout, primary
  anchor, top-label group bounds, fourth-label anchor, detached mirror-sync
  bounds, and accessibility text before pixels are drawn
- `CalculatorSoftkeyPainterContractTest.kt` and
  `CalculatorSoftkeyPainterCanvasTest.kt`: lock softkey content-description,
  overlay, preview, strike rendering rules, the gray-32 empty-slot versus
  gray-64 populated-slot fill split, including dotted-row and preview-target
  decorations on native empty slots, an empty slot that shows its press and
  keeps its fill under ASSIGN's rivets, a blank softkey spoken as "blank",
  upstream's tick, hatch, rivets, and pair divider at their LCD places in em of
  the label, scaling with the key and absent without their flag, a mark in the
  key's background ink drawn in its fill, the lower-left to upper-right barred
  strike-out slash, the shared softkey text-paint antialias bit, and the
  spec-layer overlay geometry seam
- `SoftkeyLabelCorpusTest.kt`: draws every label in `upstream-labels.txt`
  through the softkey painter at the reference key size with the standard
  font, and requires that the font holds every glyph and that every label
  stays inside the key's side insets, give or take the pixel a condensed label
  can still measure over: 291 labels ran over the key at the smallest scale
  before the painter condensed them
- `SoftkeyTextContrastTest.kt`: locks each softkey text color to 4.5:1 on every
  fill it is drawn on, normal, pressed, and reverse, by WCAG 2's contrast ratio,
  through `WcagContrast`
- `SoftkeyOverlayPainterTest.kt`: locks the extracted overlay-painter stage for
  the menu-badge label and underline path without routing through the larger
  softkey renderer owner
- `PackedLcdRasterTest.kt`: locks the LCD raster pixel-for-pixel against
  expected pixels built from the coordinates each test lit, never from a second
  row decoder: a new raster paints every pixel the background for each theme and
  polarity at the minimum, default, and maximum luminance; a host's first frame
  decodes every row, flagged or not; a later frame decodes only its flagged
  rows; and a palette change, even to the same palette, repaints the held frame
- `ReplicaOverlayLcdOrderTest.kt`: the same oracle through the overlay, with the
  frames and expected pixels of `LcdTestFrames.kt`, for each theme and polarity
  at the minimum, default, and maximum luminance, in each order the app reaches
  once laid out: before any frame, the palette before the first frame of an
  activity recreated onto a running calculator (no row flagged, one, or all),
  and palette changes after a first frame, then a later frame that flags one
  row; and a frame before the palette, which a reordered start would reach.
  After each step it checks, the raster must show the frame in the palette, and
  a step that repaints it whole must request a redraw, which the test sees by
  swapping `ReplicaOverlay.requestLcdRedraw`.
  `mutation_spot_check.sh` holds it to two raster mutants `PackedLcdRasterTest`
  passes: a first frame decoded whole only when it flags no row, and a palette
  change that marks a frame received
- `SettingsDiscoveryHintAccessibilityTest.kt`: the first-run hint's text is
  at least half again as large at font scale 2 as at 1; with animations off
  two draws a quarter pulse apart are the same and request no frame, and with
  them on they differ and request one each; the overlay reports the hint shown
  and then dismissed by a touch; and the menu button's description carries
  the welcome only while the hint shows, naming no color
- `ReplicaOverlayLayoutDirectionTest.kt`: lays the keypad of an exported scene
  out in an LTR and an RTL window and requires every main key's body at the
  same place in both, so an RTL system language cannot mirror the bodies
  inside their cells
- `ReplicaOverlayGoldenTest.kt`: keeps the native shell rendering stable. The
  LCD raster's composition into the frame is locked by a structural color
  oracle (`nativeChrome_compositesLcdRasterColors`), and the overlay requests
  one redraw for each frame that changes a row, a first frame that flags none
  included, and none for a frame that changes nothing
  (`packedLcd_requestsOneRedrawPerChangedFrame_andNoneForAnUnchangedOne`). Native-only
  chrome draws no shell, so outside the LCD window every pixel is the overlay's
  black background, which
  `nativeChrome_isTheBlackBackgroundOutsideTheLcdWindow` holds exactly. Where
  the LCD window sits and the coarse shape of the frame in it are locked by
  `lcdWindow_matchesTextGolden`, a **code-only** ASCII-luminance downsample of
  the render of a packed sample frame, held in `LCD_WINDOW_TEXT_GOLDEN`. Its
  ramp maps every luminance up to 28 to one blank, so it cannot tell black
  from a dark gray; the exact test can. A text golden is deliberate here: its
  `assertEquals` diff shows the visual change as a grid a reviewer can confirm,
  where a SHA hash only says "differs" and invites a blind re-bless, and it adds
  no binary reference image to the repository. It also
  locks the absence of full-width top-bezel interception, covers
  developer-performance HUD visibility when the setting is enabled, and verifies
  LCD graph-touch setting gating, accumulated-slop pan start, post-start jitter
  deadband, plus multi-touch pointer replacement continuity after
  primary-pointer release
- `MainShellThemeTest.kt`: locks the `WindowModeController` PiP request to the
  native LCD `400 x 240` aspect ratio, the fixed shell-menu copy, and the
  retained dark settings-discovery hint surfaces in light system mode
- `SystemBarInsetsTest.kt`: dispatches synthetic bar and cutout insets and
  locks the safe-area padding: added to the declared padding, replaced rather
  than accumulated on a second pass, dropped while disabled but for a caption
  bar, which a desktop window keeps in fullscreen, consumed so no
  descendant pads again, and applied to the content root of `SettingsActivity`,
  `RepoNoticeIndexActivity`, and `NoticeAssetActivity`
- `WindowModeControllerTest.kt`: locks the PiP entry flag, and that the main
  screen pads by the safe area with fullscreen off, under light bar icons, and
  keeps the whole window with fullscreen on, given a phone's bars, which have no
  caption bar
- `ReplicaOverlayControllerLabelModeTest.kt`: locks main-key mode routing into
  the app-facing whole-snapshot export, the single-snapshot USER-mode
  contract that keeps printed main-key legends, the Virtuoso blank-keycap
  composition and the main-key names it keeps through a layout pass and a
  press, and the Kotlin-side softkey `graphic` and `off` scene masks,
  `off` dropping upstream's tick, hatch, rivets, pair, and strike-ink flags and
  `graphic` keeping them,
  including the requirement that those masks keep enabled blank capsules
  distinct from native empty-slot scenes, plus runtime non-null snapshot
  refresh normalization so selected softkey mode does not regress back to
  dynamic full labels; and a keypad rebuild gives the new keys Smooth Labels
- `PcKeysTest.kt`: locks the Android key event to X11 translation: a letter and
  its shift, Ctrl's and the left Alt's bits with the keysym kept, the right Alt's
  AltGr character, and the plain key on a layout with none, the special and
  function keys, the keypad with and without NumLock, Shift turning either way, a
  modifier's own bit on its release only, the Unicode and dead keysyms, keys left to
  Android, and that the controller sends each press and release. Robolectric's key
  character map reads only Shift, so the modifier cases pass `translate` a lookup
  shaped like AOSP's `Generic.kcm`, where a letter has no character under Ctrl,
  Alt, or Meta: with the platform's, deleting the Ctrl strip passes
- `KeySpeechTest.kt`: every label of every exported keypad scene is spoken in
  printable ASCII words, the R47 glyphs by function (`x\u2162` is "x squared"),
  and so is every softkey label in `upstream-labels.txt`, a glyph with no word
  of its own by its `fonts.h` define (`\u0378` is "x BAR"): without those
  names, 1,031 of the labels kept a character no word names; every rendered key a scene enables with labels has a name in words and the
  Button class, Zen keeps every main key's name, and a rendered f or g label is
  named a menu ("f DISP menu") exactly when its scene role says it opens one
- `LcdGestureRecognizerTest.kt`: on plain touches, two clean taps reset the
  graph and a second finger or a pan disqualifies the tap; a move past the slop
  pans by fractions of the LCD and jitter below the continuation slop does
  not; a pinch is the LCD's only while a gesture is active; a primary finger's
  lift rebinds the pan to the survivor; a non-last finger's lift during a
  pinch keeps the pinch; and a cancel forgets the last tap
- `LcdAccessibilityNodeTest.kt`: the LCD's node lies over the LCD as a polite
  live region; the text replaces its label and an error is the node's error; a
  burst of frames asks once after `DISPLAY_DESCRIPTION_SETTLE_MS` and nothing
  without an accessibility service; a keypad rebuild keeps the node
- `PhysicalKeyboardInputControllerTest.kt`: Ctrl+V pastes once per press, not
  on a repeat or with Shift or Alt, and its press and release still reach the
  calculator; the Menu key opens the main menu on its release and sends nothing;
  a Shift or Ctrl whose up Android cancels goes as a cancel, and any other
  canceled up as a release
- `ReplicaOverlayPointerInputTest.kt`: a right click on a key presses nothing
  and asks for the menu on release; the overlay leaves a left click to the key,
  which presses for it; one wheel notch over the LCD scales by
  `WHEEL_NOTCH_SCALE`, up in and down out, and does nothing off the LCD or with
  the graph switch off; every replica view shows the hand pointer. Robolectric
  routes a synthetic mouse event to no child of a ViewGroup, so the left click
  reaches the key's touch zone directly
- `ReplicaOverlayVisualPolicyTest.kt`: locks shell-owned keyboard focus,
  including `FOCUS_BLOCK_DESCENDANTS`, so the first DPAD event is routed to the
  calculator instead of Android focus search
- `NativeDisplayRefreshLoopTest.kt`: locks packed-display generation gating,
  unchanged-frame skip behavior, keypad-generation retry-after-busy-copy,
  cached-snapshot reuse, no-synthetic-empty refresh behavior, that a copy which
  changed no row is consumed without counting an LCD update, and the default
  `500 ms` plus configurable `100..1000 ms` developer-performance HUD window
  semantics on the UI observer loop
- `HotPathAllocationTest.kt`: on a JVM without escape analysis, after a
  warm-up, every key of every exported keypad fixture draws, and the overlay
  redraws, with Smooth Labels off and on, without allocating, and a refresh
  frame whose LCD changed allocates nothing; the cleanest of three batches
  counts, so the host's rare stray allocation does not fail it. One overlay
  first draws until three batches in a row allocate nothing: the run's first
  draws pay the JVM's one-time costs, class loading and Robolectric's
  method-handle linking, for as long as the JIT takes, and on one core the
  test failed inside them without that step. Against the
  code before the allocations were removed it fails: 168 to 416 bytes a key
  draw, 8,400 to 17,048 an overlay redraw, and 104 a frame
- `StorageAccessCoordinatorTest.kt` and `WorkDirectoryTest.kt`: lock a load
  failure and a dismissed picker canceling the native request, an intent that
  starts in the folder it is given and one with none left where the picker was,
  a launcher that throws canceling the request, the work directory's
  accessibility check and stored tree, and its subfolder rules
- `PickerStartTest.kt`: locks where a picker starts: a save in its file type's
  folder, made if missing, a load in it with none made, the work directory itself
  with no such folder, and no folder asked of a work directory the app cannot use or
  of none
- `SettingsWorkDirectoryTest.kt`: locks that Settings shows the stored Work Directory
  before any provider answers, the check waiting on `ProviderLookup`'s worker, and
  the summary turning to the folder being gone only with that answer; with none
  stored it says so and asks nothing
- `WorkDirectoryProviderTest.kt`: runs `WorkDirectory` through the document
  calls the app makes on a device against a provider that answers as a tree
  provider does: a tree is accessible only with a write grant and children it can
  list, a file type's folder is found by its name, and a missing one is created,
  unless the caller makes none, as a load does; a
  print reaches the DATA folder as a new `application/octet-stream` document written
  whole, replaces one already there, and with no writable work directory has no
  folder at all; the file a running program names is found by its whole name
  whatever its case, the one of exactly that case first, a name two documents match
  finds neither, and no PROGRAMS folder is made to look for it
- `DataFolderMirrorTest.kt`: locks that a print is copied whole and an unchanged one
  not again, that one which grew is copied again whole, that a failed copy is made at
  the next stop, that a print goes to DATA and an unnamed capture to SCREENS, that with
  no work directory the user is told once for each new print and the files wait for
  one, that a work directory that cannot be reached is tried again with no notice,
  and that with nothing printed no provider is asked
- `DocumentTransferTest.kt`: locks that a load hands native a private copy and
  the name the provider shows, loads under no name when the provider gives none or
  its query throws, reports and cancels when the provider fails or the document is
  past the limit,
  and that a save opens the provider only once all the data exists, closes the
  provider's stream after the last byte, saves to a document that cannot sync, leaves
  the document alone when native wrote nothing, and leaves no temp file behind. A
  load by name, `loadNow`, copies on the worker after the transfers queued before
  it, answers nothing and shows nothing when the provider fails, and waits for its
  copy through an interrupt, which it restores. A
  real pipe needs a device: `StorageAccessCoordinatorInstrumentedTest.kt` covers it,
  and `DocumentLoopInstrumentedTest.kt` the whole loop through the core
- `NamedDocumentOpenerTest.kt`: locks that the file a running program names answers
  its copy's descriptor, and -1 when the folder lacks the name, when the work
  directory cannot be read, and when the copy fails, copying nothing in the first two
- `NativeFileRequestGateTest.kt`: locks that a native file request ends in
  exactly one result or cancel: the start folder is found before the launch is
  posted, a lookup that throws still launches with none, a
  launched picker with no answer is canceled once when the app stops, an
  answered one is not, a picker the user cancels and a transfer that fails each
  cancel native once, a transferred document reaches native with its name, an
  answer to a picker this gate never launched, or one that comes while a request is
  only posted, never reaches native, an answer no calculator thread takes closes its
  descriptor and tells the user only through the main-thread post, and the late copy
  of an abandoned request, or its late failure, answers not the request after it,
  nor that request's own copy in flight
- `SettingsLinkTest.kt`: locks that the external links in Settings show a
  toast instead of crashing when no app can open them
- `SavedManualTest.kt`: locks the saved manual against a fake provider: a read-only
  grant, the name kept at the pick, a new pick releasing only the old one, a dismissed
  picker changing nothing, one tap with no picker once saved, that tap asking the
  provider only on the lookup worker, no provider query on opening Settings, a missing file saying so and staying remembered until replaced, a
  refused grant opening once, and a dialog when no PDF app exists that names the file
  and opens the hosted manual only if asked. `FactoryResetControllerTest.kt` locks that a reset wipes the files,
  ends the process, and releases every grant, that a destroy with no wipe keeps
  them, that a reset request schedules the relaunch, finishes the activity, and runs
  once however often it is asked, and that an intent from another app does not reset. Handing a persisted grant to a real PDF
  app needs a device
- `SettingsActivityThemeTest.kt`: locks the settings-owned dark surface theme
  contract, the explicit checked switch tint mapping of orange track plus blue
  thumb, and the wide-window `layout-w600dp` host layout that centers the
  preferences inside a bounded Material panel
- `SettingsPreferenceSummaryTest.kt`: locks fixed settings copy, including the
  developer performance HUD summary and sample-window slider range, without
  depending on runtime on/off state, and holds the `lcd_luminance` range and
  the `lcd_luminance`, `lcd_theme`, and `lcd_negative` defaults in
  `root_preferences.xml` to the `MainActivityPreferenceController` constants
  (`lcdPreferences_declareTheControllerLimitsAndDefaults`). It also walks every
  preference that holds a value and holds the value Settings shows with nothing
  stored to the default the shell reads, from `ShellSettings.ALL` and
  `HapticFeedbackController.SETTING_DEFAULTS`, both ways: a preference with no
  descriptor and a descriptor with no preference each fail
  (`everySetting_showsTheDefaultTheShellReads`); the read contract above holds
  the descriptors to named constants. Menu Labels offers every
  `MenuLabelMarkerStyle` by its storage value, the default first and the rest
  by name, starts on the default, and is disabled under Zen, which blanks the
  labels it would mark
- `ShellSettingsTest.kt`: `ShellSettings.read` over a map standing in for
  the stored settings: nothing stored reads every default and stores only the
  LCD theme; values in range read as stored with no fix; a number out of range
  reads as its bound and an unknown choice as its default, each with the fix
  that stores it; a theme stored only under the legacy `lcd_mode` key moves to
  `lcd_theme`, and a legacy key beside it is removed; each key has one
  descriptor
- `HapticFeedbackControllerTest.kt` and `ReplicaKeypadLayoutHapticsTest.kt`:
  lock the `haptic_enabled` gate, the `haptic_use_android_default` toggle, the
  `haptic_keypress_duration_ms` `0..100` clamp, the Android-default versus
  custom override split, the press-only view-based
  `HapticFeedbackConstants.VIRTUAL_KEY` keypad cadence, the
  release-without-haptic path, the cancel-without-haptic path, no vibration when
  the default path's view declines, the short one-shot override when the user
  opts into a custom keypress-duration override, and none when custom mode is set
  to `0 ms`; the haptics test also sends a real two-pointer
  sequence through the overlay and requires one key per touch, in either lift
  order, and requires that a blank softkey sends its press in normal mode,
  program entry, and `ASSIGN`, and that a softkey turning blank while held still
  sends its release
- `MainActivityPreferenceControllerTest.kt`: locks persisted `beeper_volume`
  normalization against the XML-declared `0..100` range, plus `lcd_theme`
  fallback to the supported display-theme set, legacy `lcd_mode` migration,
  `lcd_luminance` clamp to `MIN_LCD_LUMINANCE..MAX_LCD_LUMINANCE`,
  `lcd_negative` dispatch, `show_developer_performance_hud` dispatch,
  `menu_label_marker` normalization of an unknown value to the default and its
  dispatch, `smooth_labels` dispatch, and deferred overlay apply and
  preference-change dispatch
- `GraphGestureAccumulatorTest.kt`: locks the Android-owned graph-touch queue
  accumulator so non-finite pan input is dropped, queued pinch scale stays
  clamped to `0.4f..2.5f`, and oversized queued pan is split into bounded
  per-apply chunks before JNI apply
- `CalculatorHostSlotTest.kt`: locks that the Activity last started speaks for the
  calculator: a second instance finishing leaves the first as host, does not own the
  first one's picker; a window closed beside another parks nothing and leaves the
  other as host, and only the last window to stop leaves none in front; a destroyed
  host falls back to the last started, else the last live; a recreated Activity,
  which keeps its predecessor's id, keeps the picker even when another window started
  first; and a finished or destroyed Activity owns no picker and is never current
  again, so the calculator, which outlives it, keeps no reference to it.
- `AudioEngineTest.kt`: locks that a note plays for exactly the time the calculator thread
  waits, that clearing the queue drops every note not started, that the queue stops at
  its cap, and that a disabled beeper queues nothing; `AudioEngineStartTest.kt`, under
  Robolectric for its `AudioTrack`, that a new audio thread plays no tone queued before
  it.
- `CalculatorWatchdogTest.kt`: locks that a calculator that answers is left alone,
  one silent past the threshold is offered a restart once, and one that answers
  again is watched afresh
- `HeldWarningsTest.kt`: locks that a warning that came with no host waits for the
  next one, is shown once, and that only the latest few wait
- `CalculatorAnswersTest.kt`: locks that a core warning shows every line in a dialog, and
  that the text of a copy reaches the clipboard with
  its confirmation before Android 13 and none from 13, where the system confirms it,
  that text the core copies reaches it with none, that a copy the
  clipboard refuses, or an empty one the calculator could not build, says so and
  leaves the clipboard and the app as they were, and that only a refused paste shows
  a toast
- `GraphGestureFlusherTest.kt`: with a fake clock and main looper, locks that a
  first delta flushes at once, that deltas inside the interval coalesce into one
  batch, that flushes keep the minimum interval, and that no motion is lost across
  flushes
- `GraphGestureAccumulatorPropertyTest.kt`: a Kotest `checkAll` property test
  from a fixed seed that proves the same clamp, split, drop, and bounded-drain
  invariants hold across a randomized finite and non-finite input space, not
  just the example endpoints, and shrinks a failure before reporting it
- `LcdThemePolicyTest.kt`: locks unknown theme fallback to the default display
  theme and keeps every shipped normal and inverse LCD palette above its
  declared contrast floor and WCAG's 4.5:1 at every value of the luminance
  slider, measured with `WcagContrast`'s own formula, not the `ColorUtils` call
  the policy uses; and holds the luminance the slider sets, the background's
  in the normal palette and the text's in the inverse one, on the line between
  its two ends at every value, so a slider stuck at one end in between fails
- `CalculatorKeyViewCanvasTest.kt`: draws a measured main key and asserts each
  of the primary, f, g, and fourth label lanes paints its text in its own
  color from the label state
- `GraphTouchVisualPolicyTest.kt`: locks `GraphTouchVisualPolicy.isSignificantPinch`,
  so a pinch drives the LCD zoom only when its scale factor is finite and
  differs from 1 by at least `PINCH_EPSILON`
- `NativeKeypadSnapshotStoreTest.kt`: locks the keypad snapshot cache: a copy
  on first sight, reuse while the generation holds, a recopy when it
  advances, the prior snapshot kept when a copy fails, and one cache per
  label mode
- `LibraryLicenseNoticesTest.kt`: reads the library-license assets the build
  merged for the variant under test, so a variant whose
  `library-licenses/NOTICE-INDEX.json` is missing or empty fails on the JVM, and
  so does an entry whose text is only a link; the release variant, which CI's
  JVM lane runs, lists every Maven library. It also requires a repo notice under
  the declared license of every component the shipped SPDX inventory names
  outside Maven, every copyright that inventory states in a notice, and the
  Apache 2.0 terms with an Apache component
- `KeyboardLayoutContractResources.kt`, `KeypadFixtureResources.kt`,
  `SoftkeyLabelCorpus.kt`, `TestJsonResources.kt`, `KeypadTestSnapshots.kt`,
  `FakeDocumentProvider.kt`, and `WcagContrast.kt` are helpers, not tests: the
  first four load the keyboard-layout contract, the exported keypad fixtures,
  the softkey label corpus, and the JSON test resources, the fifth builds a
  keypad snapshot from a few key states, the sixth answers a document
  transfer's provider calls as a test tells it to, and the last computes WCAG
  2's contrast ratio and holds its 4.5:1 and 3:1 bars
- `ViewTestSupport.kt` is a helper as well, and the one home of what the view
  and pixel tests share: `layOut`, which measures a view at an exact size and
  lays it out at the origin; the FHD+, HD+, and QHD+ phone screens the keypad
  tests lay out on; the font set in which no face loaded; a key view for one
  key code; the standard face, loaded from the asset path `KeypadFonts` owns;
  and the device pixels a scaled source pixel covers. A test that needs one of
  these calls it there instead of keeping a copy

`CalculatorEngine` itself has no JVM test, because its `init` loads the native
library. Its behavior is on the host harnesses below and in the instrumentation
suite.

Use `cd android && ./gradlew :app:testDebugUnitTest` as the smallest grouped
lane when one of those Kotlin- or Robolectric-owned contracts changes.

## Android Instrumentation Contract Suite

The instrumentation suite under
`android/app/src/androidTest/java/io/github/ppigazzini/r47zen/` is the device or emulator
surface for Android-only runtime seams. CI's `x86_64` emulator runs it against the
calculator thread; no phone runs it.

Each instrumentation source and what it covers:

- `ProgramLoadTestBridge.kt`: exposes the instrumentation-only native bridge for
  runtime readiness, function and key sequences that return at once, redraw flags,
  seeding helpers, `pressRunStopKey()`, and state snapshots, including a visible-LCD
  snapshot hash that ignores transport dirty flags, plus an extreme graph-touch
  stress hook that proves oversized pan and pinch inputs are rejected without
  mutating graph bounds under repeated extremes, plus a restore-sanitization
  hook that injects invalid graph bounds and verifies the restore path repairs
  them before refresh. Its native half runs everything that touches core state on the
  calculator thread at rest, through `r47_run_at_rest`
- `ProgramFixtureInstrumentedTest.kt`: stages canonical `PROGRAMS` fixtures and
  exposes one Android test method per required fixture so the hosted emulator
  lane can batch the host workload set, the fixtures
  `REQUIRED_PROGRAM_FIXTURE_SPECS` in `run_workload_regressions.sh` lists, inside the grouped `ProgramFixtureInstrumentation`
  selection while still reporting fixture-local progress through the
  instrumentation stream. It seeds `NQueens` with `host_workload_regression.c`'s
  `N = 8` and holds the integers in X to that harness's answer, `8 4 1 3 6 2 7 5`,
  a valid 8-queens solution. The other four show only that they ran: `BinetV4` and
  `GudrmPL` end on a plot, which only the host harness pins, `MANSLV2` is stopped
  mid-solve, and `SPIRALk` leaves in X its own loop limit, not a result
- `scripts/android/run_connected_android_tests.sh`: owns the hosted emulator
  wrapper that runs each non-fixture instrumentation class in a selection of
  its own, each bounded by `R47_CONNECTED_ANDROID_SELECTION_TIMEOUT` (10 minutes;
  each measured on `main` took under two),
  and the complete `ProgramFixtureInstrumentedTest` class under its own bounded
  outer timeout, failing the lane if a selection hangs, runs no test, or reports
  a class other than the one it asked for. A selection's Gradle log never names
  the test that runs. AGP's Unified Test Platform (UTP), which runs the
  connected tests, opens a test's logcat file (`logcat-<class>-<method>.txt` in
  the selection's results) at the test's `TestRunner: started` line, so a hang
  before the first test, in an install or the instrumentation's start, leaves
  no device log, and no logcat holds a thread's stack. So when the outer
  timeout stops a selection, the wrapper keeps, before it force-stops the app,
  the device log (`adb logcat -d`, as far back as the device's buffers reach,
  which can include earlier selections) as
  `android-connected-<selection>-logcat.log` and an `adb bugreport`, whose VM
  traces hold the Java stacks of the app processes' threads, as
  `android-connected-<selection>-bugreport.zip`, beside the Gradle log in
  `ci-artifacts/logs`. Each capture runs under
  `R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT`, and its failure does not stop the
  run: a device that does not answer in time leaves an empty or cut file, or
  none, though the error still names both. If Gradle's cancellation has
  already ended the instrumentation, the report holds the log and the system's
  state, not the hung threads
- `GraphTouchStressInstrumentedTest.kt`: launches `MainActivity`, waits for
  runtime readiness, runs extreme native graph-touch stress iterations through
  `ProgramLoadTestBridge.runExtremeGraphTouchStress(...)` to prove
  graph-bounds stability under repeated very large pan and pinch deltas, and
  separately verifies the restore path sanitizes injected invalid graph bounds
  before refresh
- `DisplayDescriptionInstrumentedTest.kt`: on the real `MainActivity`, the LCD's
  node says the number being typed (1 2), then X (15 after ENTER 3 +), then
  upstream's error text for x! of -1, a long integer factLonI refuses whatever
  the flags, with the node marked as an error (1/x of 0 answers Infinity, since
  the R47 profile sets special results), each
  through `describeDisplayNative`, the calculator thread, and `onDisplayText`
- `AccessibilityChecksInstrumentedTest.kt`: Google's Accessibility Test
  Framework 4.1.1, through its `AccessibilityValidator` from the root view, over
  the real `MainActivity` in each of the 15 pairings of the main-key and softkey
  label modes, written to the preferences as Settings writes them, and again
  after a key press; any result of type ERROR fails, as in Espresso's
  `AccessibilityChecks`. It calls the validator itself because Espresso's hook
  runs only on Espresso view actions, which these tests do not use. One finding
  is excused, with its reason: the touch-target size of a key view, since the
  replica draws the R47's keys to scale and a finger's touch goes by the larger
  zone around each key. A second test seeds a 10 dp button with no label and
  requires both a touch-target and a speakable-text error on it, so the checks
  are shown to run on the device and the excuse to stop at key views
- `KeypadTouchInstrumentedTest.kt`: the real `MainActivity` from a touch to the
  core. It injects a press and a release at the center of the key views for 1, 2,
  ENTER, 3, and +, which run each key's touch listener,
  `ReplicaOverlayController.dispatchKey`, the `CalculatorEngine.dispatchKey`
  MainActivity wires to it, JNI, and the key buffer, and requires X = 15.
  `KeypadTouches.kt` holds the touch helper
- `ClipboardRoundTripInstrumentedTest.kt`: runs the handlers the Copy X and Paste
  Number menu items call on the real `MainActivity`. X's text must reach the system
  clipboard; after X is overwritten, Paste Number opens number entry with it, and
  a touched ENTER must leave it in X. It reads the activity's private
  `displayActionController` by name, which holds while the connected lane builds
  release unminified. It reads, and lets the app read, the clipboard with the
  shell's `READ_CLIPBOARD_IN_BACKGROUND`: from API 33 a clipboard overlay can hold
  the focus, and the platform refuses an unfocused app's reads. The class carries
  `@SdkSuppress(minSdkVersion = 29)`, so the minSdk row skips it. The popup menu's
  own drawing, the graph gestures, and
  state loads stay without a device test
- The connected-device lane includes a required `MANSLV2.p47`
  bounded-stop regression inside that shared per-fixture wrapper: after
  observed post-load activity it presses `R/S` through
  `ProgramLoadTestBridge.pressRunStopKey()`, the same key on the same FIFO as the
  live keypad. The Android fixture resets every staged run to the upstream
  `doFnReset(CONFIRMED, false)` baseline before load and reads state through
  `snapshotState()`, the state the calculator thread published, during the run
  too. The hosted wrapper fails the lane if `MANSLV2` times out rather
  than downgrading it to degraded coverage. The grouped PROGRAMS harness performs
  cleanup before the activity closes: it presses `R/S` while a `PGM_RUNNING` or
  `PGM_PAUSED` fixture has not returned, and the forceful `resetRuntime()`
  (`doFnReset`) clears any program parked in the interactive `PGM_WAITING` state, so
  one hung fixture does not leak runtime state into the next CI case.
- `DisplayLifecycleInstrumentedTest.kt`: locks the lifecycle LCD contract so a
  background save, a Settings-style pause or resume, and full
  `ActivityScenario.recreate()` preserve the visible packed LCD snapshot. The
  background save is **display-passive** (`saveCalc()` never touches
  `packedDisplayBuffer`), so `backgroundSavePreservesInjectedDisplaySnapshot`
  injects a non-trivial framebuffer via
  `ProgramLoadTestBridge.backgroundSaveKeepsInjectedDisplayBuffer` and asserts the
  save leaves it unchanged, all on the calculator thread at rest, with no program run.
  The main loop keeps repainting from calculator state, so an injected framebuffer
  cannot be asserted across a lifecycle event. Instead
  `pauseResumePreservesSpiralkGraphSnapshot` and
  `activityRecreationPreservesSpiralkGraphSnapshot` both drive a real `SPIRALk`
  graph -- a cursor-free, byte-stable display.
- `FactorsInstrumentedTest.kt`: factors three inputs on the device's core and
  holds each answer to the input's factorization: distinct primes, each with a
  multiplicity of at least 1, that multiply back to the input, so a composite left
  as a factor fails. 4294971521 and 41622656721349609 have cofactors between 2^32
  and 2^64, where a wrong mini-gmp `mpz_fits_uint_p` would factor the first wrongly
- `GraphRedrawInstrumentedTest.kt`: locks the redraw-gate contract behind
  `ProgramLoadTestBridge.forceRefresh()`, which runs `r47_force_refresh()`
- `StorageAccessCoordinatorInstrumentedTest.kt`: locks a save through a real pipe
  with no name, a load through a private copy with the provider's name, and
  cancellation, on the Android file-descriptor seam
- `DocumentLoopInstrumentedTest.kt`: the real file loop on the real `MainActivity`,
  with no descriptor handed in through the bridge. SAVEST and LOADST ask
  `requestAndroidFile` for a file, the activity launches the picker, an
  `Instrumentation.ActivityMonitor` answers it with a document of
  `RecordingDocumentProvider` (from `src/instrumentationHost`), and
  `DocumentTransfer` moves the bytes. A save must open the provider with `"wt"` only
  and replace a longer stale document whole, the provider truncating only when the
  mode asks; LOADST of that document must give X back, and STATE# then the name
  `RecordingDocumentProvider` shows for it; and a document the provider
  refuses must cancel the request, so LOADST returns to rest. The failure Toast is
  not observed
- `SystemBarInsetsInstrumentedTest.kt`: with fullscreen off, requires the main
  calculator view and the Settings toolbar and list to lie inside the real
  system-bar and cutout insets, and requires a non-zero status-bar inset so the
  check cannot pass on a window without bars
- `scripts/android/run_16kb_runtime_smoke.sh`: asserts that a connected device
  or emulator reports `16384`-byte pages before it runs the focused activity
  recreation lifecycle probe on the live Android runtime, with the test bridge
  the probe needs. Every android-ci run that publishes, and a dispatch with
  `sixteen_kb_smoke`, run it on the `google_apis_ps16k` image at
  `R47_DEFAULT_ANDROID_16KB_TEST_API_LEVEL`, the newest with 16 KB pages
- `scripts/android/run_shipped_build_smoke.sh`: installs an APK on a connected
  emulator, starts its launcher activity and waits for the first frame, types 2
  ENTER 3 + through the hardware-key path, and fails if the process died or
  restarted, or if the crash buffer names the package. The emulator job of
  each lane, `verify-production-release` and `android-tests`, runs it on an
  `x86_64` build in the shipped shape, R8 and that lane's PGO profile, after the
  device tests
- `TestAssets.kt` is a helper: it reads the `PROGRAMS` fixtures through the
  instrumentation context, the test APK, which holds them; the app under test
  carries none

Use `cd android && ./gradlew :app:assembleDebugAndroidTest` first, then
`cd android && ./gradlew :app:connectedDebugAndroidTest` when the task touches
the Android-only runtime seam.

## Host Regression And Build Contracts

The repo also keeps non-device contract surfaces for the shared core and the
Android compatibility layer.

- `build_fuzz_core.sh` builds `fuzz_core.c` with the staged core and the glue under
  libFuzzer, AddressSanitizer, and UndefinedBehaviorSanitizer, and fuzzes each reader of a
  file a user hands the calculator: READP, the state file every start restores, LOADST, and
  a data file. A calculator writes each of those files, so an input is never a file's
  bytes, which reach values no writer produces: it is keys a user presses. Its first
  byte picks a start file, none or one a calculator wrote, from upstream's
  `res/PROGRAMS`, `res/STATE`, or `res/DATA`, or the released cores' fixtures, and the
  reader opens it; each byte after it presses and releases a key. The calculator then writes the target's file, with the app's save
  where the keys left it, or with SAVEST, WRITEP, or EXPnrg at rest after up to three
  EXITs, is reset, and reads the file back. A restore is followed, as at the app's start,
  by the graph-bound repair, the state refresh, and the first redraw. A second thread
  presses EXIT when a key runs on past `EXIT_AFTER_US`, as a user stops a program; a key
  that takes no EXIT runs into `-timeout`, a finding. Each input starts from an empty
  folder, and a seed per start file reads each one before any key. A crash prints only
  the fault's kind and stack to the log: for an out-of-memory finding libFuzzer prints a
  short input itself.
  A core `exit` is a finding, which libFuzzer reports itself, so the fuzzer does not link
  `exit` to the logged abort the app does: that wrap would reach libFuzzer's own `exit`.
  AddressSanitizer halts on a memory error; UndefinedBehaviorSanitizer reports and
  does not halt, as in `run_workload_regressions_sanitized.sh`, since any computation
  a key starts reaches the upstream core's undefined constructs, and the run lists
  each site it met. A finding is keys pressed from a start file, so read its stack
  before counting a red run as new. The limit: a file no calculator wrote, an edited
  one among them, is out of scope, and a file a past release wrote is read only as a
  start file.
  `linux-ci.yml`'s `fuzz-core` runs it for 15 minutes a reader.
- `build_calculator_thread_harness.sh` builds
  `calculator_thread_harness.c` with the staged core and
  the glue under AddressSanitizer and UndefinedBehaviorSanitizer, and runs upstream's
  real `mainLoop()` on a thread started as `CalculatorEngine` starts it. Each case runs
  in its own process, and the main thread only pushes keys and service requests and
  reads core state on the calculator thread at rest, so the harness holds the app's
  rule too. Before it links, the script compiles the glue again with a section per
  definition and runs `jni_core_reach.py` over it, which fails on any route from a
  JNI entry to a core symbol and first proves itself on a seeded entry, then
  with `--direction`, which fails on a call from the HAL up into the glue that
  `glue_upward_edges.txt` does not name, or a ledger line no call has, each seen
  on a seed first ([04](04-native-core-and-jni.md#direction)). The cases are its
  `cases[]` table: every function in the `entries[]` table of
  `caseACoreCallOffItsThreadAborts`, each of which checks its thread, aborts when
  called off the calculator thread; `sendKey` and `copyRegistersNative` refuse a
  key code and a copy kind out of range, and the keys after them still compute;
  the GMP stand-ins and `execinfo.h` give what GMP and glibc give, on boundary values; keys
  keep their order; `FACTORS` gives
  the right factors, and a digit during it does nothing; `EXIT` and `R/S` stop a computation, and `R/S` runs nothing
  afterward; both stop a program loop; a stop key survives the buffer wipe; a tone
  takes its time and stops with the program; a cancel takes back a key, leaves no
  single step, and does not assign; OFF saves and keeps the calculator alive; a save at
  rest finishes inside the fence, a save during a computation runs at the next rest and
  not before, and the fence does not wait for a busy calculator; once the host has
  stopped, a pending save runs at the next poll of a computation and of a running
  program, and not while the core has a file open, and the state the run ends in
  is saved again at rest while the host stays stopped; a paste survives a
  computation; an idle checkpoint keeps typed work, with none when autosave is off; a
  save runs inside a pause, read from the run state at its sync, `PGM_PAUSED`; a kill
  during saves never cuts the file, and at least one of its 12 kills must land inside
  a save, which leaves the temporary file; a failed save keeps
  the file and the process; a save keeps the running calculator's state; a state file
  holding a run state restores to rest; the keypad publishes only what changed; a
  stopped host parks the thread; a stop ends the thread during a computation; the
  allocator's bad-free report does not crash when a recursive program reaches it; a
  state file cut inside a line, before or inside the memory image, or of another version
  or RAM size, is kept aside and the calculator starts afresh, and one cut at a line's
  end restores whole or is kept, never garbage; a file whose restore did not finish
  twice is set aside on the third start, under a name of its own each time; a core exit aborts; a cold start keeps `LX` to `UY` and a matrix
  in X that fills memory; `DELBkup` removes both saves; a cut screen capture is not
  offered; a save leaves a running stopwatch's fields as they were and saves its time;
  the state files of released cores, `scripts/workload-regressions/fixtures/`, which
  `make_state_fixture.sh` saves with a host build of each release's own overlay and
  core, not a phone, restore, and so does the file this core saves from them; they reach the
  harness through a directory whose name holds a quote and a space, and gzip unpacks them
  with no shell between, so a path read as a command fails the case; user keys from upstream's R47 XFN keyset, which `XFNKEYS` loads, survive a save; one press of `R/S` or `EXIT` ends a `KEY?` or `VIEW` loop, and a `PSE`
  loop when it lands inside a pause; a stop or a pending save still gets through a `VIEW` loop; a double tap of
  `R/S` leaves the program stoppable; `KEY?` sees a key
  behind a `VIEW`; a quit survives a redraw and the ring's wipe; a held key holds a program
  until its release, a cancel, or a stopping host; parking stops a running timer, and a
  host started inside a sleep still gets its timers; a save
  runs inside a timed pause, again read at its sync and not from how soon the file
  comes, and none in a pause inside a solver; a save keeps a question
  on screen; a short write keeps the file and answers not saved; the checkpoint retries a
  save the disk refused, with no key pressed; the clock starts with the calculator, and
  a checkpoint whose quiet period crosses the clock's 32-bit wrap still runs; a run
  with no poll reads as unanswered, while rest, a polling `FACTORS`, and a program
  waiting for a key's release do not; a burst of services makes no more
  `refreshLcd` calls than the main loop's periods it lasts; a save syncs the file and its directory; a slow
  save still answers inside the fence; a checkpoint waits for a quiet moment; OFF leaves
  the file with autosave off; a canceled softkey does not assign; a keypad mode the full
  queue refused is asked for again; 40 description requests during a computation leave
  room for a copy and come out as one description, at rest; `AUTXEQ` runs the program on a relaunch; a wrong program
  file gives the whole warning; in AIM the key that shows N, whose `g` face is 7, shows 7
  with NUM on, as GTK draws it, and the VOL softkeys show no value, `NOVAL`, as GTK's
  `getBeepVolume` answers; what a screen reader hears of the display is X as Copy X
  gives it, the number being typed, or the error shown, marked as one, and a long text
  is cut at a character's first byte; and the queued tones end with the run. It wraps
  `r47_upcall_play_tone`, `r47_upcall_tones_clear`, `r47_upcall_quit`,
  `r47_upcall_paste_result`, and `r47_upcall_warning` at link time, so the other up-calls
  do nothing and no JVM is involved, `fsync` and `fwrite`, so a case controls the disk, and
  `pthread_cond_timedwait`, so a case can see a thread wait with no deadline.
  A case passes only by reaching its end with a private exit status, because upstream's
  `saveCalc` calls `exit(0)` when it cannot open its file. UndefinedBehaviorSanitizer
  does not recover, so undefined behavior in the glue or the core fails the case. Before it links, the script fails on any definition
  in `hal/` that no object refers to, apart from those the script names in
  `USED_OUTSIDE_THIS_HARNESS` with the build that uses each, and it proves that
  check on a seed. It runs in the `host-workload-regressions` lane of `linux-ci.yml`. It proves
  nothing about ART, bionic, or arm64.
- Its "key sequences give what the keys say" case holds a table of key sequences,
  each run through the key buffer from a reset calculator, to results written from
  the R47 key table (`kbd_std_R47f_g`) and what the calculator does, not read from
  a run: number entry, CHS, an exponent, backspace, both shifts, STO and RCL with a
  register, EXIT out of TAM, AIM letters and NUM lock, the catalog, and program
  entry. Each asserts X, Y, `calcMode`, `aimBuffer`, or the menu. Upstream's suite
  calls functions and presses no key, so it holds none of `btnPressed`,
  `btnReleased`, TAM, AIM, or the shifts. An early return seeded into
  `btnReleased` fails this case and many others.
- Fifteen cases follow it for the PC keyboard, each what upstream's GTK handler
  gives but one: a PC key keeps its place between two touch keys (1, a shifted PC E
  for the constant e, and `-` give 1 - e); a period is the decimal point; a lone
  Shift is f and a lone Ctrl is g; a Shift or Ctrl up Android canceled, which GTK
  never gets, shifts nothing, and leaves no Shift held, so the next Shift is f, the
  `f` letter still shifts, and `q` in AIM still types Q; in integer entry with a base, `a` is a hex digit; in USER mode
  a letter runs its item by name, whatever key a user moved it to; a held g stops
  `t`; the `f` letter finds the shift on all four R47 layouts; letters in AIM type in
  the case the calculator shows; STO then a letter names the register; a character
  beyond Latin-1 and a dead key compose as GTK's map gives; a PC key during a
  computation only pushes keys at the head of the buffer, so Escape stops it; a
  softkey pressed during a computation and released at rest leaves no key down; one
  let go while the computation runs ends the computation's wait for it at once; and
  that wait holds through another key let go meanwhile, a Shift, and ends at the
  softkey's own release.
- A case reads the keypad's faces in AIM: the key that shows N shows its `g` face,
  7, once NUM is on, as GTK draws it. Another holds the VOL softkeys to no value,
  `NOVAL`, as GTK's `getBeepVolume` answers.
- `build_calculator_thread_harness.sh --coverage` builds the same harness with
  gcov's counters and runs every case, and writes `coverage.txt`: the share of
  lines the cases run in each file of upstream's key path (`keyboard.c`, `tam.c`,
  `bufferize.c`, `keyboardTweak.c`) and in each glue file. Its numbers fail
  nothing, since an upstream commit alone moves them. It counts only in those
  files, so the long computations elsewhere in the core keep their speed, and it
  needs gcc and the gcov of the same version (`GCOV` names another), which it
  checks before it builds. The lane runs the harness this way.
- `scripts/workload-regressions/run_workload_regressions.sh` builds the staged
  core plus Android bridge in `HOST_TOOL_BUILD` and `PC_BUILD`, then runs the
  canonical host workload set: the imported `.p47` fixtures its
  `REQUIRED_PROGRAM_FIXTURE_SPECS` lists, the one list of them. Every imported
  fixture runs in its own host process under the same outer timeout-and-kill safety
  net, while `MANSLV2` remains the bounded stop-after-activity probe inside that
  framework. It has no calculator thread and no main loop: a worker thread runs the
  function while the harness pushes keys and watches. It runs as the dedicated
  `host-workload-regressions` lane in `linux-ci.yml` on every pull request (no
  emulator), in addition to remaining the focused host rerun surface.
- Every fixture must end with no calculator error in `lastErrorCode`, but
  `MANSLV2`'s "Solver abort" (`ERROR_SOLVER_ABORT`), which the harness's own `R/S`
  raises when it lands inside the solver. The
  harness reads it every 5 ms while the program runs and once more after the
  worker returns, since an error that ends a program between two reads is seen
  only then.
- Every fixture must end with `gmpMemInBytes` at 0, the invariant upstream's
  own `items.c` self-check holds after each operation: a fixture that leaves a
  long integer allocated fails the lane. The vendored mini-gmp reports each
  block's real size to the core's hooks, which
  `run_mini_gmp_accounting_contract.sh` holds, so the count is exact.
  `R47_WORKLOAD_SEED_GMP_LEAK=1` leaks one long integer per fixture, to prove
  the check fires.
- `host_workload_regression.c` reads the X register after each fixture and
  logs it (`INFO: <fixture> X register = <type>:<value>`), so a changed result
  is visible. `NQueens.p47` is a per-fixture numeric oracle: seeded with `N = 8`
  it runs a full 8-queens search to completion and its X-register result is
  asserted against the independently verified valid solution
  `-> 8., 4., 1., 3., 6., 2., 7., 5.`. A wrong result fails the lane (the harness
  exits non-zero, which `run_workload_regressions.sh` propagates; a timeout
  fails it too, unless a tolerate setting names that fixture, as the sanitized
  lane does for `SPIRALk`). `SPIRALk.p47` ends with `X = 150`, its own loop limit:
  the program enters 150 and jumps to its `EXIT` label once the size it computed,
  then in Y, reaches it. So that pin shows the run reached `EXIT`, not that the
  size is right, and nothing asserts Y. Its plot image stays unpinned
  because the number of points plotted before it finishes is not reproducible
  across machines. `MANSLV2` stays liveness-only, because the `R/S` that
  interrupts it leaves no completed state to assert; it fails if it finishes
  before the stop was pushed, since the stop then went untested.
  That check is only as good as the window before the stop: `MANSLV2` ends by
  itself after a time that depends on the machine and the build, so the
  `stop_after_activity_ms` of its scenario must stay a small fraction of the
  shortest natural run, or a fast runner finishes the program first and fails
  the lane with no regression. The harness comment on that scenario records
  the measured run times, and `ProgramFixtureInstrumentedTest.kt` holds the
  same window on the emulator.
  The runner's `REQUIRED_PROGRAM_FIXTURE_SPECS`, the harness's
  `kProgramFixtureScenarios` table, and `ProgramFixtureInstrumentedTest`'s test
  methods must name the same fixtures, or the runner fails before it builds;
  `run_test_integrity_contract.sh` runs that check, and again with a fixture
  dropped, which it must report.
- The two plotting fixtures (`BinetV4.p47`, `GudrmPL.p47`) leave an image
  rather than a scalar in X, so `expected_display_hash` pins each: an FNV-1a
  digest of the final LCD bitmap with the status bar's clock columns masked.
  These are regression pins, the harness's own recorded output, not
  independent oracles. `compute_display_hash` in
  `scripts/workload-regressions/host_workload_regression.c` owns the digest:
  its comment states the packing order, why it reads pixels through
  `lcd_buffer_pixel_on`, why the mask covers the clock and not the whole bar,
  and the two build-time guards that fail when an upstream constant stops
  packing into whole octets. The annunciators and the softkey rows stay in
  the digest, so a golden that moves when they move is the pin catching
  changed chrome.
- To root-cause a drifted plotting golden, dump the 400x240 buffer either side
  of the upstream change and diff it by row: `GudrmPL` paints all three
  softkey rows (`y 171..239`), so a diff confined to `y >= 171` is changed
  chrome, and any plot-area row that moves is a changed result.
- That host workload lane does not prove the Android stop-delivery or UI-thread ANR
  contract. It does prove that the shared core can start the five imported fixtures,
  compute the verified 8-queens result, and stop `MANSLV2` on a pushed `R/S` within a
  bound, before Android-shell responsiveness enters the picture. The outer timeout
  keeps a hung workload from hanging the lane; in the correctness lane that timeout
  fails the run, and only the tolerate settings the sanitized and PGO lanes set turn
  it into degraded coverage.
- That host-only path does not widen the Android emulator `PROGRAMS` fixture matrix.
- `scripts/workload-regressions/run_workload_regressions_sanitized.sh` reruns
  the same corpus with the staged core and Android bridge built under
  AddressSanitizer and UndefinedBehaviorSanitizer, so the most-executed
  shared-core paths run against a memory and undefined-behavior adversary.
  AddressSanitizer is the hard gate: a use-after-free, overflow, or bad free
  fails the lane. UndefinedBehaviorSanitizer runs in recoverable report mode
  (the alignment check off, leak detection off) because the upstream-owned core
  trips portable-but-undefined constructs this repo cannot fix in `src/`; those
  surface for triage without failing. `SPIRALk` is pathologically slow under
  ASan, so it is bounded by the outer timeout and degraded to coverage while the
  other four fixtures must complete. It runs in the `host-workload-regressions`
  lane beside the plain run.
- `scripts/workload-regressions/run_workload_regressions_tsan.sh` reruns the same
  corpus under ThreadSanitizer with `halt_on_error=1`, the way the app's threads
  meet: the worker runs each program as the calculator thread, and the main thread
  watches it and stops it with keys. The watcher reads only the state the worker
  copies, under a mutex, through `r47_keys_set_poll_hook`, which `hal/keys.c` calls
  at every sleep and every poll of a running program in a host build, so a race the
  lane finds is in the glue. Seeded with one read of `programRunStop` off the worker,
  it fails. `SPIRALk` alone may end on the outer timeout as degraded coverage.
- `scripts/workload-regressions/build_graph_crash_harness.sh` builds
  `graph_crash_harness.c` with the same tree under AddressSanitizer and UndefinedBehaviorSanitizer and hammers the
  graph re-solve path the way a fast pan/zoom does. It exits 1 when the
  upstream solver leaks the RAM free-memory-region list:
  `numberOfFreeMemoryRegions` must stay within `R47_GRAPH_HARNESS_REGION_SLACK`
  (default 2) of its count after the first re-solve and below
  `MAX_FREE_REGIONS - 1`, so a slow leak fails long before it exhausts the
  table on a device. A negative slack forces the failure path, which is how to
  check the assertion still fires. The full default soak stops at about re-solve 326,000 on an overrun in upstream's
  `figlabel`, which glibc's `_FORTIFY_SOURCE=3` turns into an abort: the softkey label
  `LX` with the value `-1.0002` needs 17 bytes of a 16-byte buffer. It is not this
  harness's subject, and the CI bound never reaches it. `R47_GRAPH_HARNESS_ITERS` bounds the run;
  the `host-workload-regressions` job of `linux-ci.yml` runs 4000 re-solves.
- `scripts/workload-regressions/build_clipboard_overflow_harness.sh` builds
  `clipboard_overflow_harness.c` with the same tree under AddressSanitizer
  and runs it in the same CI job. First it holds the Copy menu's text, which
  upstream's builders make: after one Sigma+ of x = 2 and y = 3, the
  all-registers copy has every `SR` row, and `SR14` and `SR23` hold 4 ln 3 and 16.
  Next it holds
  `r47_paste_number` to the core. Every token string `PasteNumberTest.kt` expects,
  bar the 256 digits past the display width, must leave its value in X and lift the
  stack once. One digit must do so under a USER assignment and a pending shift, and
  clear the shift. In program entry a number is one step and two pastes are two steps
  in order, at the top of a program and in the middle of one. In the matrix editor a
  paste enters the cell and refuses a cell still being typed. A paste in alpha entry,
  under a parameter prompt, in a catalog, or with a bad token must leave
  X alone. A token the core drops, past the display width or `RNG` or in integer input
  mode, must back the entry out and leave the stack and the program as they were. A
  file answer with no request waiting must be refused and leave nothing in native,
  and one a request waits for must leave native its name, whole, or the last 255
  bytes of a longer one, or none. Through a fake JNI table it holds two JNI
  rules: a `NewStringUTF` that runs out of memory must have its exception
  cleared before `jni_new_string_utf` tries the fallback, and the display copy
  must make no JNI call between its critical get and release. It
  runs `fnSNAP` on the live core: a BMP of the whole screen must
  land at the name init armed, and the name must go empty, the two behaviors the
  offer in `hal/io.c` reads; its register print must land in `<base>/DATA`, the
  core's working directory, with no help from the harness. With no picker, `r47_services_run()`, the offer's one
  caller, must then drop the capture and arm again. A copy of X as a 30x30 and a
  60x60 real matrix, and a 20x20 and a 40x40 complex one, must give every value and
  be whole UTF-8. A running program's `READP` with X of `Fact` and an alpha must
  load upstream's `FactIt.p47` from the document named in UTF-8, and refuse a real
  number in X with `ERROR_CANNOT_READ_FILE`; its `IMPORTr` must read back a long
  integer from a name of 83 three-byte glyphs, `NAME_MAX` bytes with its extension,
  and refuse one glyph more; AddressSanitizer aborts if `hal/io.c` writes a name
  past its buffer. The Copy menu's
  copy must reach its capture and not the clipboard, and a copy of the core's own
  after it, as a PC Ctrl+C makes, must reach the clipboard, which the link wraps. Then it fills ten numbered registers, X, and
  Y with 2^60000, 18062 digits, and each copy must hold all of them: X once, the
  stack twice, all registers twelve times. AddressSanitizer aborts on an overrun.
  It fails when a register does not take the value, since the pool then keeps the
  old one. No other part of the copied text is checked.
- `scripts/android/run_keypad_generation_contract.sh` links `hal/lcd.c` alone on
  the host -- no emulator, no device -- and runs
  `scripts/android/keypad_generation_contract_test.c`. It asserts six
  `hal/lcd.c` contracts. First, `LCD_write_line` must mark the keypad dirty, which is
  what makes the calculator thread publish dynamic softkeys such as the EQN editor.
  Second, `bitblt24` must implement the `fill` semantics of upstream
  `src/c47/hal/lcd.h`: with `BLT_NONE` only the pixels where `val` has a 1 are
  written, and with `BLT_SET` the dx columns are written white before `BLT_OR`
  and dark before `BLT_ANDN`. That one is the reason the test exists in
  this shape.
  `bitblt24` keeps its signature across upstream revisions, so a divergence in
  what `fill` *means* compiles clean and shows up only as wrong pixels: upstream
  492298ff redefined it and rewrote `softmenus.c` `drawKeyFrame` to depend on the
  new reading, which turned the softkey frame into a silent no-op against the
  older Android implementation. Third, `lcd_buffer` must use the polarity of
  the upstream simulator HALs, which upstream 1560394c moved onto the DMCP one:
  a 1 bit is white, so `BLT_OR` draws dark by clearing bits, `lcd_clear_buf`
  leaves no pixel on, `lcd_buffer_pixel_on` reads a 0 bit as on, and
  `LCD_write_line` inverts each row into the packed snapshot, where a 1 bit
  stays dark for `ReplicaOverlay`. The same merge added the first core code that
  writes `lcd_buffer` bytes itself, the function-name box in `screen.c`, which
  drew inverted on the older polarity. Nothing drawn through `bitblt24` alone can
  show that: swapping the two ops and the reader cancels out, which is why the
  BinetV4 hash did not move when the HAL did. The polarity assertions count
  dark pixels over a whole row, so they stay valid independently of the column
  mirroring inside the Android `bitblt24`. Fourth, `LCD_write_line` flags a
  packed row and bumps `packedDisplayGeneration` only when the row's pixels
  changed, `init_lcd_buffers` flags every packed row, and
  `lcd_try_take_packed_snapshot` copies every row, clears every flag, and
  refuses while `packedDisplayMutex` is held; `PackedLcdRaster` decodes
  every flagged row without comparing, so a wrong flag either way reaches the
  screen. Fifth, a dark pixel drawn at `(x, y)` lands alone at pixel byte
  `49 - x / 8`, mask `0x80 >> x % 8`, of packed row `y`: the mirroring, pinned,
  and the rule `PackedLcdRaster` decodes by. Sixth, `lcd_fill_rect` reports the
  rectangle it filled to the softkey capture and `lcd_clear_buf` the whole
  screen, while a fill `lcd_fill_rect` refuses reports nothing. It runs in the
  `host-workload-regressions` lane of `linux-ci.yml`.
- `scripts/android/run_softkey_parity_contract.sh` builds
  `scripts/keypad-fixtures/softkey_parity.c` with the staged core and the glue,
  through `keypad_host_build.sh`, the build the fixture exporter uses, and holds
  the keypad's six softkeys to what upstream's own softkey code draws. It walks
  every softmenu, each page a user reaches (a catalog one row at a time, any
  other menu three rows at a time, as the menu keys move them), and each of the
  three softkey rows, in each state of the driver's `STATES` table: fresh,
  flags, a comma radix, user menus, an equation, time value of money, each entry
  mode, each command-line argument mode, the browsers, the plot screens, and the
  blank base menu. A state that holds more than the mode, a plot or a
  command-line argument, is entered through the core's own functions, as a
  user's key enters it. On each page it records what a direct call of
  `showSoftmenuCurrentPart` draws: the strings, through link-time wraps of
  `showString` and `showStringEnhanced`; the radio, check, and macro marks;
  strikes and the dotted row, as single pixels at `bitblt24`; a conversion
  pair's divider and the ASSIGN corner rivets, as fills; and the tick of a
  blocked double press or of the stopwatch's top row, at `plotline1`. It
  compares that with what `r47_fill_keypad_snapshot` exports in label mode ON,
  the scene the app publishes. Each difference falls in a class. A class at zero today is enforced
  and fails the run, but in the states its exemption table names, each for a
  known departure. A child that dies or does not finish, a state that compares
  no softkey, and a fresh calculator with fewer than 9,000 softkeys compared
  fail it too. The other classes print counts and examples, so the run measures
  how far the keypad departs from upstream. `--tsv` writes one line a softkey;
  `--state` runs one state. A run over every state also holds
  `android/app/src/test/resources/softkey-labels/upstream-labels.txt`, every
  distinct softkey label upstream draws, to the TSV's upstream column and fails
  when it is stale, so an upstream move that changes a label fails here first;
  `--write-labels` rewrites it, once the difference is understood.
  The `seq-` states hold what a screen refresh draws, not only what a direct
  menu draw writes. Each is a key sequence from a fresh calculator: menus
  opened and paged by their keys, f and g over a menu, the catalog, the
  register browser, a `STO` argument entered and canceled, PEM with ALPHA,
  ASSIGN, the equation editor, alpha entry. Each key goes through
  `r47_send_sim_key`, the app's key path, then `r47_force_refresh`; a
  link-time wrap of `showSoftmenuCurrentPart`, which no real draw calls from
  inside `softmenus.c`, records the last softkey draw the refresh made, and
  each step that drew is checked as a page. A step that drew no softkey
  counts in the `left` column. Before the states, a self-test injects one
  fault per class into what the lane reads, a wrong field on every softkey of
  the published scene, a capture one draw behind, a write to the softkey rows
  around the capture, over `MNU_SYSFL`, `MNU_CONVM`, and `MNU_BITS`, and
  fails the run unless each injection is counted by its class and the run
  with nothing injected counts nothing. `unrecorded` and `fallback` watch the
  capture's own code and are not injected.
  The keypad's softkeys read the capture
  ([05](05-ui-rendering-and-gtk-mapping.md#softkey-scene-states)), so the
  text, video, mark, strike, tick, hatch, rivets, and pair classes are
  enforced, the strike's ink and the pair's side and double divider included,
  with `empty-slot`, which
  fails a key the scene marks blank while upstream labels it, or labeled while
  upstream leaves it blank, and `fallback`, which fails a page whose export
  showed the menu's entries for a draw the capture missed. A hatched key's
  strike is not compared, since the hatch sets pixels in a strike's columns.
  It holds the softkey capture to the same draw
  ([03](03-upstream-interface-surfaces.md#softkey-capture)): it wraps the
  capture's `r47_capture_*` forwarders too, and after each draw three enforced
  classes check that the capture holds what the lane recorded, from text and
  video to pairs, double dividers, strikes and their ink, hatch, rivets, tick,
  and the dotted row (`capture`); that every write to the rows went through a
  forwarder, but for the draw's opening clear and the equation `showEquation`
  draws over the rows, which the measured class `equation` counts
  (`uncaptured`); and that no string, mark, or tick drawn through a forwarder
  left the capture unchanged (`unrecorded`). A pair is the even key under the
  first string of the two names and the odd key after it, since upstream floats
  the divider between the names. The user state's UTEST menu holds a configured
  conversion pair, which draws the double divider; the fresh state's CLK, FIN,
  and INFO menus draw strikes, and the timer state the hatch. Before the states
  it checks through the real `hal/lcd.c` which fills take a key out of the
  capture: the left fill of upstream's menu clear takes the two keys wholly
  under it and no other, the two fills together all six, `clearScreen` and
  `lcd_clear_buf` all six, and a fill short of a row's height none. It runs in
  the `host-workload-regressions` lane of `linux-ci.yml`.
- `scripts/android/run_main_key_parity_contract.sh` holds the main-key labels
  `keypad_scene.c` exports to what upstream's GTK simulator shows.
  `scripts/keypad-fixtures/extract_gtk_captions.py` copies upstream's caption
  code out of `src/c47-gtk/gtkGui.c` unchanged: `labelCaptionNormal`,
  `labelCaptionAimFa`, `labelCaptionAim`, and `labelCaptionTam`, the label
  check they call, and the views `calcModeNormalGuiNow`, `calcModeAimGuiNow`,
  and `calcModeTamGuiNow`. From each view's calls it writes which widgets show
  each main key's primary, `f`, `g`, and letter labels; a place a view captions
  nothing of its own takes the normal view's widget, whose text the simulator
  keeps, since it reaches every view from the normal one. A function
  `gtkGui.c` does not define exactly once, or a view that does not caption
  every main key, fails the run, naming it. `scripts/keypad-fixtures/main_key_parity.c`
  compiles the copy against `gtk_caption_standin.h`, which records the text,
  CSS name, and visibility each widget is given, and builds through
  `keypad_host_build.sh`. The core asks the GUI for a view through
  `calcModeNormalGui`, `calcModeAimGui`, and `calcModeTamGui`, empty in the
  app's HAL; link-time wraps record the last, and in each state of its `STATES`
  table the lane draws the normal view and then that one, and compares each
  label `r47_fill_keypad_snapshot` exports in label mode ON with the text of the
  widget the view shows there, a hidden widget reading as empty. Each
  difference falls in the first class whose rule explains it, from the shift
  preview, held to GTK's own `f` or `g` text, to the labels GTK's view sets and
  hides; [05](05-ui-rendering-and-gtk-mapping.md#label-mode-policy) names the
  ones a user sees. A difference no class explains fails the run; the rest are
  counted, with an example each, and `main-key-parity.tsv` in its build
  directory gets one line a label. It runs in the `host-workload-regressions`
  lane of `linux-ci.yml`.
- `scripts/android/run_softkey_capture_contract.sh` compiles
  `r47zen/softkey_capture.c` as the app does, with
  `R47_SOFTKEY_CAPTURE_REQUIRED` and `-Werror` on the glue's warnings, and runs
  `scripts/android/softkey_capture_contract_test.c` under AddressSanitizer and
  UBSan: synthetic draw calls in upstream's layout, from strings, pairs, a double
  divider, marks, strikes, and the hatch to overflows upstream's softkeys never
  make, a draw nested in a draw, a draw call outside the draw, the fills
  that take a key out of the capture, and the fills during a draw that set
  `filledRows`. It needs the staged tree for upstream's
  headers and runs in the `host-workload-regressions` lane of `linux-ci.yml`.
- `scripts/android/run_hal_io_contract.sh` links `hal/io.c` alone on the host,
  with the host build flag that compiles out the SAF branch, and runs
  `scripts/android/hal_io_contract_test.c`. The autosave file is made a link to
  the device under test: a write `/dev/full` refuses is reported once per file,
  whether the flush or the writes themselves find it, and a regular file, a
  read, and `/dev/null`, whose `fsync` answers `EINVAL`, are not reported. A read
  after a seek that fails, on a FIFO holding bytes, takes nothing, and `r47_format`
  fails a text that does not fit and leaves nothing of it. The core must work in the
  base path's DATA folder, and a base given as a relative path must still name the
  folder it named. A read of the autosave
  records its name, `R47auto.sav`, as GTK's `ioFileOpen` records the file it
  reads. The state file and the two saves of a version before 0.3.0, named with a
  slot number, move to upstream's names once when the base path is set, with an
  unfinished temporary copy dropped, and a file already under the new name is
  never replaced. A running program's `READP` and `IMPORTr` read the file X names
  from the base path's PROGRAMS and DATA, a name the folder lacks and one that
  reaches the file through `/` are `FILE_ERROR`, and a stopped program's `READP`
  reads the staged `program.p47`. It also
  builds `hal/io.c` with that branch compiled in and runs
  `scripts/android/hal_io_saf_contract_test.c`: each file path asks for its name and
  folder, `WRXPall`'s two bulk paths are refused with no picker, a picked document's
  read records the end of its name, the last 19 bytes, and a save records none, and
  a save through a pipe arrives whole with nothing reported. A running program's
  `READP` and `IMPORTr` ask, with no picker, for `<X>.p47` in category 1 and
  `<X>.d47` in category 4, a name of `NAME_MAX` bytes with its extension included;
  a real number, an empty string, a string cut inside a glyph, a `/`, and one byte
  more are refused with no lookup, a name the work directory lacks is `FILE_ERROR`,
  and a paused, waiting, or single-stepped program's `READP` and a running
  program's state load still ask the picker. Both tests link
  `hal_io_core_stand_in.h` for the core state `hal/io.c` reads, whose
  `stringToUtf8` copies bytes as they are: the clipboard harness holds the
  conversion. That test
  also holds the `SNAP` offer: an armed
  name asks for nothing, even with a file beside it; a finished capture reaches the
  picker's file as a dated `.bmp` in category 3; and a cancel, a refused write, and a
  capture the core could not write each leave the private file gone and the name
  armed. It runs in the `host-workload-regressions` lane of `linux-ci.yml`.
- `scripts/workload-regressions/build_bridge_tsan_harness.sh` builds
  `bridge_tsan_harness.c` with the staged core and Android bridge under
  ThreadSanitizer and races the other threads against the calculator thread, the one
  concurrency surface the ASan/UBSan lanes do not race. It runs
  `r47_calculator_main` on a thread of its own. A startup phase runs the UI entry
  points -- the keypad copy through `r47_try_copy_app_keypad_snapshot` and the
  packed-display copy through `r47_try_take_packed_display`, the native half of
  `getPackedDisplayBuffer` -- and `onStart`'s host start, which broadcasts
  `keyCond`, while init runs, which is what locks the `r47_runtime_ready()` gate
  and `keyCond`'s one-time init. A steady-state phase then has a producer thread push keys
  and service requests, a PC key, a gesture, a copy, and a save, while a consumer
  thread samples the generations and takes both copies. A data race or lock-order
  inversion in the Android-owned bridge is the hard gate and aborts the run, and no lock
  serializes the core, so a race on core state fails it too.
  `bridge_tsan_suppressions.txt` is the upstream-core-only escape hatch (it holds no
  active entry, because only the calculator thread runs core code), matching how the
  sanitized workload lane defers un-ownable upstream undefined behavior. The harness is
  what proves the lock-free signals (`packedDisplayGeneration`,
  `publishedKeypadGeneration`, `requestedKeypadMode`) are race-free under their
  lock-free read path; those are C11 atomics, not plain `volatile`, because plain
  `volatile` leaves the concurrent access a data race the harness flags. It proves
  only the paths it drives: a new native that reads core state from another thread
  stays unseen until the harness calls it. It runs in the
  `host-workload-regressions` lane beside the ASan/UBSan run (`setarch -R` disables ASLR
  so ThreadSanitizer can map its shadow); `R47_TSAN_HARNESS_ITERS` bounds the run.
  `scripts/android/run_bridge_tsan_lane_contract.sh` keeps that gate from being
  quietly disarmed: reading live lines only, it requires `halt_on_error=1` in
  the `TSAN_OPTS` assignment and the run to use it, and admits a suppression
  only when it names a staged upstream path
  (`android/.staged-native/cpp/{c47,decNumberICU,gmp,generated}/`), because
  TSan matches a pattern against function and file names alike and a
  `race:jni_display` entry would silence the bridge. It proves both checks fail
  on seeded fixtures first.
- `scripts/android/mutation_spot_check.sh` measures assertion strength on the
  hardened seams: it applies known compile-clean semantic mutations to
  `PhysicalKeyboardInput.kt`, `GraphGestureFlusher.kt`, `KeypadSnapshot.kt`,
  `LcdThemePolicy.kt`, `GraphGestureAccumulator.kt`, `PackedLcdRaster.kt`,
  `PasteNumber.kt`, `NativeFileRequestGate.kt`, `DocumentTransfer.kt`,
  `DataFolderMirror.kt` with its `TreeDocumentFolder` lookup of a name, `SavedManual.kt`,
  `CalculatorKeyView.kt`'s softkey press path, `TriangulationMagnifier.kt`,
  `AreaReducer.kt`, and `TopLabelLaneLayout.kt`, and asserts each
  is killed by the matching JVM test (`PcKeysTest`,
  `GraphGestureFlusherTest`, `KeypadSnapshotDecoderTest`, `LcdThemePolicyTest`,
  `GraphGestureAccumulatorTest`, `PackedLcdRasterTest`,
  `ReplicaOverlayLcdOrderTest`, `PasteNumberTest`, `NativeFileRequestGateTest`,
  `DocumentTransferTest`, `DataFolderMirrorTest`, `WorkDirectoryProviderTest`,
  `SavedManualTest`, `ReplicaKeypadLayoutHapticsTest`, `PixelLabelLawsTest`,
  `TopLabelLaneLayoutPropertyTest`).
  This script mutates no native glue; `native_mutation_spot_check.sh`, below,
  does. A surviving mutant marks an assertion
  gap and fails the run. The `android-tests` job in `android-ci.yml` runs it on
  every event, so the push that weakens a seam test is the run that fails; run
  it locally after changing one of those seams or its tests. The mutant list is
  `MUT_FILES` in the script. The decoder and gesture seams also carry seeded
  Kotest property tests with independent oracles:
  `GraphGestureAccumulatorPropertyTest` requires in-range pinch factors to
  drain as their plain product, beside the clamp, split, and drop invariants,
  and `KeypadSnapshotDecoderPropertyTest` requires every key and label slot to
  decode the label at its wire position `(code - 1) * LABELS_PER_KEY + slot`.
  Three of the mutants are scored by these property tests, because the example
  tests let them survive.
- `scripts/android/native_mutation_spot_check.sh` scores the glue the same way:
  six mutants, five of `hal/io.c` (a short write never reported, a state save
  offered the data file's name, a pipe's `fsync` `EINVAL` counted as a failed
  save, a `/` inside X naming a file outside the folder, a paused or waiting
  program's `READP` skipping the picker) and one of `hal/lcd.c` (a screen write
  that leaves the keypad clean), must each compile and
  make `run_hal_io_contract.sh` or `run_keypad_generation_contract.sh` print a
  FAIL line. A survivor, or a mutant that does not compile, fails the run. The
  `android-tests` job runs it after the Kotlin spot check; `jni_input.c`, which
  only the ASan clipboard harness holds, has no mutant. Both spot-checks apply
  a mutant, and the Kotlin one scores its JUnit XML, through
  `mutation_tools.py`, whose replace step refuses a text found twice or not
  at all.
- `scripts/android/run_test_integrity_contract.sh` runs, rather than reads, the
  scripts that decide whether a lane can pass having tested nothing. It
  sources `run_workload_regressions.sh` (its `main` guard builds nothing) and
  drives `run_host_workload_fixture` with a stub `timeout`: with every tolerate
  variable unset, as the correctness lane runs, an outer-timeout kill, a wrong
  result, and a bounded-stop failure must each fail, and each tolerate
  variable must widen only what it names. It runs `mutation_spot_check.sh`
  against a sandbox of seam copies and a fake `gradlew`
  (`R47_MUTATION_ANDROID_DIR`): every mutant must be compiled before it is
  scored, a surviving mutant, a zero-test class, missing results XML, and a
  non-compiling mutant must each fail the run, and the seam sources must come
  back unchanged; the shared replace step must apply a text found once, one
  that starts with a dash included, and refuse one found twice or not at all.
  It also checks `count_androidtest_cases`, the connected
  lane's zero-test guard, against JUnit XML in AGP's shape (a `<testsuites>`
  wrapper and suite names with digits of their own), and runs
  `run_connected_android_tests.sh` against a sandbox with a fake `gradlew`
  (`R47_CONNECTED_ANDROID_DIR`) that, like `connectedReleaseAndroidTest`, runs
  only the first class of a comma-joined filter: every class must run in a
  selection of its own and report results for exactly that class, a later
  selection that runs nothing must fail even after earlier ones ran tests, a
  stale result file must never count, each selection's results must
  survive for the artifact upload, and a selection a stub `timeout` stops, with
  124 or 137, must fail the run, having been given its 10 minute bound and a
  kill-after, and must keep a stub `adb`'s device log and bug report, each
  under its 5 minute bound, take both before any force-stop, and name both in
  its error. Last, it holds the runner's class list to
  the androidTest tree: every file whose live code declares a `@Test` must be
  a selection, and every selection must be such a file, so a new
  instrumented class cannot sit on disk and never run.
- `scripts/workload-regressions/collect_host_pgo_profile.sh`, the PGO
  collector, trains on a different corpus from this harness on purpose
  (`--help` lists it), so the two are separate verification surfaces
- `scripts/workload-regressions/host_workload_regression.c` is the harness that
  drives the wait, pause, progress, and workload-run behavior behind that lane
- `collect-pgo-profile` and `android-build-test-package` together are the
  normal pull-request owners of the host-side PGO collector, of the dev APK and
  bundle built with its profile, and of the wrapper's check that the release
  library's compile database records that profile; one local
  `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --collect-host-pgo`
  runs both halves. The build job then runs
  upstream's suite on the app's configuration
  ([below](#upstream-suite-on-the-apps-configuration)), not a second stock run.
  The release lane, which has no sanity job, runs `--run-sim-tests`, the stock
  suite; the app's configuration there would be a new gate on a release, the
  maintainer's to add. The lower-level collector script remains available for
  focused debugging.
- `scripts/upstream-sync/upstream.sh verify-restore-boundary` fails when the
  repo-owned restore allowlist would re-own authoritative upstream root
  surfaces, and also when a tracked root entry, a file or a directory, is
  missing from that allowlist (the overlay would then replace it, or a file in
  it, with upstream's copy); `sync` runs that same guard before it fetches or
  writes anything, and leaves the listed paths out of what it writes, and the
  `restore-boundary` pre-commit hook runs it on every
  commit. It reads the index, so it sees what the commit adds
- `scripts/upstream-sync/test_resolver_policy.sh` runs `upstream.sh` against
  a throwaway local repository standing in for upstream: with no pin, `--auto`
  and `--latest` resolve the latest HEAD; a pin in `upstream.lock` is honored
  by `--auto` and `--locked` and ignored by `--latest`; `--locked` with no pin
  fails; and `verify-source-policy` fails on a pin in `upstream.source`.
  `scripts/upstream-sync/test_fetch_retry.sh` drives `retry_with_backoff` in
  `scripts/lib/common.sh` with a command that fails a set number of times, so
  a transient fetch error retries instead of failing the lane. Both need no
  network and run in the `upstream-resolver-policy` job of `linux-ci.yml`
- `android-ci.yml` keeps its verification jobs distinct --
  `upstream-simulator-sanity`, `python-contracts`,
  `android-build-test-package`, `sign-dev-prerelease`, `android-tests`, and
  `upstream-suite-arm64` -- and `ci-required` needs all of them
- `.github/workflows/android-release.yml` collects one profile in
  `collect-release-pgo-profile`, builds the APK and bundle unsigned with it
  through the same path as `android-build-test-package`,
  `R47_RELEASE_CHANNEL=prod build_android.sh`, and runs its emulator job on the
  same file: lint, JVM tests, the instrumentation tests, and
  `run_shipped_build_smoke.sh` on an `x86_64` build in the shipped shape, as
  `android-tests` does for a dev build, and
  `sign-production-release`
  signs the outputs before it publishes release evidence
- `scripts/android/run_production_signing_scope_contract.sh` and
  `scripts/android/run_signing_isolation_contract.sh`, in the
  `run_workflow_contracts.sh` host group, lock the release-credential
  isolation: each signing key and the Play upload identity is named by one job
  only, no file stores a key for that identity, and no job that names a
  credential syncs, builds, compiles, or emulates the upstream core, or
  restores an Actions cache. Each first
  proves it fails on seeded fixtures. The group runs as a `pre-commit` hook, in the `python-contracts`
  job of `android-ci.yml` (where `ci-required` depends on it), and in the
  `host-workload-regressions` job of
  `linux-ci.yml`. `scripts/android/sign_android_artifacts.sh` verifies its own
  outputs against the keystore certificate, and
  `scripts/android/run_published_artifacts_verifier_contract.sh` locks the
  downstream verifier

When a change touches `hal/keys.c`, the service queue, or wait and progress behavior,
start with the calculator thread harness and the host workload harness before you
assume the problem is Android UI code.

### Upstream Suite On The App's Configuration

`upstream-simulator-sanity` runs upstream's suite as upstream builds it: the full
GMP, C47, and `-O0`. The app builds the core differently, and a fault that only
the app's build has passes that run.
`scripts/workload-regressions/run_upstream_suite_android_config.sh` builds the
suite the app's way, through `run_upstream_suite_android_config.py` beside it.
It is a step of the `android-ci.yml` build job:

- mini-gmp from `android/.staged-native/cpp/gmp`, with the GMP names of
  `r47zen/gmp_names.h` force-included, the header `android_mocks.h` takes them from
- `CALCMODEL=USER_R47`
- the compiler and flags of the release's compile of `decNumber.c`, read from the
  newest arm64 `RelWithDebInfo` `compile_commands.json`, in order and after the
  suite's own flags so they win: the NDK's clang, `-O3`, ThinLTO linked with lld,
  the PGO profile when the build used one, `-D` and `-U` of `_FORTIFY_SOURCE` and
  `NDEBUG`, stack protection, and the firmware's `-fsigned-char
  -fno-strict-aliasing`. It leaves out what names the target or the app's tree:
  `--target`, `--sysroot`, the `-m` flags, include paths, and the other defines.
  It adds `-fno-math-errno` when the release's target implies it, as Android's does

Before it compiles, it has the release's compiler and the lane's command print
their macros, and refuses to run unless `_FORTIFY_SOURCE`, `NDEBUG`, math errno,
char signedness, and `__OPTIMIZE__` agree: a release that, say, dropped `-fsigned-char`
gets arm64's unsigned `char`, which an x86_64 build cannot reproduce. In
`android-ci.yml` the newest database is the dev APK's own, built with the profile
the job collected, as a release's is.

It asks ninja for the generated inputs of the suite's units, builds only those and
the test programs in `build.sim`, compiles with `ccache` when it is on the path,
and runs every case from the project root, for at most 30 minutes, its stderr
kept apart. The run fails unless the suite ends on its own with its summary (an
early exit or a signal leaves none), it ran as many cases as its test files hold
`OUT:` lines, its failed count equals the cases, by file and line, that printed a
failure, it holds no GMP memory at the end, and every failed case is in
`KNOWN_FAILURES`. A failed case prints one record for each wrong value; a known
case matches by file, its `IN:` and `OUT:` lines, and every mismatch across its
records, so upstream adding lines above it changes nothing and another wrong value
in the same case still fails. A known case that no longer fails as listed prints a
note. `R47_SUITE_LOG` and `R47_SUITE_STATUS` check a saved log without building.
`run_test_integrity_contract.sh` runs that check on seeded logs, a known failure
that passes and each way a log fails.

That run is x86_64. `R47_SUITE_TARGET=app` builds the suite for the release's own
target instead, arm64, so that the code under test is the code the app ships. It
keeps `--target`, `--sysroot`, and the `-m` flags; it takes the host's include
paths, `-m` flags, `WITH_PULSEAUDIO`, and `-pthread` out of the suite's units; it
puts the glue's GTK stand-ins (`r47zen/stubs`, and `android_mocks.h` with
`HOST_TOOL_BUILD`) and its clocks (`glib_clock.c`) where GTK was; and it links
static against the NDK's Bionic. It runs nothing. It packs the suite with what it
reads at run time into
`android/build/upstream-suite-app-target/upstream-suite-app-target.tar`, at their
paths in the project root: `res/testPgms/testPgms.bin`, `src/testSuite/tests`, and
`src/c47/items.h`, which the suite reads to resolve `ITM_` names.
`R47_SUITE_RUN=<suite>` runs a suite so unpacked from the project root and checks
it as above, building nothing. In `android-ci.yml` the build job builds the tar
after its x86_64 run, and `upstream-suite-arm64` runs it on an arm64 runner
([07](07-ci-and-release-workflow.md#upstream-suite-arm64)). A failure of the
x86_64 run fails the build job and stops the dev prerelease of that pair. The
arm64 build step continues on error; `upstream-suite-arm64` then has no suite to
run and fails, which turns `ci-required` red, but `publish-main-snapshot` waits
on neither, so the prerelease still publishes.

The only known failure is an ALGDEP case in `algdep_cov.txt`: with mini-gmp, Y,
the confidence it reports, is 13 where the case expects 10. Built with the full
GMP and the app's flags, the suite fails no case, so mini-gmp causes it; that it
is `mpz_sizeinbase`, exact in mini-gmp where GMP may answer one more, is read from
`algdep.c`, not isolated.

Seeded, it catches:

- a release compiled with `-U_FORTIFY_SOURCE`, or with `-D_FORTIFY_SOURCE=0`:
  about 80 to 90 cases near 1E6144 fail (`reToCx`, `xthRoot`, `lnbeta`, `10pow`, and
  others), a count that varies from run to run, as do the wrong values, such as
  6.4E+6137 where 0 is expected. Values that vary fit a read of memory the code
  did not set, which decNumber's `decFinalize` would make: read, not proved. So a
  pass here on glibc's `_FORTIFY_SOURCE` does not prove that Bionic's hides the
  same fault on the phone
- a release compiled without `-fsigned-char`: refused before it compiles
- an `mpz_fib_ui` off by one, in eight cases of `fib.txt`
- a list entry that does not exist, after the known failure: the suite exits
  early, with no summary
- the known case failing with another mismatch, before or after its own
- a summary that counts fewer cases than the test files hold, and a record the
  suite did not count

The other three names pass a wrong stand-in here. No core code calls
`mpz_nextprime`: its one use, in `prime.c`, is commented out. Every caller of
`longIntegerDivide2` (`mpz_div_2exp`) passes a value that is not negative, where
`fdiv` and `tdiv` agree. A `mpz_fits_uint_p` without its upper bound passes every
case. The calculator thread harness's "the stand-ins agree with GMP" case holds
those three instead.

What the x86_64 run cannot see: it builds against glibc, whose `_FORTIFY_SOURCE`
checks are not Bionic's, without arm64's `-mbranch-protection`, and with no fused
multiply-add and an x87 `long double` with a 64-bit mantissa, where arm64 has
fused multiply-add and a `long double` with a 113-bit one (the NDK's clang prints
both). A fault only arm64 code generation or Bionic shows passes it. The arm64 run
covers those, with two limits of its own: its libc and libm are the NDK's static
Bionic for the release's API level, not a device's `libc.so` and `libm.so`, and it
runs on a Linux kernel, not Android's.

What neither run sees: each links an executable, where the release links a shared
library with `--gc-sections` and its `--wrap` options, so ThinLTO may inline and
drop symbols the release keeps. Each runs on the suite's own HAL, not
`r47zen/hal`, and through the core's other `TESTSUITE_BUILD` branches (in
`prime.c`, `matrix.c`, `solve.c`, and others). The release links with CMake's
`-O2` and the lane with no `-O`, so both run ThinLTO's backend at level 2, lld's
default: read, not measured.

## Host CI Contracts

`bash scripts/android/run_workflow_contracts.sh` runs the host CI contracts in
one pass; its `CONTRACTS` array is the complete list, and the run fails on a
`run_*_contract.sh` beside it that neither `CONTRACTS` nor
`STAGED_TREE_CONTRACTS` names. The five in `STAGED_TREE_CONTRACTS`,
`run_hal_io_contract.sh`, `run_keypad_generation_contract.sh`,
`run_main_key_parity_contract.sh`, `run_softkey_capture_contract.sh`, and
`run_softkey_parity_contract.sh`, need
the staged native tree and run as steps of their own in `linux-ci.yml`. The rest
need no SDK, no staged tree, and no device, and finish in seconds, so they run as a
`pre-commit` hook, in the `python-contracts` job of `android-ci.yml` (which
`ci-required` depends on), and in `host-workload-regressions` of
`linux-ci.yml`. The last column says whether a contract executes the thing it
guards or proves itself on seeded fixtures (it can fail), or only reads text
(a rewrite that keeps the matched tokens can fool it).

| contract | locks | can fail on its own |
|---|---|---|
| `run_ci_contract_lib_meta_test.sh` | sourcing `scripts/lib/ci_contract.sh` stops a contract when `.github/workflows`, `.github/actions`, or `scripts/` holds none of its files, so no scan passes on nothing, and `workflow_grep` reads the composites too; the comment-safe helpers treat a commented directive as absent, and `strip_c_comments` blanks C, Kotlin, and Groovy comments while keeping the live code beside them; and `contract_pass_count` fails on a zero or non-numeric count, so a contract that ends with it fails when what it scans for is gone instead of holding of nothing | yes, fixtures |
| `run_common_lib_contract.sh` | no tracked script outside `scripts/lib` defines a function a lib file defines, a seeded copy refused first; `replace_if_different` leaves an unchanged file and its mtime alone and replaces a changed or missing one; `r47_fetch_upstream_commit`, against a scratch upstream, fetches through the `r47-c43-upstream` remote, points it at the URL given, does not fetch a commit already local, and fails on a commit the upstream lacks; `r47_default` reads a key set once and refuses a missing, empty, or repeated key and a missing file; `r47_android_sdk_root`, from a copy of the lib, takes the environment's SDK as set, refuses `ANDROID_HOME` and `ANDROID_SDK_ROOT` naming different SDKs, then reads an escaped `sdk.dir`, then a default install path, and refuses when none holds an SDK; `r47_staged_cpp_dir` honors `R47_ANDROID_STAGED_CPP_DIR` and has the right default; `build.gradle`'s `runtimeFontAssetNames` are `r47_font_asset_files`' fonts | yes, runs them |
| `run_ndk_resolution_contract.sh` | `resolve_android_ndk_version.sh`: a missing pinned NDK is fatal, never a silent fallback, and an SDK with no `ndk/` directory fails with the resolver's own message, not a silent exit under `pipefail` | yes, fake SDK trees |
| `run_release_abi_single_source_contract.sh` | no workflow, composite, or script passes `--expected-abis` or `--expected-apk-abis` a literal ABI, quoted or not; they read `R47_DEFAULT_ANDROID_ABI_FILTERS` | text |
| `run_core_source_list_contract.sh` | `r47_core_c47_sources` prints exactly the files a fixture `meson.build`'s `c47_src` lists, and fails on a listed file that is missing or no `c47_src`; no script globs `src/c47` for `*.c`, and the CMake list generator uses the helper | yes, a fixture tree |
| `run_actions_lock_coverage_contract.sh` | `.github/workflows/actions.lock` records every remote action each workflow runs, those of the local composites it calls included, every workflow is in it, and it names no other, offline, as `gh actions-lock --verify-local` would, through `actions_lock.py coverage`; seeded with the never-run `setup-android` entries, the checkout entries, and a workflow left out, and with a fixture tree whose only remote action sits two local composites deep | yes, seeded lockfiles and a fixture tree |
| `run_actions_lock_identity_contract.sh` | `scripts/android/check_actions_lock_identity.sh`, as plain files and on a staged lockfile: a commit bump, a rename, and a new action pass; a new `repo_id` under the same name and a new `owner_id` under the same `repo_id` fail unless a message names the move with `Action-Identity-Moved:`; a lockfile it reads no identity from and a missing file exit 2; the tracked lockfile against itself passes | yes, runs it on seeded lockfiles |
| `run_native_hardening_imports_contract.sh` | `check_native_hardening.sh`, run on a host-built library, passes its `__stack_chk_fail` and `__*_chk` import lines when the library is built with `-fstack-protector-strong -D_FORTIFY_SOURCE=2` and fails both when it is built with neither; the host library fails the script's Android checks either way, so only those lines are compared | yes, fixture libraries |
| `run_native_exports_contract.sh` | `check_native_exports.sh` passes a host-built library linked with the app's `r47zen/exports.map`, which defines a helper, a global, and a `CalculatorEngine` `Java_` function and keeps `JNI_OnLoad` and a `ProgramLoadTestBridge` `Java_` function exported and the `CalculatorEngine` one local, and fails the same sources linked without the map, naming the helper, and a library exporting a `CalculatorEngine` native by name; the app's CMakeLists links the map, `check_native_hardening.sh` runs the check, and the map keeps exactly `JNI_OnLoad` and the bridge's prefix global | yes, fixture libraries |
| `run_native_stand_ins_contract.sh` | the glue's stand-ins, built with the host `cc` under AddressSanitizer and UBSan with `android_mocks.h` forced into the unit and the app's mini-gmp linked, give what GMP and glibc give: `mpz_fits_uint_p` at and past 2^32, `mpz_div_2exp` of a negative value, `mpz_nextprime`, `mpz_fib_ui`, and an `execinfo.h` `backtrace_symbols` array whose second entry reads | yes, boundary values computed apart |
| `run_legacy_printf_contract.sh` | `r47zen/legacy_printf.c`, built with the host `cc` under AddressSanitizer and UBSan, formats as glibc's `vsnprintf` does, result, text, and truncation alike, at each buffer size from 0 to 80, on formats carrying the core's glyph bytes and every conversion and length the core uses; refuses `%n` and a positional argument; and takes only a format with a byte over 0x7f; the app's CMakeLists wraps all eight `sprintf` and `snprintf` entries, the glue lists the file, and each v-form wrapper leaves an ASCII format, and every call from API 28, to the platform | yes, a host-built formatter |
| `run_native_test_seams_contract.sh` | `check_native_test_seams.sh` passes a clean library and fails one defining a host seam a glue header declares, a `ProgramLoadTestBridge` JNI function, or file-local `r47_test_bridge_` state, which nothing exports; a stripped library and headers that declare no seam fail too, since nothing was compared; `android-ci.yml` runs it on the shipped-shape `x86_64` library before it is stripped | yes, built libraries |
| `run_shipped_symbols_contract.sh` | `check_shipped_symbols.sh` passes a library with no test entry point and fails one exporting a `ProgramLoadTestBridge` JNI function, an `r47_test_bridge_` function, or `main`, built here with the host `cc`; `collect_packaging_evidence.sh` runs it on every library of the APK and the bundle | yes, built libraries |
| `run_core_source_archive_contract.sh` | `archive_core_source.sh`, on a fixture repository over `file://`, archives the commit asked, not the tip, under `c47-<commit>/` with the tree's files and without `docs/`, and refuses a short hash and an absent commit, leaving no file; `package-core-source` archives the commit `resolve-upstream-core` resolved, and the production publish needs it, checks the archive's top directory, attaches, attests, and verifies it, and keeps it in a re-cut; the dev publish archives the resolved commit, refuses a build naming another, and attaches it; each wiring check fails its seed | yes, fixture repository |
| `run_shipped_build_smoke_contract.sh` | `run_shipped_build_smoke.sh` against a fake `adb`: passes a launch that stays up and a crash buffer naming only another package, and fails a Java exception or a native tombstone naming the package, a process that died or restarted, a refused install, and a launch without `Status: ok`; and in each lane, `collect-release-pgo-profile` with `build-production-release-bundle` and `verify-production-release`, and `collect-pgo-profile` with `android-build-test-package` and `android-tests`, the profile job calls `collect-pgo-profile.yml`, which collects through `build_android.sh --pgo-profile-only` and outputs its profile's artifact ID, and the build and test jobs each need it, download that profile by artifact ID, set `R47_PGO_PROFILE_PATH` for the whole job with no step override, and collect no profile of their own; the build job builds through `build_android.sh`, and the test job builds the smoke APK with no R8 or test-bridge override and runs the smoke, each wiring check failing its seed in each lane. The check that the build consumed the profile is `build_android.sh`'s own, on the release compile database | yes, a fake `adb` |
| `run_evidence_abi_contract.sh` | `collect_packaging_evidence.sh` refuses to run without `--expected-abis`, and on a fixture bundle passes the expected ABI and fails a missing or an extra one, so the AAB's `base/lib/` is checked as the APK's `lib/` is | yes, a fixture bundle |
| `run_host_tools_record_contract.sh` | `describe_host_tools.sh`, on fake tools alone on its PATH, prints `meson <v> ninja <v> <gcc or clang> <v> <libfreetype6 or freetype2> <v>` with each version cut to the evidence's text characters, names clang, falls back to pkg-config without dpkg, and prints `absent` for a missing tool; both build jobs record it, both signing paths pass it, and `collect_packaging_evidence.sh` writes `host_tools` and refuses another shape | yes, fake tools |
| `run_published_artifacts_verifier_contract.sh` | `verify_published_release_artifacts.sh` accepts a valid release and rejects tampered bytes, a wrong version, a leaked ABI, a wrong signing mode, an unsigned APK, a release with no `host_tools` record, signer mismatches, and a signed release checked with no pin or a malformed one, each on the check named for it; the tracked release and prerelease signer pins are 64 hex digits each, the README states both, the release workflow passes the release pin, and `sign-dev-prerelease` holds the dev APK to the prerelease pin | yes, synthetic evidence |
| `run_previous_release_contract.sh` | `resolve_previous_release.sh` counts from the newest published counter release, names its tag and version, and skips drafts, prereleases, date-scheme codes, and quoted lines | yes, synthetic releases list |
| `run_next_release_contract.sh` | `check_next_release.sh`, on a scratch repository whose previous release is 0.1.14 with code 3 and a bare remote holding its tags, passes 0.1.15 with code 4 and prints the release job's outputs, passes a re-cut of 0.1.14, and refuses each version case of page 12's refusal table with that page's message: a typed confirmation that is not the file, a code that is no number, 0, a date, one above the cap, or 2^64 + 4, which bash's arithmetic reads as 4; a name that is not `major.minor.patch`; a code that is not the previous plus one; a MINOR step with no feature; a re-cut sent to Play or under a new version; a tag that exists or a remote it cannot reach; and evidence that is missing, doubled, or lacks the certificate or the commit. `--warn` lists both problems of a wrong code and version and passes a good file; a first release must be code 1; `--fetch`, through a stand-in `gh`, fills both files, and a `gh` that fails exits 2 with no problem listed | yes, fixture repositories and a stand-in `gh` |
| `run_dev_build_decision_contract.sh` | `decide_dev_build.sh`, over a table of push, schedule, dispatch, and pull-request runs on `main`, another branch, and a pull-request ref, with APK counts of 0, 1, 3, garbage, and none: a dispatch builds whatever the count, a pair whose `-dev` release carries an APK is skipped, 0 or no count builds, and only a build on `main` from a push, the schedule, or a dispatch publishes. The dev build is `<version>-<run>.<attempt>` with the run number as its code, and a version name that is not `major.minor.patch` is refused | yes, a fixture defaults file |
| `run_dev_release_prune_contract.sh` | `select_dev_releases_to_prune.sh`, fed a release list out of order with a production release, a full release whose tag ends in `-dev`, a pre-release that is not `-dev`, and seven `-dev` pre-releases from 1 to 30 days old, keeps the newest 3 by `publishedAt` whatever their age and the rest within 7 days, deletes the others, and lists no other release; a longer TTL or a larger keep deletes nothing more, and `keep_min` 0, a word for a number, and a date `jq` cannot read are refused | yes, a fixture release list |
| `run_version_naming_contract.sh` | `check_release_version.sh` takes the MINOR step with PATCH 0 when a `feat` commit, one with a `!`, or one with no type changed `android/app/src/main/` since the previous release, and the PATCH step when fixes and other types alone changed it, a feature outside it or one reverted before the release did, or it is unchanged, drops a pre-release suffix as npm semver's `inc()` does, and refuses a malformed, skipped, or repeated version; `read_upstream_version.sh` prints `VERSION1` only when upstream's tag of that name, annotated or lightweight, points at the core commit, and nothing for a commit past the release, a remote it cannot read, no commit, a missing file, or a malformed define; `resolve_android_artifact_metadata.sh` names files `r47zen_<version>_<upstream8>_<android8>`, titles a dev release with the same stem, and keeps the commit-only dev tag; each of the README's two Obtainium link filters selects only its own app's APK name, and its version regexes cut the version out of the dev title and out of the production tag `r47zen-v<version>` that `android-release.yml` cuts | yes, seeded git repositories |
| `run_production_signing_scope_contract.sh` | each signing key is named only by its signing job, and the Play upload identity only by `upload-to-play`, with no stored service-account key | yes, fixtures |
| `run_docs_lint_contract.sh` | `scripts/docs/run_docs_lint.sh` fails with its own report on seeded failures of every check: a broken link, with a title or by reference too, and a tree whose links all broke, a dead path, in parentheses too, a dead page in a code span, a non-ASCII byte, a pointer into the git-ignored maintainer directory, a `CLAUDE.md` that imports nothing, an `AGENTS.md` rule that links no page and a rule list it reads as empty, a dead anchor, a workflow no page lists, a test named only inside a longer name, and a lint check 10 does not number, a British spelling, and a private tracker ID of each shape, for the zone table a file in a directory no row owns, a row naming a deleted file, a path two rows own, and an empty table, and for the page index and the temperature table a page the index leaves out, a new page with no temperature, a row for a page that does not exist, a temperature none of hot, warm, and cold, and an index it reads as empty, and a word that states what the tree was, on a page and in a comment; passes the clean tree; and exits 2 in a copy that is not a git checkout | yes, a copy of the tracked tree as a git repository |
| `run_packaging_abis_contract.sh` | `resolve_packaging_expected_abis` in `scripts/lib/android_abis.sh`, which `build_android.sh`'s packaging and PGO checks read, expects the ABIs Gradle builds: `R47_VERIFY_PACKAGING_ABIS`, else a non-empty `r47.abiFilters` override, else `R47_DEFAULT_ANDROID_ABI_FILTERS`, with an empty override falling to that key; it refuses a defaults file whose key is missing or empty | yes, fixture defaults files |
| `run_green_ci_pair_contract.sh` | `require_green_ci_pair.sh` passes a `-dev` release with an APK and fails one without, an empty answer, a missing tag, and a short commit, and passes with a warning under `--warn-only`; `android-release.yml`'s build needs `require-green-ci`, which reads the release and warns only in a dry run | yes, fixtures |
| `run_stale_release_assets_contract.sh` | `stale_release_assets.sh` lists the first cut's four files on a tag holding both cuts, nothing on one holding only the new, and nothing (and fails) when an uploaded file is missing; `publish-production-release` deletes what it lists after the upload, only on `allow_overwrite` | yes, fixtures |
| `run_dependency_verification_contract.sh` | `android/gradle/verification-metadata.xml` exists, verifies metadata with SHA-256 checksums, and holds the build classpath's kotlin-stdlib; no `gradle.properties` entry, workflow, or script loosens verification, and only `update_dependency_verification.sh` writes the file | file check |
| `run_compliance_assets_contract.sh` | `check_compliance_assets.sh` passes an unpacked artifact carrying `COPYING`, `LICENSE.txt`, `SOURCE`, and `THIRD-PARTY.spdx.json`, and fails one lacking any, or holding it empty, writing none in its place, or whose inventory places a Google module on Maven Central; `collect_packaging_evidence.sh` calls it for the APK and the AAB and writes no compliance file of its own | yes, fixtures |
| `run_log_upload_contract.sh` | every workflow job that tees a log into `ci-artifacts/logs` has an `if: always()` upload step whose path names something under `ci-artifacts/logs`, and at least one job tees one; it does not check that each teed file is in that path | yes, fixture |
| `run_release_dry_run_contract.sh` | `android-release.yml`'s `dry_run` is off by default; `resolve-release-inputs` resolves its `mode` through `resolve_release_mode.sh`; `publish-production-release` and `upload-to-play` take `always()` and require each of their needs to have succeeded, since a real release skips their ancestor `sign-dry-run`; `sign-dry-run` binds no environment, secret, or Play variable; a real release is held to the tracked signer pin. Which jobs each mode runs is `test_release_mode_contract.py`'s | yes, fixtures |
| `run_signing_isolation_contract.sh` | no job that names a signing key or the Play upload identity, reads every secret (`toJSON(secrets)`, `secrets[...]`, `secrets: inherit`), binds the `production-release` or `play-upload` environment, or holds a write-scoped token, builds or runs upstream code, uses an action off its allowlist (so none restores an Actions cache), or pastes a `${{ }}` expression into its run script; `setup-signing-tools` uses only `setup-android` | yes, fixtures |
| `run_release_provenance_contract.sh` | `publish-production-release` attests and verifies SLSA provenance for the APK, the AAB, and both packaging-evidence zips with `actions/attest`, with the permissions that needs, and attests the APK's `THIRD-PARTY.spdx.json` for the APK and the AAB with `sbom-path` and verifies it with the SPDX 2.3 predicate type; live lines only, so a commented-out step fails it, and no attest or verify step takes an `if:` or `continue-on-error` (seeded on two steps) | text |
| `run_privileged_remote_script_contract.sh` | no workflow, composite, or script feeds a network fetch to a shell or an interpreter, through a pipe, `-c "$(...)"`, or `<(...)`; the pattern proves each form on seeds first | text, seeded pattern |
| `run_llvm_toolchain_install_contract.sh` | every user of `llvm-config-<major>` installs `llvm-<major>`, which ships `llvm-profdata`, and at least one file uses it; live lines only | text |
| `run_build_deps_single_source_contract.sh` | Linux build dependencies come only from `install_linux_build_deps.sh`; live lines only | text |
| `run_toolchain_pin_coherence_contract.sh` | the documentary Gradle and AGP pins in `r47-defaults.properties` match the wrapper and the version catalog, and the release-notes links on [09-official-references.md](09-official-references.md) name the same AGP line and Gradle version | text |
| `run_build_jdk_pin_coherence_contract.sh` | the Gradle toolchain, every `setup-java`, and the doctor read the build JDK pin: the pin is read into `buildJdkVersion` once and never reassigned, every `JavaLanguageVersion.of` takes it, and no `jvmToolchain` sets a second one; live code only | yes, seeded copies of the Gradle file and of the build script's doctor call |
| `run_gradle_properties_contract.sh` | `knownR47Properties` in `android/app/build.gradle` is the one list of `r47.*` Gradle properties: every listed name is read there, every name read there is listed, and every `-Pr47.*` a tracked script or workflow passes is listed, each direction on a seeded copy first | yes, seeded copies |
| `run_action_pin_consistency_contract.sh` | one SHA and tag per action, shfmt, shellcheck, actionlint, zizmor, ruff, uv (version and checksum), and Python pinned alike in CI, pre-commit, `uv.lock`, and `pyproject.toml`, no `-latest` runner label, and Dependabot's `github-actions` entry scans `/.github/actions/*` (see [07](07-ci-and-release-workflow.md#pins-that-live-in-more-than-one-file)) | yes, fixtures |
| `run_setup_android_packages_contract.sh` | every `setup-android` use passes explicit `packages:` without the legacy `tools` package, and there is at least one use | text |
| `run_setup_android_composite_contract.sh` | SDK setup lives only in the composite, its actions are SHA-pinned on live lines, each cache key covers every input its install step reads, the composite saves its cache itself with `actions/cache/save` (never `actions/cache`, which saves after the job's upstream steps), and each save names its restore's paths and key; no composite uses `actions/cache`; `android-release.yml` saves no cache and builds xlsxio with `cache: 'false'`, and each local reusable workflow it calls uses no `actions/cache` and turns its xlsxio cache off for `release: true`, which every release job calling it passes; the xlsxio recipe is spelled only in `scripts/android/build_xlsxio.sh`, which the composite and `build_android.sh` both run, and each xlsxio cache key hashes it | yes, cache-key and save fixtures |
| `run_gradle_cache_contract.sh` | every job that runs `setup-gradle` sets `cache-provider: external`, restores `~/.gradle` on a key whose `hashFiles` patterns match every tracked Gradle build input under `android/`, and saves it gated on that restore's miss under the same path and primary key; no `setup-java` step takes a `cache:` input; `android-release.yml` caches no Gradle User Home (see [07](07-ci-and-release-workflow.md#gradle-cache)) | yes, seeded workflow fixtures |
| `run_bridge_tsan_lane_contract.sh` | the TSan lane keeps `halt_on_error=1` and upstream-only suppressions (see above) | yes, fixtures |
| `run_lock_free_signal_atomicity_contract.sh` | the lock-free signals (`packedDisplayGeneration`, `publishedKeypadGeneration`, `requestedKeypadMode`, `fileRequest`) are defined C11 atomics, never plain `volatile`, comments aside, and every use in the glue is an `atomic_*(&signal, ...)` call | yes, fixtures |
| `run_mini_gmp_accounting_contract.sh` | the shipped mini-gmp hands the GMP accounting hooks the size of every block it frees or reallocates, so the count returns to zero (`scripts/android/mini_gmp_accounting_contract_test.c`) | yes, compiles and runs a C test under AddressSanitizer and UBSan, after it fails on a copy whose free passes size 0 |
| `run_core_label_copy_contract.sh` | a core-encoded keypad label copied into a fixed buffer is cut between glyphs, never after a lead byte (`scripts/android/core_label_copy_contract_test.c` against `core_label.h`), and `keypad_scene.c` copies core labels only through `r47_copy_core_label` | yes, compiles and runs a C test; seeded line |
| `run_program_load_bridge_default_contract.sh` | the program-load test bridge defaults off, in `build.gradle` and in `CMakeLists.txt` when Gradle passes nothing, and the release workflow never turns it on; the test host activity (`r47.includeInstrumentationHost`) defaults off and `build-production-release-bundle` never turns it on; live code only | text |
| `run_test_integrity_contract.sh` | the workload fixture-exit policy, the mutation spot-check, the connected lane's zero-test count, which skips a class whose `@SdkSuppress` floor the device is below and still fails one at its floor or with none that runs nothing, its per-selection timeout and the device log and bug report a timed-out selection keeps, and that its selections are exactly the androidTest classes on disk (see above); and `coverage_gate.sh`'s verdicts on seeded Kover reports: it passes one above the floor and fails a total below it, a seam with a missed line, a missing seam, a seam with no covered line, a report with no LINE counter, and a LINE counter without its missed count, and exits 2 on a missing report; and the upstream suite's check on seeded logs: it passes the known failure and a clean log, and fails a signal's status, a missing summary, too few cases, the known case with another value, GMP memory left over, and a failed count no record backs | yes, runs them; the selection check on a seeded tree first |
| `run_detekt_baseline_contract.sh` | `scripts/android/run_detekt.sh` run in a sandbox with seeded baselines and a fake `gradlew`: a baseline entry the code no longer has, a new finding, and a baseline file it does not compare each fail, the clean case passes, every run restores the committed baselines, and the extra arguments reach both Gradle runs with the test build type pinned to debug | yes, runs it on seeded baselines |
| `run_privacy_policy_single_source_contract.sh` | the privacy policy is one tracked file, `android/app/src/main/assets/privacy-policy.html`: it keeps its "Privacy Policy" title and heading and its Last updated date, `SettingsActivity` opens it, and `privacy-policy-pages.yml` copies it into the Pages site and names it in its push filter; and while the policy says no data is sent, the manifest opts the license and notice WebView out of its provider's metrics upload (`android.webkit.WebView.MetricsOptOut`) | text |
| `run_manual_site_contract.sh` | `scripts/docs/prepare_manual_site.sh` builds on a first run, a change to any input, or a new TeX image, stops on a scheduled run with current inputs, republishes the live PDF on any other event, fails on a failed build, an empty, cut-short, or non-PDF file, or a moved input, deploys nothing from a failed scheduled run and republishes from any other, publishes only the PDF and `VERSION`, and runs with no network or token; a stub that honors the mounts and overwrites the running script in place changes nothing the host runs, since only `docs/` (read-write) and `res/` (read-only) are mounted; `check_manual_artifact.sh` refuses an extra file, a symbolic link, a non-PDF, and a malformed `VERSION`; the workflow holds no write to the repository, keeps its nightly run, deploys the policy after a failed manual job, and deploys only from `main`; the app opens the URL the workflow publishes | yes, a seeded tree, a stub `docker`, and a directory as the live site |
| `run_pages_home_contract.sh` | `scripts/docs/stage_pages_home.sh` stages `android/site/index.html` and `android/app/icon-source/r47zen.svg` unchanged beside the policy, the manual, and a stand-in for each screen, and refuses a link into the site that names no staged file, a tag split across lines included, one that climbs out of the site or starts at the host's root, a resource from another origin, an http, protocol-relative, javascript, or unquoted link, a script, an event handler, a page without its Content-Security-Policy, and an icon that holds a script, while it passes a dead link inside an HTML comment; the `build` job stages the page after the manual, the policy, and the checked screens, and the push filter names the page, the icon, and the script; while the page says the app collects no personal data and requests no Internet permission, the privacy policy says it too | yes, seeded pages and a seeded site |
| `run_site_screens_contract.sh` | `scripts/site-screens/scenes.txt`, the scenes `site_screens.c` implements, and the screens `android/site/index.html` shows are one set, and the page shows the device; `site_screen_svg.c`, compiled alone with warnings as errors, writes five seeded bitmaps (empty, full, a hashed fill, a checkerboard, and blocks that repeat down the rows) that an awk decoder reads back pixel for pixel, and `check_screens_artifact.sh` passes each; it refuses a missing or an extra file, a symbolic link, a directory, a second line, a file over its size cap, a script, an event handler, another element, and a path command but M, h, v, and z, and in the device a script, an image, an event handler, a second style, the style moved off the root, or a window that holds no screen; `compose_device_svg.sh` refuses a device with no LCD window or two, and a screen not in the writer's shape; `render_site_screens.sh` draws the device through `SiteDeviceSvgTest` and `compose_device_svg.sh`; `fetch_live_screens.sh` copies the live files, the device's included, and fails when one is missing; the `screens` job holds no write permission or secret, renders with `render_site_screens.sh`, falls back to the live screens only when the render does not succeed, and uploads and reports ready only with one of the two; the `build` job checks the screens it downloaded before staging the home page and runs only when they are ready; the push filter names `scripts/site-screens/**`. It builds no core, so whether a scene still draws what its caption says shows only in a render | yes, compiles and runs a C driver; seeded artifacts and a directory as the live site |
| `run_commit_message_contract.sh` | `scripts/docs/check_commit_message.sh` accepts and rejects seeded messages on both sides of each commit rule it holds, for a message file and for `--range`, and exits 2, could not check, on a range git cannot read and on one that holds no commit | yes, seeded messages and a scratch repository |
| `run_host_core_build_contract.sh` | `r47_host_core_flags` reads a fixture `CMakeLists.txt`'s standard, definitions, `-f` flags, forced include, and include directories in order, leaving out a call inside an `if()`, a generator expression, and `R47_SOFTKEY_CAPTURE_REQUIRED`, and fails on an option it does not sort, a variable with no host value, and a missing block; `r47_host_core_sources` reads `DEC_SOURCES` and fails on a missing file; the app's `CMakeLists.txt` reads with its language flags; no tracked shell or Python script outside `scripts/lib` spells `-DCALCMODEL=` or names three decNumber sources, but `run_upstream_suite_android_config.py` | yes, fixtures |
| `run_glue_sources_contract.sh` | `r47zen/glue_sources.txt` lists every glue `.c` but the program-load test bridge, each listed file exists, and no build file names three or more glue sources by hand | yes, a seeded hand list |
| `run_build_metadata_reader_contract.sh` | `read_build_metadata.sh` prints the real values of a release's and a dev build's `BUILD-METADATA.txt`, refuses without evaluating a value of the wrong shape, a key that is missing or given twice, and an unknown kind; `collect_packaging_evidence.sh`, run on a fixture bundle, writes an `upstream_version` the reader takes, the empty one of a core with no release tag included, and refuses one of another shape; and no workflow reads that file with a bare `sed` | yes, hostile values that would run a command, a fixture bundle built with `cc` and `zip`, and a seeded bare read |
| `run_core_language_flags_contract.sh` | `CMakeLists.txt` and `collect_host_pgo_profile.sh` compile the core with `-fsigned-char -fno-strict-aliasing`, both firmware cross files still hold them, every other `-f` flag in their c_args and in the `dmcp_cargs` of their `meson.build` is one the contract lists as code layout, and `CMakeLists.txt` never names the opposite flag; comments do not count. The collector's `check-cflags` step, in `host_pgo_steps.py`, passes a seeded compile database with `-O3` and both flags and fails one without any of the three. With no hydrated core it checks the copies and its reader, and `linux-ci.yml` runs it again on the synced `src` | yes, a seeded cross file |
| `run_jni_surface_check_contract.sh` | `check_jni_surface.sh`, which `collect_packaging_evidence.sh` runs over every signed APK, fails a dex that lost a registered native, a native flag, a `bindMethod` callback, a callback signature, or the `CalculatorEngine` class name | yes, fixtures built from the C sources' names |
| `run_upstream_hal_contract.sh` | read by `upstream_hal_scan.py`: upstream's functions outside DMCP-only code that sleep, by calling `sys_sleep` or a function of their own file that does, to a fixed point, are exactly `mainLoop`, `fnPause`, and `goToSleepForMs`, the idle main loop and a program's pause that `calculatorAtRest` in `hal/keys.c` assumes, so a new one fails until someone reads it; a service could otherwise run inside a computation. It also hashes what the hand copy in `hal/keys.c` follows, with comments and spacing left out: upstream's `src/c47-gtk/hal/keys.c`, `src/c47/hal/keys.h`, and the key loop, poll, and ring-buffer functions it lists, a definition whose heads `#if` branches choose between included, so a change there fails until someone reads it; and every core function `hal/keys.c` calls must be hashed or named in `CALLED_UNREAD` with why. A hash is a freshness guard, not an oracle; the calculator thread harness tests the behavior. With no argument, a clone with no hydrated core checks only the checkers, which is all the `run_workflow_contracts.sh` group sees in `linux-ci.yml`, since it runs before the sync; a later step of the host lane names `src`, and a named core that is absent fails | yes, a seeded caller, one through a function of its file, and a DMCP-only one, a seeded comment, a seeded statement, a function that is gone, heads split by `#if`, and a seeded core call |
| `run_embedded_python_contract.sh` | no script, workflow, or composite action embeds a Python program: Python reading its program from stdin, through a `-` operand, a heredoc, or a pipe ending the line before, and a `-c` string whose quote ends its line, each fail; a one-line `-c` passes | yes, fixtures: each form seeded, and a clean fixture of the allowed ones |
| `run_quiet_grep_pipeline_contract.sh` | no script, workflow, or composite action pipes a command into `grep -q`: grep exits at its first match, the command feeding it dies of SIGPIPE, and under `pipefail` the match reads as a miss, so the output is captured first and matched with `<<<` | yes, fixtures |
| `run_upstream_sync_contract.sh` | `upstream.sh sync` never writes a path this repo owns: tracked edits, staged and not, survive a sync with and without `--force`, and upstream's `AGENTS.md` never lands; a forward sync writes the changed files with the current time, keeps an unchanged file's mtime, and removes what the commit no longer holds, and a backward sync brings it back; it refuses, writing nothing, to overwrite a hydrated file edited since the last sync or a file of yours where the commit adds one, unless `--force`, and a path a build rewrites is not an edit; `--if-missing`, the build's sync, skips a hydrated tree only when the last complete sync wrote the resolved commit, and syncs one at another commit or with no record; a sync stopped halfway leaves the tracked tree clean and the lock unwritten, and the next sync completes it without `--force`; export-ignore'd files stay out and an executable keeps its bit. `hydrate_submodules.sh` leaves a submodule already at its commit alone, offline, with its edits, and a failed fetch keeps the old checkout. `upstream.sh verify-restore-boundary` passes on a root the restore set covers, and fails on a tracked root file the set misses and when git cannot list the tracked files; and a direct Gradle build missing an upstream path, `prepare_native_build_inputs.sh`, hydrates the resolved commit through the sync, so the record names that commit, and refuses to label the staged core with a commit other than the recorded one | yes, runs both against a throwaway `file://` upstream and submodule and a throwaway copy of this repo |

"Text" contracts are a floor: they catch the drift they name, and a later
edit that keeps the matched tokens can pass them. Prefer an executing check
when one of them guards something that matters.

## Which Lane To Run First

The smallest lane that covers a change, by what the change touches.
[07](07-ci-and-release-workflow.md#local-reproduction-map) maps a red CI lane
to the local command that reproduces it, with the release-path Gradle
properties.

- host or cache trouble before a build: run
  `./scripts/android/build_android.sh --doctor`
- Kotlin change: run `cd android && ./gradlew :app:testDebugUnitTest lint`,
  then `bash ./scripts/r47_contracts/run_contract_suite.sh`, whose derivers
  read Kotlin sources. With the staged tree current,
  `./scripts/android/build_android.sh --android-only` builds the app and
  refuses a stale tree
- geometry or label-policy change rooted in `scripts/r47_contracts/`: run the
  grouped contract-script lane first
- Robolectric, release-test-helper, or runtime-seam change: run
  `:app:testReleaseUnitTest` on the release path, as 07's map gives it
- instrumentation, SAF, `READP`, redraw-gate, PROGRAMS fixture, or Activity
  Result change: run `scripts/android/run_connected_android_tests.sh` on an
  emulator with the `R47_CONNECTED_ANDROID_TEST_*` variables it requires. It
  passes `-Pr47.includeInstrumentationHost=true` and
  `-Pr47.includeProgramLoadTestBridge=true`, without which the tests that call
  `ProgramLoadTestBridge` cannot run, and runs each class as a selection of its
  own. A release-path run needs all four `R47_PRERELEASE_*` inputs, which any
  keystore satisfies, and on an `x86_64` emulator
  `R47_CONNECTED_ANDROID_TEST_ABI_FILTERS=arm64-v8a,x86_64`. A change to
  background save, Settings return, or packed-LCD lifecycle preservation must
  pass `DisplayLifecycleInstrumentedTest` there
- calculator thread, key buffer, service queue, or keypad publish change: run
  `build_calculator_thread_harness.sh`, then
  `scripts/workload-regressions/build_bridge_tsan_harness.sh`
- JNI, HAL, CMake, or packaging change: run
  `./scripts/android/build_android.sh`; for local packaging evidence,
  `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --verify-packaging`
- 16 KB runtime proof on a connected target: run
  `bash ./scripts/android/run_16kb_runtime_smoke.sh`
- root core or generator change: run `make test`, then
  `./scripts/android/build_android.sh`;
  [01](01-build-and-source-layout.md#local-start-to-end-pipeline) says how to
  put the pinned `xlsxio_xlsx2csv` on `PATH`
- sync allowlist, restore-boundary, or upstream overlay contract change: run
  `bash ./scripts/upstream-sync/upstream.sh verify-restore-boundary`, then a
  full build, which re-stages the metadata and fails when an
  [app-module path](01-build-and-source-layout.md#canonical-versus-staged-native-inputs)
  is present
- pause, wait, or progress change: run
  `scripts/workload-regressions/run_workload_regressions.sh`
- host-core PGO collector, or a change to how a build consumes its profile: run
  `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --run-sim-tests --collect-host-pgo`,
  which fails unless the release library's compile database records the profile
- staged-native, simulator, or CI-critical verification change: run
  `./scripts/android/build_android.sh --run-sim-tests`
- GMP name, mini-gmp, or native compile flag change: after a release build
  (`R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh`), run
  `bash scripts/workload-regressions/run_upstream_suite_android_config.sh`
- workflow change: run `bash scripts/android/run_workflow_contracts.sh`, and
  hold the change to [07's rules](07-ci-and-release-workflow.md#ci-change-rules)
- release identity, signing, or packaging change: run
  `bash scripts/android/run_workflow_contracts.sh`, lint,
  `:app:testDebugUnitTest`, `:app:assembleDebugAndroidTest`,
  and `R47_RELEASE_CHANNEL=prod ./scripts/android/build_android.sh --run-sim-tests --collect-host-pgo`,
  which builds the release APK and bundle with the profile it collects, then
  collect packaging evidence when the release artifact contract moves

## Contract Change Rules

- Update the owning contract file and the owning verification surface in the
  same change.
- Keep generated or exported manifest values such as metadata length and
  labels-per-key aligned across the producer and decoder.
- Treat `ProgramLoadTestBridge.kt` and `jni_program_load_test.c` as a paired
  instrumentation seam.
- When a geometry rule changes, update both the checked-in Python payload logic
  and the Kotlin owner or parity tests that consume it.
- Do not claim a contract change is safe until the smallest relevant local lane
  and the matching CI lane are both identified.
