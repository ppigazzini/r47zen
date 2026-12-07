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
| keypad scene export manifest and decoder | `KeypadSnapshot`, exported keypad fixtures, `keypad_scene.c` | `KeypadFixtureContractTest.kt`, `KeypadSnapshotDecoderTest.kt`, `KeypadSnapshotDecoderPropertyTest.kt`, `KeypadSnapshotRefreshGateTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| softkeys against what upstream's softkey code draws | the staged `softmenus.c`, `keypad_scene.c`, `softkey_capture.c` | `scripts/android/run_softkey_parity_contract.sh`, which fails on its enforced classes only and counts the rest | the script after a full build, or `host-workload-regressions` in `linux-ci.yml` |
| main-key labels against what upstream's GTK caption code shows | `keypad_scene.c`, upstream's `src/c47-gtk/gtkGui.c` | `scripts/android/run_main_key_parity_contract.sh`, which fails on a difference no class explains and counts the rest | the script after a full build, or `host-workload-regressions` in `linux-ci.yml` |
| the softkey capture: what it records of upstream's softkey draw, and which fills take a key out of it | `softkey_capture.c`, `softkey_capture_redirect.h`, `hal/lcd.c`, the staged `softmenus.c` | `scripts/android/run_softkey_capture_contract.sh` on synthetic draws, the capture classes of `run_softkey_parity_contract.sh` on upstream's own, and the fill reports in `run_keypad_generation_contract.sh` | the first script after a full build, then the parity lane; `host-workload-regressions` in `linux-ci.yml` runs all three |
| exported keypad fixtures against the core of today | `android/app/src/test/resources/keypad-fixtures/`, the staged core, `keypad_scene.c` | `scripts/keypad-fixtures/report_keypad_fixture_drift.sh`, which compares through `report_keypad_fixture_drift.py`: it lists what drifted, up to 12 changes a scene, and fails on a failed export, a scene it cannot read, or drift with no upstream move, which it can tell apart only until upstream next moves after a re-export | the `android-ci.yml` build job, which marks the step and not the job, or the script after a full build; on drift, re-export with `export_upstream_keypad_fixtures.sh`, re-derive the keyboard-layout and font-policy goldens, which read the fixtures, once each move is root-caused, and run `:app:testDebugUnitTest`, which runs `KeypadTopLabelLayoutTest.kt` on the new scenes |
| rendered keypad and softkey semantics | `ReplicaKeypadLayout.kt`, `CalculatorKeyView.kt`, `CalculatorSoftkeyPainter.kt`, `SoftkeyMarks.kt`, `KeyRenderSpec.kt`, `ReplicaOverlayController.kt`, `KeypadLabelModes.kt`, `KeypadFonts.kt` | `CalculatorKeyViewRenderSpecTest.kt`, `CalculatorKeyViewFontSelectionTest.kt`, `ExportedKeypadFixtureRenderTest.kt`, `CalculatorSoftkeyPainterContractTest.kt`, `CalculatorSoftkeyPainterCanvasTest.kt`, `SoftkeyLabelCorpusTest.kt`, `SoftkeyTextContrastTest.kt`, `ReplicaOverlayGoldenTest.kt`, `ReplicaOverlayControllerLabelModeTest.kt`, `CalculatorKeyViewCanvasTest.kt`, `KeyRenderSpecSlotTest.kt`, `SoftkeyOverlayPainterTest.kt`, `ReplicaOverlayLayoutDirectionTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| the main screen against Google's accessibility checks, in every label mode | `ReplicaKeypadLayout.kt`, `CalculatorKeyView.kt`, `ReplicaOverlay.kt`, `KeySpeech.kt`, `MainActivity.kt`, `KeypadLabelModes.kt` | `AccessibilityChecksInstrumentedTest.kt` | the `android-tests` job of `android-ci.yml`, or `scripts/android/run_connected_android_tests.sh` on an emulator |
| physical keyboard: Android events to X11 keysyms, GTK's handler on the calculator thread, and first-key shell focus routing, and a mouse on the replica | `PhysicalKeyboardInput.kt`, `PhysicalKeyboardInputController.kt`, `pc_keyboard.c`, `hal/keys.c`, `ReplicaOverlay.kt` | `PcKeysTest.kt`, `test_physical_keyboard_contract.py`, the PC cases of `calculator_thread_harness.c`, `ReplicaOverlayVisualPolicyTest.kt`, `PhysicalKeyboardInputControllerTest.kt`, `ReplicaOverlayPointerInputTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.PcKeysTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayVisualPolicyTest`; `bash ./scripts/r47_contracts/run_contract_suite.sh`; `bash ./scripts/workload-regressions/build_calculator_thread_harness.sh` |
| calculator thread, key buffer, service queue, and display loop | `CalculatorEngine.kt`, `NativeDisplayRefreshLoop.kt`, `NativeKeypadSnapshotStore.kt`, `jni_lifecycle.c`, `jni_display.c`, `hal/keys.c`, `host_services.c`, `keypad_scene.c` | `build_calculator_thread_harness.sh`, `scripts/workload-regressions/build_bridge_tsan_harness.sh`, `NativeDisplayRefreshLoopTest.kt`, `KeyInputTest.kt`, `NativeKeypadSnapshotStoreTest.kt`, `GraphRedrawInstrumentedTest.kt`, `KeypadTouchInstrumentedTest.kt`, `run_workload_regressions.sh` | the two harnesses first, then the focused JVM tests, then the host workload lane when long runs moved |
| what `hal/keys.c` assumes about who sleeps (upstream's `sys_sleep` callers against `calculatorAtRest`) | `hal/keys.c`, upstream `src/c47/c47.c` and `src/c47/programming/input.c` | `run_upstream_hal_contract.sh` | `bash ./scripts/android/run_upstream_hal_contract.sh "$PWD/src"` after an upstream sync |
| developer performance HUD preference, configurable sample-window slider, snapshot transport, and shell visibility | `DeveloperPerformanceSnapshot.kt`, `NativeDisplayRefreshLoop.kt`, `MainActivityPreferenceController.kt`, `MainActivity.kt`, `ReplicaOverlay.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/strings.xml` | `NativeDisplayRefreshLoopTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `ReplicaOverlayGoldenTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.NativeDisplayRefreshLoopTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayGoldenTest` |
| graph LCD touch gate (proven `CM_GRAPH` path with `-MNU_PLOT_FUNC` and `-MNU_GRAPHS`), multi-touch pointer continuity, post-start continuation deadband for stationary-finger jitter, bounded queued-pan backlog capping (`<= 4.0f` normalized backlog per axis), bounded per-apply pan splitting (`<= 1.0f` normalized per native apply), widened pinch queue clamp (`0.4f..2.5f`), native oversized-input rejection, transactional finite graph-bounds commit checks (`+/-1.0e38f`), restore-time graph-bounds sanitization after `restoreCalc()`, and LCD graph-touch settings copy | `ReplicaOverlay.kt`, `MainActivityPreferenceController.kt`, `MainActivity.kt`, `GraphGestureAccumulator.kt`, `android/app/src/main/cpp/r47zen/jni_input.c`, `android/app/src/main/cpp/r47zen/jni_lifecycle.c`, `android/app/src/main/cpp/r47zen/jni_program_load_test.c`, `android/app/src/main/res/values/strings.xml` | `GraphGestureAccumulatorTest.kt`, `GraphGestureAccumulatorPropertyTest.kt`, `GraphGestureFlusherTest.kt`, `GraphTouchVisualPolicyTest.kt`, `LcdGestureRecognizerTest.kt`, `ReplicaOverlayGoldenTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `GraphTouchStressInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.GraphGestureAccumulatorTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayGoldenTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest && ./gradlew :app:assembleDebugAndroidTest :app:connectedDebugAndroidTest --tests io.github.ppigazzini.r47zen.GraphTouchStressInstrumentedTest` |
| stop delivery during long-running execution: `R/S` and `EXIT` on the FIFO, and what upstream's polls do with them | `hal/keys.c`, upstream `exitKeyWaiting` in `src/c47/c47Extensions/addons.c`, `runProgram` in `src/c47/programming/lblGtoXeq.c`, `fnPause` in `src/c47/programming/input.c`, `ProgramLoadTestBridge.kt`, `jni_program_load_test.c` | `calculator_thread_harness.c`, `scripts/workload-regressions/run_workload_regressions.sh`, `ProgramFixtureInstrumentedTest.kt`, `DisplayLifecycleInstrumentedTest.kt` | the calculator thread harness first, then the host workload lane, then `:app:assembleDebugAndroidTest` plus `:app:connectedDebugAndroidTest` |
| settings lifecycle and activity recreation LCD preservation | `MainActivity.kt`, `CalculatorEngine.kt`, `jni_upcalls.c`, `jni_lifecycle.c`, `ProgramLoadTestBridge.kt` | `DisplayLifecycleInstrumentedTest.kt`, `scripts/android/run_16kb_runtime_smoke.sh`; on the host, the save, OFF, parking, and stop cases of `calculator_thread_harness.c`; on the JVM, `NativeFileRequestGateTest.kt` and `FactoryResetControllerTest.kt` | the calculator thread harness and `:app:testDebugUnitTest` first, then `:app:assembleDebugAndroidTest` plus `:app:connectedDebugAndroidTest`, or `bash ./scripts/android/run_16kb_runtime_smoke.sh` when 16 KB runtime proof matters |
| settings behavior copy, main-shell menu copy, follow-up copy-popup parity, developer performance HUD copy, fixed dark shell and popup theme invariants, the explicit checked settings-switch orange-track and blue-thumb tint mapping, adaptive settings host layout, and dependent keypress haptic default-toggle plus custom-duration copy | `SettingsActivity.kt`, `SettingsSwitchPreference.kt`, `MainActivity.kt`, `DisplayActionController.kt`, `android/app/src/main/cpp/r47zen/jni_clipboard.c`, `android/app/src/main/cpp/r47zen/hal/gui.c`, `android/app/src/main/res/layout/settings_activity.xml`, `android/app/src/main/res/layout-w600dp/settings_activity.xml`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/strings.xml`, `AndroidManifest.xml`, `android/app/src/main/res/values/themes.xml` | `DisplayActionControllerTest.kt`, `SettingsActivityThemeTest.kt`, `SettingsPreferenceSummaryTest.kt`, `ShellSettingsTest.kt`, `SettingsLinkTest.kt`, `MainShellThemeTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.DisplayActionControllerTest --tests io.github.ppigazzini.r47zen.SettingsActivityThemeTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest --tests io.github.ppigazzini.r47zen.SettingsLinkTest --tests io.github.ppigazzini.r47zen.MainShellThemeTest` |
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
| what a screen reader hears: the key names, the LCD's node and its text, and the first-run hint | `KeySpeech.kt`, `ReplicaOverlay.kt`, `MainActivity.kt`, `describeDisplayNative` in `jni_clipboard.c` | `KeySpeechTest.kt`, `LcdAccessibilityNodeTest.kt`, `SettingsDiscoveryHintAccessibilityTest.kt`, `DisplayDescriptionInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest`, then the instrumentation lane for the device test |
| the Activity that speaks for the calculator, the watchdog's restart offer, and warnings held for the next host | `CalculatorHostSlot.kt`, `CalculatorWatchdog.kt`, `HeldWarnings.kt`, `MainActivity.kt` | `CalculatorHostSlotTest.kt`, `CalculatorWatchdogTest.kt`, `HeldWarningsTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| tones: a note's length, the queue, and the audio thread's start | `AudioEngine.kt` | `AudioEngineTest.kt`, `AudioEngineStartTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| no allocation on a key draw, an overlay redraw, or a refresh frame | `CalculatorKeyView.kt`, `ReplicaOverlay.kt`, `NativeDisplayRefreshLoop.kt` | `HotPathAllocationTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.HotPathAllocationTest` |
| the device SVG the Pages site shows | the replica's own drawing, recorded by the test-side `SvgRecordingCanvas.kt`; `scripts/site-screens/compose_device_svg.sh` fills its LCD | `SiteDeviceSvgTest.kt`, `SvgRecordingCanvasTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.SiteDeviceSvgTest` |
| the library and repo license notices the app shows | `NoticeAssetActivity.kt`, `RepoNoticeIndexActivity.kt`, the oss-licenses plugin's merged assets | `LibraryLicenseNoticesTest.kt` | `:app:testReleaseUnitTest` on the release path, as [07's map](07-ci-and-release-workflow.md#local-reproduction-map) gives it |
| upstream sync restore boundary | `scripts/upstream-sync/upstream.sh` | `scripts/upstream-sync/upstream.sh verify-restore-boundary` | `bash ./scripts/upstream-sync/upstream.sh verify-restore-boundary` |
| which upstream bytes the derived goldens came from | `scripts/r47_contracts/data/upstream_provenance.json`, `scripts/r47_contracts/upstream_provenance.py`, the `UPSTREAM_R47_*_PATH` constants in `scripts/r47_contracts/_repo_paths.py` | `scripts/r47_contracts/test_upstream_provenance_contract.py` | grouped `scripts/r47_contracts` validation lane; coverage fails there, drift only reports |

The tests share support files, each opening with what it provides:
`ViewTestSupport.kt`, `TestJsonResources.kt`, `KeypadFixtureResources.kt`,
`KeyboardLayoutContractResources.kt`, `KeypadTestSnapshots.kt`,
`SoftkeyLabelCorpus.kt`, `WcagContrast.kt`, `FakeDocumentProvider.kt`,
`LcdTestFrames.kt`, and `SvgRecordingCanvas.kt` for the JVM suite, and
`KeypadTouches.kt` and `TestAssets.kt` for the instrumentation suite.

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

`run_contract_suite.sh` runs the derivers its `DERIVE_MODULES` lists, each on
its own, then pytest over every `test_*.py`. Each module's docstring says what
it holds, with its seeds and limits; by kind:

| kind | modules |
| --- | --- |
| the measured dataset and the derivers | `validate_geometry_dataset.py`, `derive_touch_grid.py`, `derive_shell_geometry.py`, `derive_key_label_geometry.py`, `derive_key_visual_policy.py`, `derive_keyboard_layout_contract.py`, `derive_key_font_policy.py` |
| Kotlin and native code held to a derived payload or to the core | `test_shell_geometry_contract.py`, `test_key_label_geometry_contract.py`, `test_key_visual_policy_contract.py`, `test_key_font_policy_contract.py`, `test_alpha_case_export_contract.py`, `test_keyboard_layout_contract.py`, `test_lcd_packed_row_contract.py`, `test_keypad_snapshot_wire_contract.py`, `test_jni_registration_contract.py`, `test_physical_keyboard_contract.py` |
| one owner for a value | `test_lcd_palette_owner_contract.py`, `test_settings_default_reads_contract.py`, `test_robolectric_sdk_owner_contract.py`, `test_defaults_file_contract.py`, `test_min_sdk_floor_contract.py`, `test_device_test_api_contract.py` |
| the shape of the Kotlin sources | `test_kotlin_direction_contract.py`, `test_kotlin_sources_contract.py` |
| what ships: the SPDX inventory, 16 KB pages, the launcher icon | `test_spdx_inventory_contract.py`, `test_page_alignment_16k_contract.py`, `test_launcher_icon_contract.py` |
| workflows, the build script, and the release | `test_lane_coverage_contract.py`, `test_workflow_model_contract.py`, `test_release_mode_contract.py`, `test_required_jobs_contract.py`, `test_build_android_modes_contract.py`, `test_build_doctor_contract.py`, `test_publish_github_release_contract.py`, `test_sparse_checkout_contract.py` |
| the suite's own tools | `test_contract_schemas.py`, `test_deriver_laws_contract.py`, `test_upstream_provenance_contract.py` ([below](#upstream-provenance-ledger)) |

`jni_core_reach.py` is a tool, not a test: `build_calculator_thread_harness.sh`
runs it over the glue it compiles, for the reach check and, with
`--direction`, for the glue's direction against `data/glue_upward_edges.txt`.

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

Each test file opens with what it locks, and the
[contract inventory](#contract-inventory) names it with the surface it holds;
`run_docs_lint.sh` fails when a test source is missing from this page, and when
a `.kt` name this page gives names no tracked file.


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

Each instrumentation source opens with what it covers, and the
[contract inventory](#contract-inventory) names it. The scripts that run them:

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

[Which lane to run first](#which-lane-to-run-first) says how to run them on an
emulator.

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
`linux-ci.yml`. Each script's header says what it holds, with its seeds and
limits; a row names it in one clause. The last column says whether a contract
executes the thing it guards or proves itself on seeded fixtures (it can fail),
or only reads text (a rewrite that keeps the matched tokens can fool it).

| contract | locks | can fail on its own |
|---|---|---|
| `run_ci_contract_lib_meta_test.sh` | the shared contract library's comment-safe helpers, its empty-tree stop, and its pass count | yes, fixtures |
| `run_common_lib_contract.sh` | each `scripts/lib` helper has one owner, and the shared ones behave as their callers rely on | yes, runs them |
| `run_ndk_resolution_contract.sh` | `resolve_android_ndk_version.sh`: a missing pinned NDK is fatal | yes, fake SDK trees |
| `run_release_abi_single_source_contract.sh` | the verification ABIs come from `R47_DEFAULT_ANDROID_ABI_FILTERS`, never a literal | text |
| `run_core_source_list_contract.sh` | `r47_core_c47_sources` prints exactly the core sources upstream's `meson.build` lists | yes, a fixture tree |
| `run_actions_lock_coverage_contract.sh` | `actions.lock` records every remote action each workflow runs, composites included | yes, seeded lockfiles and a fixture tree |
| `run_actions_lock_identity_contract.sh` | a lockfile change that moves an action to another repository needs a commit that names it | yes, seeded lockfiles |
| `run_native_hardening_imports_contract.sh` | `check_native_hardening.sh` sees the stack protector and fortify in a library's imports | yes, fixture libraries |
| `run_native_exports_contract.sh` | the native library exports only `JNI_OnLoad` and the test bridge's entry points | yes, fixture libraries |
| `run_native_stand_ins_contract.sh` | the glue's stand-ins for what the NDK or GMP lacks give what the real ones give | yes, boundary values computed apart |
| `run_legacy_printf_contract.sh` | `legacy_printf.c` formats as glibc does, and the app wraps every `sprintf` form | yes, a host-built formatter |
| `run_native_test_seams_contract.sh` | `check_native_test_seams.sh` refuses a library that defines a test seam | yes, built libraries |
| `run_shipped_symbols_contract.sh` | `check_shipped_symbols.sh` refuses a library that exports a test entry point | yes, built libraries |
| `run_core_source_archive_contract.sh` | every published binary carries the core's source | yes, a fixture repository |
| `run_shipped_build_smoke_contract.sh` | each lane ships, tests, and smoke-launches the library its one PGO profile built | yes, a fake `adb` |
| `run_evidence_abi_contract.sh` | packaging evidence holds an artifact, the bundle included, to the ABIs it must carry | yes, a fixture bundle |
| `run_host_tools_record_contract.sh` | every artifact's evidence records the host tools that generated its code | yes, fake tools |
| `run_published_artifacts_verifier_contract.sh` | `verify_published_release_artifacts.sh` refuses each corruption, and the signer pins hold | yes, synthetic evidence |
| `run_previous_release_contract.sh` | `resolve_previous_release.sh` names the release the release lane counts from | yes, a synthetic release list |
| `run_next_release_contract.sh` | `check_next_release.sh` refuses each release [12](12-cutting-a-release.md)'s refusal table lists | yes, fixture repositories |
| `run_dev_build_decision_contract.sh` | `decide_dev_build.sh` builds each run with something new and publishes exactly the runs on `main` that build | yes, a fixture defaults file |
| `run_dev_release_prune_contract.sh` | `select_dev_releases_to_prune.sh` deletes only aged `-dev` pre-releases, never the newest few | yes, a fixture release list |
| `run_version_naming_contract.sh` | the version and naming rules a release is held to | yes, seeded git repositories |
| `run_production_signing_scope_contract.sh` | each release credential is named by exactly one job | yes, fixtures |
| `run_docs_lint_contract.sh` | `run_docs_lint.sh` fails with its own report on each check | yes, a copy of the tracked tree |
| `run_packaging_abis_contract.sh` | `build_android.sh`'s packaging checks expect the ABIs Gradle builds | yes, fixture defaults files |
| `run_green_ci_pair_contract.sh` | a release refuses a commit pair android-ci has not passed | yes, fixtures |
| `run_stale_release_assets_contract.sh` | a re-cut removes the previous cut's files from its tag, after its own upload | yes, fixtures |
| `run_dependency_verification_contract.sh` | Gradle verifies every artifact it resolves, strictly | file check |
| `run_compliance_assets_contract.sh` | packaging evidence refuses an artifact that lost a compliance asset | yes, fixtures |
| `run_log_upload_contract.sh` | a job that writes a log under `ci-artifacts/logs` uploads it, even when the job fails | yes, a fixture |
| `run_release_dry_run_contract.sh` | the release's dry run exercises the release lane and can publish nothing | yes, fixtures |
| `run_signing_isolation_contract.sh` | a job that holds a release credential never syncs, builds, or runs the upstream core | yes, fixtures |
| `run_release_provenance_contract.sh` | the production release attests and verifies its provenance and its SPDX inventory | text |
| `run_privileged_remote_script_contract.sh` | no network fetch is fed to a shell or an interpreter | text, a seeded pattern |
| `run_llvm_toolchain_install_contract.sh` | every file that locates LLVM through `llvm-config-<major>` installs `llvm-<major>` | text |
| `run_build_deps_single_source_contract.sh` | Linux build dependencies come only from `install_linux_build_deps.sh` | text |
| `run_toolchain_pin_coherence_contract.sh` | the documentary Gradle and AGP pins match the wrapper and the catalog | text |
| `run_build_jdk_pin_coherence_contract.sh` | every consumer of the build JDK reads the same pin | yes, seeded copies |
| `run_gradle_properties_contract.sh` | `knownR47Properties` is the one list of `r47.*` Gradle properties | yes, seeded copies |
| `run_action_pin_consistency_contract.sh` | anything pinned in more than one file is pinned alike, and no runner label moves by itself ([07](07-ci-and-release-workflow.md#pins-that-live-in-more-than-one-file)) | yes, fixtures |
| `run_setup_android_packages_contract.sh` | every `setup-android` use names its packages, without the legacy `tools` | text |
| `run_setup_android_composite_contract.sh` | SDK setup lives only in its composite action, which keys each cache on what its install reads and saves it itself | yes, cache-key and save fixtures |
| `run_gradle_cache_contract.sh` | every Gradle job keys its own cache on every build input, and the release caches none ([07](07-ci-and-release-workflow.md#gradle-cache)) | yes, seeded workflows |
| `run_bridge_tsan_lane_contract.sh` | the bridge TSan lane fails on a race and suppresses no bridge path | yes, fixtures |
| `run_lock_free_signal_atomicity_contract.sh` | every lock-free cross-thread signal is a C11 atomic, touched only through atomic calls | yes, fixtures |
| `run_mini_gmp_accounting_contract.sh` | the shipped mini-gmp hands the GMP accounting hooks each block's real size | yes, a C test under sanitizers |
| `run_core_label_copy_contract.sh` | a core label copied into a fixed buffer is cut only between glyphs | yes, a C test and a seeded line |
| `run_program_load_bridge_default_contract.sh` | the program-load test bridge and the test host activity default off and never ship | text |
| `run_test_integrity_contract.sh` | no test lane passes having tested nothing | yes, runs the guards |
| `run_detekt_baseline_contract.sh` | `run_detekt.sh` holds each detekt baseline to the code | yes, seeded baselines |
| `run_privacy_policy_single_source_contract.sh` | the privacy policy is one file, shown in the app and published to Pages | text |
| `run_manual_site_contract.sh` | the Pages lane publishes the manual at the app's URL, never a bad PDF over a good one | yes, a seeded tree and a stub `docker` |
| `run_pages_home_contract.sh` | the Pages home page links only into the site and loads nothing from elsewhere | yes, seeded pages and a seeded site |
| `run_site_screens_contract.sh` | the Pages site publishes the screens its list names, in the writer's shape, and nothing else | yes, a C driver and seeded artifacts |
| `run_commit_message_contract.sh` | `check_commit_message.sh` gives each commit rule's boundary case the right verdict | yes, seeded messages |
| `run_host_core_build_contract.sh` | a host build compiles the core as the app does, from one reading of its `CMakeLists.txt` | yes, fixtures |
| `run_glue_sources_contract.sh` | `glue_sources.txt` is the one list of the native glue every build compiles | yes, a seeded list |
| `run_build_metadata_reader_contract.sh` | a credentialed job reads `BUILD-METADATA.txt` only through `read_build_metadata.sh` | yes, hostile values |
| `run_core_language_flags_contract.sh` | the app compiles the core in the language the firmware does | yes, a seeded cross file |
| `run_jni_surface_check_contract.sh` | `check_jni_surface.sh` fails a minified APK that lost a name the native bridge looks up | yes, fixtures |
| `run_upstream_hal_contract.sh` | what the Android HAL takes from upstream on trust: who sleeps, and what its copy follows | yes, seeded sources |
| `run_embedded_python_contract.sh` | no script, workflow, or composite embeds a Python program | yes, each form seeded |
| `run_quiet_grep_pipeline_contract.sh` | no script, workflow, or composite pipes a command into a quiet `grep` | yes, fixtures |
| `run_upstream_sync_contract.sh` | `upstream.sh sync` never writes a path this repo owns, and the hydration around it | yes, a throwaway upstream and repo copy |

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
