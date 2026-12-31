# Tests And Contracts

This page maps the maintainer verification surfaces, the contracts they lock,
and the smallest rerun lane that should move with each kind of change.

Read `build-and-source-layout.md` first. This page assumes the build,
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
| graph LCD touch gate (proven `CM_GRAPH` path with `-MNU_PLOT_FUNC` and `-MNU_GRAPHS`), the two-finger tap's reset to the starting window, the touch session's end with the graph, and the starting window a save writes, multi-touch pointer continuity, post-start continuation deadband for stationary-finger jitter, bounded queued-pan backlog capping (`<= 4.0f` normalized backlog per axis), bounded per-apply pan splitting (`<= 1.0f` normalized per native apply), widened pinch queue clamp (`0.4f..2.5f`), native oversized-input rejection, transactional finite graph-bounds commit checks (`+/-1.0e38f`), restore-time graph-bounds sanitization after `restoreCalc()`, and LCD graph-touch settings copy | `ReplicaOverlay.kt`, `MainActivityPreferenceController.kt`, `MainActivity.kt`, `GraphGestureAccumulator.kt`, `android/app/src/main/cpp/r47zen/jni_input.c`, `android/app/src/main/cpp/r47zen/host_services.c`, `android/app/src/main/cpp/r47zen/hal/keys.c`, `android/app/src/main/cpp/r47zen/jni_lifecycle.c`, `android/app/src/main/cpp/r47zen/jni_program_load_test.c`, `android/app/src/main/res/values/strings.xml` | the graph-touch cases of `calculator_thread_harness.c`, `GraphGestureAccumulatorTest.kt`, `GraphGestureAccumulatorPropertyTest.kt`, `GraphGestureFlusherTest.kt`, `GraphTouchVisualPolicyTest.kt`, `LcdGestureRecognizerTest.kt`, `ReplicaOverlayGoldenTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `GraphTouchStressInstrumentedTest.kt` | `bash ./scripts/workload-regressions/build_calculator_thread_harness.sh`; `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.GraphGestureAccumulatorTest --tests io.github.ppigazzini.r47zen.GraphGestureFlusherTest --tests io.github.ppigazzini.r47zen.LcdGestureRecognizerTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayGoldenTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest && ./gradlew :app:connectedDebugAndroidTest -Pr47.includeProgramLoadTestBridge=true -Pandroid.testInstrumentationRunnerArguments.class=io.github.ppigazzini.r47zen.GraphTouchStressInstrumentedTest` |
| stop delivery during long-running execution: `R/S` and `EXIT` on the FIFO, and what upstream's polls do with them | `hal/keys.c`, upstream `exitKeyWaiting` in `src/c47/c47Extensions/addons.c`, `runProgram` in `src/c47/programming/lblGtoXeq.c`, `fnPause` in `src/c47/programming/input.c`, `ProgramLoadTestBridge.kt`, `jni_program_load_test.c` | `calculator_thread_harness.c`, `scripts/workload-regressions/run_workload_regressions.sh`, `ProgramFixtureInstrumentedTest.kt`, `DisplayLifecycleInstrumentedTest.kt` | the calculator thread harness first, then the host workload lane, then `:app:connectedDebugAndroidTest -Pr47.includeProgramLoadTestBridge=true` |
| settings lifecycle and activity recreation LCD preservation | `MainActivity.kt`, `CalculatorEngine.kt`, `jni_upcalls.c`, `jni_lifecycle.c`, `ProgramLoadTestBridge.kt` | `DisplayLifecycleInstrumentedTest.kt`, `scripts/android/run_16kb_runtime_smoke.sh`; on the host, the save, OFF, parking, and stop cases of `calculator_thread_harness.c`; on the JVM, `NativeFileRequestGateTest.kt` and `FactoryResetControllerTest.kt` | the calculator thread harness and `:app:testDebugUnitTest` first, then `:app:connectedDebugAndroidTest -Pr47.includeProgramLoadTestBridge=true`, or `bash ./scripts/android/run_16kb_runtime_smoke.sh` when 16 KB runtime proof matters |
| settings behavior copy, main-shell menu copy, follow-up copy-popup parity, developer performance HUD copy, fixed dark shell and popup theme invariants, the explicit checked settings-switch orange-track and blue-thumb tint mapping, adaptive settings host layout, and dependent keypress haptic default-toggle plus custom-duration copy | `SettingsActivity.kt`, `SettingsSwitchPreference.kt`, `MainActivity.kt`, `DisplayActionController.kt`, `android/app/src/main/cpp/r47zen/jni_clipboard.c`, `android/app/src/main/cpp/r47zen/hal/gui.c`, `android/app/src/main/res/layout/settings_activity.xml`, `android/app/src/main/res/layout-w600dp/settings_activity.xml`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/strings.xml`, `AndroidManifest.xml`, `android/app/src/main/res/values/themes.xml` | `DisplayActionControllerTest.kt`, `SettingsActivityThemeTest.kt`, `SettingsPreferenceSummaryTest.kt`, `ShellSettingsTest.kt`, `SettingsLinkTest.kt`, `MainShellThemeTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.DisplayActionControllerTest --tests io.github.ppigazzini.r47zen.SettingsActivityThemeTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest --tests io.github.ppigazzini.r47zen.SettingsLinkTest --tests io.github.ppigazzini.r47zen.MainShellThemeTest` |
| Paste Number: clip text to tokens, the one service request, every refusal, tokens to stack values against the live core, and a paste across a computation | `PasteNumber.kt`, `DisplayActionController.kt`, `android/app/src/main/cpp/r47zen/jni_input.c`, `host_services.c` | `PasteNumberTest.kt`, `DisplayActionControllerTest.kt`, `CalculatorAnswersTest.kt`, `scripts/workload-regressions/clipboard_overflow_harness.c`, `calculator_thread_harness.c`, `ClipboardRoundTripInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.PasteNumberTest --tests io.github.ppigazzini.r47zen.DisplayActionControllerTest`; `bash ./scripts/workload-regressions/build_clipboard_overflow_harness.sh` |
| keypad haptic gate, Android-default toggle versus custom `0..100 ms` override, and press-only keypad cadence | `HapticFeedbackController.kt`, `ReplicaKeypadLayout.kt`, `MainActivity.kt`, `SettingsActivity.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/strings.xml`, `AndroidManifest.xml` | `HapticFeedbackControllerTest.kt`, `ReplicaKeypadLayoutHapticsTest.kt`, `SettingsPreferenceSummaryTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.HapticFeedbackControllerTest --tests io.github.ppigazzini.r47zen.ReplicaKeypadLayoutHapticsTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest` |
| beeper volume normalization and audio settings dispatch | `MainActivityPreferenceController.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `MainActivity.kt` | `MainActivityPreferenceControllerTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest` |
| LCD display theme normalization, inverse polarity, palette contrast, palette ownership, and the LCD raster | `LcdThemePolicy.kt`, `PackedLcdRaster.kt`, `ReplicaOverlay.kt`, `MainActivityPreferenceController.kt`, `MainActivity.kt`, `android/app/src/main/res/xml/root_preferences.xml`, `android/app/src/main/res/values/arrays.xml`, `android/app/src/main/res/values/strings.xml` | `LcdThemePolicyTest.kt`, `PackedLcdRasterTest.kt`, `ReplicaOverlayLcdOrderTest.kt`, `MainActivityPreferenceControllerTest.kt`, `SettingsPreferenceSummaryTest.kt`, `scripts/r47_contracts/test_lcd_palette_owner_contract.py` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.LcdThemePolicyTest --tests io.github.ppigazzini.r47zen.PackedLcdRasterTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayLcdOrderTest --tests io.github.ppigazzini.r47zen.MainActivityPreferenceControllerTest --tests io.github.ppigazzini.r47zen.SettingsPreferenceSummaryTest`, then the grouped `scripts/r47_contracts` lane |
| system-bar and cutout insets on every screen, fixed shell-menu copy, orange-blue touch-target placement, copy-popup shape, first-touch discovery-hint dismissal, any retained discovery-hint surfaces, and the overlay's switch inside the PiP callback | `MainActivity.kt`, `DisplayActionController.kt`, `WindowModeController.kt`, `SystemBarInsets.kt`, `ReplicaOverlay.kt`, `android/app/src/main/res/values/strings.xml`, `android/app/src/main/res/values/themes.xml` | `DisplayActionControllerTest.kt`, `MainShellThemeTest.kt`, `ReplicaOverlayVisualPolicyTest.kt`, `SystemBarInsetsTest.kt`, `WindowModeControllerTest.kt`, `SystemBarInsetsInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.DisplayActionControllerTest --tests io.github.ppigazzini.r47zen.MainShellThemeTest --tests io.github.ppigazzini.r47zen.ReplicaOverlayVisualPolicyTest --tests io.github.ppigazzini.r47zen.SystemBarInsetsTest --tests io.github.ppigazzini.r47zen.WindowModeControllerTest`, then the `SystemBarInsetsInstrumentedTest` connected selection |
| SAF picker, where each picker starts, document transfer, the copy of the core's prints, work-directory tree persistence, and the saved manual's grant | `StorageAccessCoordinator.kt`, `DocumentTransfer.kt`, `DataFolderMirror.kt`, `ProviderLookup.kt`, `NativeFileRequestGate.kt`, `SettingsActivity.kt`, `WorkDirectory.kt`, `SavedManual.kt`, `FactoryResetController.kt`, `jni_storage.c`, `hal/io.c` | `StorageAccessCoordinatorTest.kt`, `PickerStartTest.kt`, `DocumentTransferTest.kt`, `NamedDocumentOpenerTest.kt`, `DataFolderMirrorTest.kt`, `NativeFileRequestGateTest.kt`, `SettingsWorkDirectoryTest.kt`, `WorkDirectoryTest.kt`, `WorkDirectoryProviderTest.kt`, `SavedManualTest.kt`, `FactoryResetControllerTest.kt`, `StorageAccessCoordinatorInstrumentedTest.kt`, `DocumentLoopInstrumentedTest.kt`, `scripts/android/run_hal_io_contract.sh` | JVM tests first, then `:app:assembleDebugAndroidTest` and instrumentation when the Android-only seam moved |
| program load and run through Android READP | `android/app/build.gradle` `stageProgramFixtureAssets` (androidTest assets only), `ProgramLoadTestBridge.kt`, `jni_program_load_test.c`, staged `PROGRAMS` fixtures | `ProgramFixtureInstrumentedTest.kt`, `FactorsInstrumentedTest.kt` | `:app:compileReleaseAndroidTestKotlin` first for harness edits, then the grouped `ProgramFixtureInstrumentation` connected selection through `scripts/android/run_connected_android_tests.sh` |
| pause, wait, and progress under the DMCP HAL in `PC_BUILD` mode, plus per-fixture numeric program results | `hal/keys.c`, staged core, workload harness, imported `.p47` fixtures | `scripts/workload-regressions/run_workload_regressions.sh`, `host_workload_regression.c` (liveness for every fixture, plus the oracle its scenario names: a display hash, X-register values, as `NQueens.p47` seeded with `N = 8` must return the independently verified 8-queens solution, or Y's digits, as `MANSLV2.p47` must leave the first 999 of the root `test_manslv2_root_contract.py` computes apart) | the `host-workload-regressions` lane in `linux-ci.yml` (no emulator), then `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --run-sim-tests --collect-host-pgo` when the collector-driven CI contract moved |
| Android HAL compatibility with upstream `PC_BUILD` helper exports | `android/app/src/main/cpp/r47zen/hal/io.c`, `android/app/src/main/cpp/r47zen/hal/lcd.c`, staged core headers under `src/c47/hal/` | `:app:buildCMakeRelWithDebInfo`, `:app:externalNativeBuildRelease`, and latest-upstream scratch reproduction after `upstream.sh sync --latest` plus `hydrate_submodules.sh` when the staged core moved. A signature change fails the build, but a changed *meaning* behind an unchanged signature does not: `scripts/android/run_keypad_generation_contract.sh` is the behavioral half for `hal/lcd.c`, and locks the `bitblt24` blit semantics documented in `src/c47/hal/lcd.h`; `scripts/android/run_hal_io_contract.sh` locks the write-failure report and the `SNAP` offer of `hal/io.c`, and `clipboard_overflow_harness.c` holds `fnSNAP` to what the offer reads | rerun the narrow native Gradle build first, then `run_keypad_generation_contract.sh` and `run_hal_io_contract.sh`, then the latest-upstream Android build lane when new upstream HAL symbols appear |
| upstream's own cases as the app builds the core: the release's GMP, R47, and the release's compiler and flags | the release's `compile_commands.json` and `CMakeCache.txt`, the GMP that names, upstream's `src/testSuite` | `scripts/workload-regressions/run_upstream_suite_android_config.sh` ([below](#upstream-suite-on-the-apps-configuration)) | an `R47_RELEASE_CHANNEL=dev` build, then that script; the `android-ci.yml` build job runs it, and builds it for arm64 for `upstream-suite-arm64` to run |
| what a screen reader hears: the key names, the LCD's node and its text, and the first-run hint | `KeySpeech.kt`, `ReplicaOverlay.kt`, `MainActivity.kt`, `describeDisplayNative` in `jni_clipboard.c` | `KeySpeechTest.kt`, `LcdAccessibilityNodeTest.kt`, `SettingsDiscoveryHintAccessibilityTest.kt`, `DisplayDescriptionInstrumentedTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest`, then the instrumentation lane for the device test |
| the Activity that speaks for the calculator, the watchdog's restart offer, and warnings held for the next host | `CalculatorHostSlot.kt`, `CalculatorWatchdog.kt`, `HeldWarnings.kt`, `MainActivity.kt` | `CalculatorHostSlotTest.kt`, `CalculatorWatchdogTest.kt`, `HeldWarningsTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| tones: a note's length, its sound on a short and a long buffer, the queue, and the audio thread's start | `AudioEngine.kt` | `AudioEngineTest.kt`, `AudioEngineStartTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest` |
| no allocation on a key draw, an overlay redraw, or a refresh frame | `CalculatorKeyView.kt`, `ReplicaOverlay.kt`, `NativeDisplayRefreshLoop.kt` | `HotPathAllocationTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.HotPathAllocationTest` |
| the device SVG the Pages site shows | the replica's own drawing, recorded by the test-side `SvgRecordingCanvas.kt`; `scripts/site-screens/compose_device_svg.sh` fills its LCD | `SiteDeviceSvgTest.kt`, `SvgRecordingCanvasTest.kt` | `cd android && ./gradlew :app:testDebugUnitTest --tests io.github.ppigazzini.r47zen.SiteDeviceSvgTest` |
| the library and repo license notices the app shows | `NoticeAssetActivity.kt`, `RepoNoticeIndexActivity.kt`, the oss-licenses plugin's merged assets | `LibraryLicenseNoticesTest.kt` | `:app:testReleaseUnitTest` on the release path, as `android-tests` runs it ([CI and release workflow](ci-and-release-workflow.md#android-ciyml)) |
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
contracts, so they also check the modules shell scripts run
([build and source layout](build-and-source-layout.md#repository-ownership-map) says where such
code goes).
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

These helper modules serve the suite:
`scripts/r47_contracts/_kotlin_sources.py` finds the Kotlin file that declares
each type a contract reads, by its top-level declaration rather than its path,
so a file moved into a package keeps its contract, and a name declared twice or
not at all fails the contract that asked;
`scripts/r47_contracts/_kotlin_consts.py` reads `const val` expressions out of
those files; `scripts/r47_contracts/_workflows.py` loads each workflow with
PyYAML as the runner reads it and lists the `needs` each job reads, and
`scripts/r47_contracts/_expressions.py` evaluates a `${{ }}` expression as the
runner does, refusing a form it does not read rather than reading it as true,
so a CI contract checks what a workflow does rather than how it is spelled;
`scripts/r47_contracts/_keypad_wire.py` reads the keypad snapshot's wire layout
from `keypad_fixture_bridge.h`, so no reader of the fixtures keeps a number of
its own; `scripts/r47_contracts/runtime_fonts.py` finds the font files the
font and visual-policy derivers read, hydrated `res/fonts` first, then the app's
assets; and `scripts/r47_contracts/published_schemas.py` holds a document to the
JSON Schema its format publishes, through valgebra-jsonschema, from the copies in
`scripts/r47_contracts/data/schemas/`, whose URL and SHA-256 it records.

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
| the guards the scripts and workflows test one value with, compared as the sets of strings they admit ([below](#shell-pattern-contract)) | `test_shell_patterns_contract.py` |
| one owner for a value | `test_lcd_palette_owner_contract.py`, `test_settings_default_reads_contract.py`, `test_robolectric_sdk_owner_contract.py`, `test_defaults_file_contract.py`, `test_min_sdk_floor_contract.py`, `test_device_test_api_contract.py` |
| a fixture's oracle, computed apart from the core: MANSLV2's root, in the host harness and the Android test | `test_manslv2_root_contract.py` |
| the shape of the Kotlin sources | `test_kotlin_direction_contract.py`, `test_kotlin_sources_contract.py` |
| what a published JSON Schema refuses: the SPDX inventory and `.github/dependabot.yml` | `test_published_schemas_contract.py` |
| what ships: the SPDX inventory, 16 KB pages, the launcher icon | `test_spdx_inventory_contract.py`, `test_page_alignment_16k_contract.py`, `test_launcher_icon_contract.py` |
| workflows, the build script, and the release | `test_lane_coverage_contract.py`, `test_workflow_model_contract.py`, `test_ci_page_jobs_contract.py`, `test_release_refusal_table_contract.py`, `test_art_profile_contract.py`, `test_docs_site_contract.py`, `test_release_mode_contract.py`, `test_required_jobs_contract.py`, `test_build_android_modes_contract.py`, `test_build_doctor_contract.py`, `test_publish_github_release_contract.py`, `test_sparse_checkout_contract.py` |
| the suite's own tools | `test_contract_schemas.py`, `test_deriver_laws_contract.py`, `test_upstream_provenance_contract.py` ([below](#upstream-provenance-ledger)) |

`jni_core_reach.py` is a tool, not a test: `build_calculator_thread_harness.sh`
runs it over the glue it compiles, for the reach check and, with
`--direction`, for the glue's direction against `data/glue_upward_edges.txt`.

These Python tests are the first contract surface to inspect when a geometry or
label rule change begins in the checked-in calculators-specific payloads rather
than in Android runtime glue.

### Shell Pattern Contract

A commit, a version, or a file name crosses several scripts, and each guards it
with a pattern of its own, `[[ "$commit" =~ ^[0-9a-f]{40}$ ]]`. A guard that lets
through more than the next one takes fails in the wrong script, late.
`test_shell_patterns_contract.py` reads every whole-value guard in `scripts/` and
`.github/` and asks valgebra how the sets of strings they admit relate, for every
string rather than for an example:

- the guards of one kind of value admit the same strings. `MEANINGS` lists the
  names each kind goes by and the guard that owns its pattern; `WIDER` lists each
  guard that may admit more, with the reason
- every dev and release version, and every file name made of one, passes each
  guard that reads it
- the README's two Obtainium filters share no name

A new guard needs its name in `MEANINGS`, or in `ALONE` when no other script
tests that value; the test fails until it has one. It reads `"$name" =~ ^...$`
and `name='^...$'` alone: a pattern in grep, sed, awk, Gradle, or Kotlin is not
seen.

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
golden derives from: every header in `src/c47/hal/` but `tport.h`, the serial
port only upstream's simulator build compiles, GTK's and the suite's `lcd.c` and
`io.c`, the simulator HALs that change first in the same merge, and GTK's key
handler in `gtkGui.c`, which `pc_keyboard.c` ports and whose logic no contract
holds; `run_upstream_hal_contract.sh` already hashes GTK's `hal/keys.c` whole.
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
  the contract test holds that each header in `src/c47/hal/` is among them, or
  in its `_UNPORTED_HAL_HEADERS` with the reason no port needs it.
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
or a `robolectric.properties` that pins one. `CalculatorAnswers` takes the API
level as a parameter, and `CalculatorAnswersTest.kt` runs its API 33 arm on both
sides. `ApiLevelArmsTest.kt` runs every other `Build.VERSION.SDK_INT` arm in the
shell, in `HapticFeedbackController`, `StorageAccessCoordinator`,
`WindowModeController`, and `ReplicaOverlay`, against the framework at 24,
`minSdk`, below O, R, and S, and at 30, at or above O and R and below S; the
target covers the side above all three. Seeding the pulse's, the picker's start
folder's, or the pan slop's arm down to N turns its test red; the pan slop's
then reads a classification API 24 lacks. From API 36 Robolectric's sandbox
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
exception-handling ones; a new finding fails, and so does an entry no finding
matches anymore; `run_detekt_baseline_contract.sh` sees both fail on seeded
baselines. The plain `detekt` task skips every rule that needs types, so Gradle
runs the two typed tasks in its place. It is a static check, not a test: it
bounds function and class size, complexity, and magic numbers in new code, finds
unused code, and proves nothing about behavior.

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
  a class other than the one it asked for. It skips a class whose `@SdkSuppress`
  floor is above the device's API level, as on the minSdk emulator. A
  selection's Gradle log never names the test that runs. AGP's Unified Test
  Platform (UTP), which runs the connected tests, opens a test's logcat file
  (`logcat-<class>-<method>.txt` in the selection's results) at the test's
  `TestRunner: started` line, so a hang before the first test, in an install or
  the instrumentation's start, leaves no device log, and no logcat holds a
  thread's stack. So when the outer timeout stops a selection, the wrapper
  keeps, before it force-stops the app, the device log (`adb logcat -d`, as far
  back as the device's buffers reach, which can include earlier selections) as
  `android-connected-<selection>-logcat.log` and an `adb bugreport`, whose VM
  traces hold the Java stacks of the app processes' threads, as
  `android-connected-<selection>-bugreport.zip`, beside the Gradle log in
  `ci-artifacts/logs`. Each capture runs under
  `R47_CONNECTED_ANDROID_CAPTURE_TIMEOUT`, and its failure does not stop the
  run: a device that does not answer in time leaves an empty or cut file, or
  none, though the error still names both. If Gradle's cancellation has already
  ended the instrumentation, the report holds the log and the system's state,
  not the hung threads. An adb install can stall on the Android 7 emulator until
  its connection closes, in the package manager command adb streams the APK into,
  so a selection stopped there runs once more, with a
  warning in the run's annotations and the first run's files kept as
  `android-connected-<selection>-install-stall*`. The wrapper uninstalls the app
  and the test package first: a stalled install can have ended on the device, and
  Gradle installs without `-r`, so the second run would stop at
  `INSTALL_FAILED_ALREADY_EXISTS`. The wrapper writes a marker to
  the device log as each selection starts. Android 7's `log` tool ends that
  line with a space, so the match ignores trailing blanks, and
  `run_test_integrity_contract.sh` seeds the line with and without one. It
  takes a hang for a stall only when no start of the app's process follows
  that marker and the device lists its packages without the test package,
  which Gradle installs last. Any other hang fails at its first timeout, and so
  does a second stall. A stall does not wait out the bound: when Gradle prints
  `Running tests on devices:`, as the connected task starts, a watch beside it
  waits the `R47_CONNECTED_ANDROID_INSTALL_WINDOW` seconds the wrapper sets,
  then reads the device log and stops the selection, with the same TERM the
  bound sends, if that same proof holds. On the Android CI run of `1e23195897`
  every selection on both emulators ended, its tests included, 4.0 to 16.3
  seconds after that line (measured from the job log's timestamps). The watch
  looks once, so a selection past its install is left to the bound. It arms
  only on that line, so an AGP that stops printing it leaves every stall to the
  bound. `run_test_integrity_contract.sh` runs it under the real `timeout`
  against a fake Gradle that holds a selection: it stops a proven stall, the
  selection runs again, also when the stall left the app installed, a second
  stall fails, and it leaves running a selection
  whose app process started, or whose Gradle printed no such line.
- The connected-device lane includes a required `MANSLV2.p47:stop`
  bounded-stop regression inside that shared per-fixture wrapper, beside the
  `MANSLV2.p47` run that holds the program's root in Y: after
  observed post-load activity it presses `R/S` through
  `ProgramLoadTestBridge.pressRunStopKey()`, the same key on the same FIFO as the
  live keypad. The Android fixture resets every staged run to the upstream
  `doFnReset(CONFIRMED, false)` baseline before load and reads state through
  `snapshotState()`, the state the calculator thread published, during the run
  too. The hosted wrapper fails the lane if a fixture times out rather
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

The core and the glue also run on the host, built from the staged tree, with no
emulator and no device. Each script's header, or its harness's, says what it
holds, with its seeds and limits; `linux-ci.yml`'s `host-workload-regressions`
job runs every harness and staged-tree contract below unless the row names
another lane.

| script | what it holds | lane |
|---|---|---|
| `build_fuzz_core.sh` | each reader of a file a user hands the calculator, fuzzed with keys pressed from a file a calculator wrote | `fuzz-core` |
| `build_calculator_thread_harness.sh` | upstream's main loop on a thread of its own, as the app runs it: keys, stops, saves, restores, and the reach and direction checks; each case of `calculator_thread_harness.c` says what it holds | the `--coverage` build |
| `run_workload_regressions.sh` | the fixtures `REQUIRED_PROGRAM_FIXTURE_SPECS` lists, each to its oracle, with no error and no GMP memory left over | |
| `run_workload_regressions_sanitized.sh` | the same fixtures under AddressSanitizer, the gate, and UndefinedBehaviorSanitizer, reported; each must end, so a timeout fails it | |
| `run_workload_regressions_tsan.sh` | the same fixtures under ThreadSanitizer, the worker running each as the calculator thread; each must end, so a timeout fails it | |
| `build_graph_crash_harness.sh` | the graph re-solve a fast pan drives leaks no free-memory region | |
| `build_clipboard_overflow_harness.sh` | the Copy menu's text whole, and paste, SNAP, the print LCD key, and the file a program names, on the live core | |
| `build_bridge_tsan_harness.sh` | the UI's threads against the calculator thread under ThreadSanitizer | |
| `run_keypad_generation_contract.sh` | six contracts of `hal/lcd.c`, linked alone, from the keypad re-read to the packed wire format | a staged-tree step |
| `run_softkey_parity_contract.sh` | the keypad's softkeys and the softkey capture to what upstream's softkey code draws | a staged-tree step |
| `run_main_key_parity_contract.sh` | the main-key labels to what upstream's GTK caption code shows | a staged-tree step |
| `run_softkey_capture_contract.sh` | the softkey capture, built as the app builds it, on synthetic draws | a staged-tree step |
| `run_hal_io_contract.sh` | `hal/io.c`, linked alone, with and without its SAF branch: write failures, file names, and the SNAP offer | a staged-tree step |
| `mutation_spot_check.sh` | each Kotlin seam mutant is killed by its JVM test | `android-ci.yml`'s `android-tests` |
| `native_mutation_spot_check.sh` | each glue mutant fails its host contract | `android-ci.yml`'s `android-tests` |
| `test_resolver_policy.sh`, `test_fetch_retry.sh` | the upstream resolver's pin policy, and a fetch that retries a transient error | `upstream-resolver-policy` |

`upstream.sh verify-restore-boundary` holds the restore list from both sides
([build and source layout](build-and-source-layout.md#canonical-versus-staged-native-inputs)); the
`restore-boundary` pre-commit hook runs it on every commit, and `sync` before it
writes anything. `collect_host_pgo_profile.sh` trains on upstream's whole suite,
these workload fixtures run to their end, and a GMP trainer
([native core and JNI](native-core-and-jni.md) says why);
[CI and release workflow](ci-and-release-workflow.md) says which jobs collect and
use its profile, and `test_required_jobs_contract.py` holds
`ci-required` to every job of `android-ci.yml`.

When a change touches `hal/keys.c`, the service queue, or wait and progress behavior,
start with the calculator thread harness and the host workload harness before you
assume the problem is Android UI code.

### Upstream Suite On The App's Configuration

`upstream-simulator-sanity` runs upstream's suite as upstream builds it: the
host's GMP, C47, and `-O0`. The app builds the core differently, and a fault that only
the app's build has passes that run.
`scripts/workload-regressions/run_upstream_suite_android_config.sh` builds the
suite the app's way, through `run_upstream_suite_android_config.py` beside it.
It is a step of the `android-ci.yml` build job:

- the release's GMP, which its `CMakeCache.txt` names in `R47_GMP_PREFIX`; the
  x86_64 run links one `build_gmp.sh` builds for the host from the same tarball,
  with the flags that GMP's `r47-gmp.stamp` records, less what names the target,
  the warnings, and the defines but `_FORTIFY_SOURCE` and `NDEBUG`, as for the
  core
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
and runs every case through upstream's `tools/runTestSuite.py`, each test file in
its own process, for at most the time that runner gives a file. In that mode the
runner reports a timeout, a signal, or an exit code against the file it comes
from; with `TESTSUITE_PROCESSES=1` it runs the whole list in one process, with no
time limit, and reports a failure against the whole run, so the script sets it to
at least 2. The run fails unless the runner ends on its own with its combined
summary, it ran as many cases as the test files hold `OUT:` lines, its failed
count equals the cases, by file and line, that printed a failure, no case failed,
and every process ended well: a signal, an early exit, or GMP memory left over
fails it, and the run names the file. A failed case prints one record for each
wrong value, and the run lists each case by file and line with its `IN:` and
`OUT:` lines and its mismatches.
`R47_SUITE_LOG` and `R47_SUITE_STATUS` check a saved log without building.
`run_test_integrity_contract.sh` runs that check on seeded logs, a clean log
that passes and each way a log fails.

That run is x86_64. `R47_SUITE_TARGET=app` builds the suite for the release's own
target instead, arm64, so that the code under test is the code the app ships. It
keeps `--target`, `--sysroot`, and the `-m` flags; it takes the host's include
paths, `-m` flags, `WITH_PULSEAUDIO`, and `-pthread` out of the suite's units; it
puts the glue's GTK stand-ins (`r47zen/stubs`, and `android_mocks.h` with
`HOST_TOOL_BUILD`) and its clocks (`glib_clock.c`) where GTK was; and it links
the release's own `libgmp.a`, static against the NDK's Bionic. It runs nothing. It packs the suite with what it
reads at run time into
`android/build/upstream-suite-app-target/upstream-suite-app-target.tar`, at their
paths in the project root: upstream's runner, `res/testPgms/testPgms.bin`,
`src/testSuite/tests`, and `src/c47/items.h`, which the suite reads to resolve
`ITM_` names.
`R47_SUITE_RUN=<suite>` runs a suite so unpacked from the project root and checks
it as above, building nothing. In `android-ci.yml` the build job builds the tar
after its x86_64 run, and `upstream-suite-arm64` runs it on an arm64 runner
([CI and release workflow](ci-and-release-workflow.md#android-ciyml)). A failure of the
x86_64 run fails the build job and stops the dev prerelease of that pair. The
arm64 build step continues on error; `upstream-suite-arm64` then has no suite to
run and fails, which turns `ci-required` red, but `publish-main-snapshot` waits
on neither, so the prerelease still publishes.

Seeded, it catches:

- a release compiled with `-U_FORTIFY_SOURCE`, or with `-D_FORTIFY_SOURCE=0`:
  about 80 to 90 cases near 1E6144 fail (`reToCx`, `xthRoot`, `lnbeta`, `10pow`, and
  others), a count that varies from run to run, as do the wrong values, such as
  6.4E+6137 where 0 is expected. Values that vary fit a read of memory the code
  did not set, which decNumber's `decFinalize` would make: read, not proved. So a
  pass here on glibc's `_FORTIFY_SOURCE` does not prove that Bionic's hides the
  same fault on the phone
- a release compiled without `-fsigned-char`: refused before it compiles
- a list entry that does not exist: its process exits early, and the run names it
- a summary that counts fewer cases than the test files hold, and a record the
  suite did not count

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
| `run_native_stand_ins_contract.sh` | the glue's `execinfo.h`, which stands in for what bionic lacks at the app's `minSdk`, gives an array upstream's `freeList.c` can read | yes, under AddressSanitizer |
| `run_legacy_printf_contract.sh` | `legacy_printf.c` formats as glibc does, and the app wraps every `sprintf` form | yes, a host-built formatter |
| `run_native_test_seams_contract.sh` | `check_native_test_seams.sh` refuses a library that defines a test seam | yes, built libraries |
| `run_shipped_symbols_contract.sh` | `check_shipped_symbols.sh` refuses a library that exports a test entry point | yes, built libraries |
| `run_core_source_archive_contract.sh` | every published binary carries the core's source and the GMP tarball it links | yes, a fixture repository |
| `run_shipped_build_smoke_contract.sh` | each lane ships, tests, and smoke-launches the library its one PGO profile built | yes, a fake `adb` |
| `run_evidence_abi_contract.sh` | packaging evidence holds an artifact, the bundle included, to the ABIs it must carry | yes, a fixture bundle |
| `run_host_tools_record_contract.sh` | every artifact's evidence records the host tools that generated its code | yes, fake tools |
| `run_published_artifacts_verifier_contract.sh` | `verify_published_release_artifacts.sh` refuses each corruption, and the signer pins hold | yes, synthetic evidence |
| `run_previous_release_contract.sh` | `resolve_previous_release.sh` names the release the release lane counts from | yes, a synthetic release list |
| `run_next_release_contract.sh` | `check_next_release.sh` refuses each release [cutting a release](cutting-a-release.md)'s refusal table lists | yes, fixture repositories |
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
| `run_action_pin_consistency_contract.sh` | anything pinned in more than one file is pinned alike, and no runner label moves by itself ([CI and release workflow](ci-and-release-workflow.md#pins-that-live-in-more-than-one-file)) | yes, fixtures |
| `run_setup_android_packages_contract.sh` | every `setup-android` use names its packages, without the legacy `tools` | text |
| `run_setup_android_composite_contract.sh` | SDK setup lives only in its composite action, which keys each cache on what its install reads and saves it itself | yes, cache-key and save fixtures |
| `run_gradle_cache_contract.sh` | every Gradle job keys its own cache on every build input, and the release caches none ([CI and release workflow](ci-and-release-workflow.md#gradle-cache)) | yes, seeded workflows |
| `run_bridge_tsan_lane_contract.sh` | the bridge TSan lane fails on a race and suppresses no bridge path | yes, fixtures |
| `run_lock_free_signal_atomicity_contract.sh` | every lock-free cross-thread signal is a C11 atomic, touched only through atomic calls | yes, fixtures |
| `run_gmp_build_contract.sh` | `fetch_gmp_source.sh` hands a build only the GMP tarball the defaults pin, and `build_gmp.sh` configures every GMP with its own options into a directory a hash of its inputs names, reused only when every input matches | yes, a fake GMP and a stub `curl` |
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

Every contract runs as `git commit <path>` runs its hooks: an absolute
`GIT_INDEX_FILE` names the index, here a copy of it. A contract that drives a
scratch repository clears `git rev-parse --local-env-vars` first, as
githooks(5) asks; one that does not rewrites that index, and every contract
after it reads the scratch tree. `run_workflow_contracts.sh` fails such a
contract by name and restores the copy for the next one, so a hook's own
index is never exposed, and CI holds the rule without a pathspec commit.

## Which Lane To Run First

The smallest lane that covers a change, by what the change touches.
[CI and release workflow](ci-and-release-workflow.md#jobs) names each CI job's local rerun.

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
  `:app:testReleaseUnitTest` on the release path, as
  [`android-tests`](ci-and-release-workflow.md#android-ciyml) runs it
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
  [build and source layout](build-and-source-layout.md#local-start-to-end-pipeline) says how to
  put the pinned `xlsxio_xlsx2csv` on `PATH`
- sync allowlist, restore-boundary, or upstream overlay contract change: run
  `bash ./scripts/upstream-sync/upstream.sh verify-restore-boundary`, then a
  full build, which re-stages the metadata and fails when an
  [app-module path](build-and-source-layout.md#canonical-versus-staged-native-inputs)
  is present
- pause, wait, or progress change: run
  `scripts/workload-regressions/run_workload_regressions.sh`
- host-core PGO collector, or a change to how a build consumes its profile: run
  `R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh --run-sim-tests --collect-host-pgo`,
  which fails unless the release library's compile database records the profile
- staged-native, simulator, or CI-critical verification change: run
  `./scripts/android/build_android.sh --run-sim-tests`
- GMP pin, GMP build, or native compile flag change: after a release build
  (`R47_RELEASE_CHANNEL=dev ./scripts/android/build_android.sh`), run
  `bash scripts/workload-regressions/run_upstream_suite_android_config.sh`
- workflow change: run `bash scripts/android/run_workflow_contracts.sh`, and
  hold the change to the CI page's
  [rules](ci-and-release-workflow.md#ci-change-rules)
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
