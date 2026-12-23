# Kotlin Shell Architecture

This page maps the Kotlin shell: the single-activity coordinator, helper
ownership, lifecycle, storage, settings, and input flow. Read
`project-and-upstream.md` and `build-and-source-layout.md` first.

## Top-level model

The Android app is a single-activity, view-based shell around a long-lived
native core. `MainActivity` coordinates Android lifecycle, preferences,
settings, and external integrations. It does not own the calculator:
`CalculatorEngine`, a process-scoped object, runs upstream's main loop on a
thread of its own and outlives each Activity, which registers as its
`CalculatorHost` while it exists.

The keypad render path is explicitly spec-first: `MainKeySpecBuilder` and
`CalculatorSoftkeyPainter` resolve `KeyRenderSpec` data for one key, then
`KeyRenderPainter` and `C47TextRenderer` own the shared draw-stage policy.

Use this page for Kotlin-side ownership, coordinator structure, lifecycle, and
storage flow. Read `upstream-interface-surfaces.md` for the upstream bridge
contract, `runtime-hot-paths.md` for the hottest runtime loops, and
`tests-and-contracts.md` for the focused parity and lifecycle regression
surfaces.

## Kotlin Structure At A Glance

This page owns the files under
`android/app/src/main/java/io/github/ppigazzini/r47zen/` that the
[source zones table](project-and-upstream.md#source-zones) does not give to
another page: the activities, settings, shell coordination, storage, and input.
The rendering files are
[ui-rendering-and-gtk-mapping.md](ui-rendering-and-gtk-mapping.md)'s and
the runtime loops [runtime-hot-paths.md](runtime-hot-paths.md)'s; the
table names each.

The sources split into packages by what each may depend on, so a dependency
points one way and the pure core is testable on the plain JVM:

| package | holds | may import |
|---|---|---|
| `core.model` | the native scene's projection, label modes and slots, settings and their defaults, the LCD themes, watchdog and gesture state | nothing of the app's, and no Android |
| `core.geometry` | keypad geometry and policy, the top-label lane solver, the pixel-label scaler, the render spec | `core.model`, no Android |
| `render` | text, key, and softkey painting, fonts, the LCD palette and raster | `core.*` |
| `ui` | the key view and the replica overlay | `render`, `core.*` |
| `storage` | the work directory, document transfer, the saved manual | `core.model` |
| the root | `CalculatorEngine`, the JNI-bound class, its display loop, file gate, and audio | `core.*`, `storage` |
| `shell` | the activities, settings screens, controllers, and input | everything |

`test_kotlin_direction_contract.py` fails an import, or a name the code spells
out in full, against the table, Android or a generated class under `core`, and a
file cycle outside its allowed table. `core` stays in the app module rather than
a Gradle module of its own: Kotlin's `internal` reaches only its own module, so a
split would make public each `internal` declaration of `core` the rest of the app
uses, for a boundary the contract already holds.

## Kotlin Runtime Flow

```mermaid
flowchart LR
    A[MainActivity]
    B[Helper controllers]
    C[CalculatorEngine externals]
    D[Key buffer and service queue]
    E[Calculator thread, upstream main loop]
    F[Published LCD and keypad copies]
    G[NativeDisplayRefreshLoop]
    H[ReplicaOverlayController]
    I[ReplicaOverlay and ReplicaKeypadLayout]

    A --> B --> C --> D --> E --> F --> G --> H --> I
    A --> H
    E -->|up-calls through CalculatorHost| A
```

## Ownership by slice

| Concern | Primary Kotlin owner | Boundary this page cares about | Read next |
| --- | --- | --- | --- |
| activity and settings coordination | `MainActivity`, `SettingsActivity`, `SettingsSwitchPreference` | startup, preferences, PiP, intent routing, helper wiring, and explicit settings-switch widget tinting | `upstream-interface-surfaces.md` |
| native execution coordination | `CalculatorEngine`, `NativeDisplayRefreshLoop`, `NativeKeypadSnapshotStore` | one calculator thread, one UI-side poller, one cached keypad snapshot owner, and one lightweight developer-only performance snapshot path | `runtime-hot-paths.md` |
| overlay and scene coordination | `ReplicaOverlayController`, `ReplicaOverlay`, `ReplicaKeypadLayout` | scene application after layout, including PiP-exit geometry replay, not the geometry formulas themselves | `ui-rendering-and-gtk-mapping.md` |
| storage coordination | `StorageAccessCoordinator`, `WorkDirectory`, `SavedManual` | SAF routing, where each file picker starts, the work-directory tree `SettingsActivity` stores, the saved manual's read grant, save and load ordering | `upstream-interface-surfaces.md`, `tests-and-contracts.md` |
| Android input adapters | `DisplayActionController`, `PhysicalKeyboardInputController`, `PcKeys` | convert Android events into a key, a service request, or a small Android-side action | `upstream-interface-surfaces.md` |

## Architecture boundary

- the native core owns calculator state, command execution, softmenu semantics,
  and most shared keypad state
- `KeypadSnapshot` is the Kotlin projection of native keypad arrays, so
  downstream Android code consumes named fields instead of re-indexing raw
  metadata offsets
- `KeypadLabelModes.kt` plus the stored keypad-label preferences are
  Android-local presentation policy: the main-key mode selects the app-facing
  native snapshot mode, which native composes, `user` included, and Kotlin
  composes only `virtuoso` after decode, while the softkey mode masks decoded
  softkey scene bits before rendering; `menu_label_marker` picks the shape of
  the mark on f and g labels that open a menu, a presentation the native scene
  never sees ([shapes](ui-rendering-and-gtk-mapping.md#typography-and-label-roles));
  and `smooth_labels` draws the labels in the standard face from the font's own
  pixels, their stairs smoothed by triangulation, also unseen by the native
  scene ([how](ui-rendering-and-gtk-mapping.md#typography-and-label-roles))
- `KeypadTopology`, work-directory preferences, and shell
  preferences are Android-local models
- geometry constants, render-spec builders, label placement formulas, painter
  policy, and chrome projection are rendering contracts owned by
  `ui-rendering-and-gtk-mapping.md`, not by this page
- JNI signatures, up-call bindings, and the thread rule are native-interface
  contracts owned by `native-core-and-jni.md` and
  `upstream-interface-surfaces.md`
- no two Kotlin files depend on each other through their types, so each can
  change and be tested alone: a declaration two files share lives in a third,
  the setting defaults in `ShellSettings` beside the descriptors that read them,
  the softkey tuning in `KeyVisualPolicy.kt`, and the font set in
  `KeypadFonts.kt`. The one cycle allowed is `MainActivity`, `SettingsActivity`,
  and `FactoryResetController`, which name each other's classes

## Main coordination flow

Calculator state does not live in `Activity` fields. The durable owner is the
native core, and only the calculator thread runs core code
([runtime hot paths](runtime-hot-paths.md#calculator-thread)).

Main flow:

1. `MainActivity` and helper controllers receive lifecycle, touch, keyboard,
   menu, PiP, and settings work.
2. Native work crosses through `CalculatorEngine`, whose externals do one of
   three things: push a key, queue a service request, or copy what the
   calculator thread published. None of them runs core code, and none takes a
   lock a computation holds. `saveStateNative` alone waits for the calculator,
   and only when it is idle. LCD graph touch stays on the main thread up to the
   push:
   `ReplicaOverlay` hands the touches it intercepts to `LcdGestureRecognizer`,
   a pure state machine in `core.model` whose phase is idle, tracking, panning,
   or scaling; it starts a pan only after the `ViewConfiguration` touch slop,
   keeps a smaller continuation deadband so stationary finger jitter does not
   turn into endless micro-pan updates, reads a double tap only from two
   clean single-finger taps, and reads a two-finger tap only from exactly two
   fingers that both land on the LCD, lift within the double-tap window, and
   never move past the pan's start slop, while the platform's scale detector
   keeps the pinch's factor; `MainActivity` sends a two-finger tap as
   `resetGraphToStartNative` once `GraphGestureFlusher` has dropped the batch
   it holds, so the tap's jitter does not follow it; `GraphGestureAccumulator`
   caps pending pan to a small recent range, slices it into bounded per-apply
   chunks, and clamps pinch scale before JNI, and `GraphGestureFlusher` spaces
   flushes at least 16 ms apart and pushes one batch per flush, which native
   merges while the calculator is busy.
3. `CalculatorEngine.start()` starts the calculator thread once per process,
   with a stack of `THREAD_STACK_BYTES`. A later Activity's call returns at
   once. The thread reaches its host only through the `CalculatorHost` the
   latest Activity attached, so a recreated Activity's predecessor is
   collectable once it detaches in `onDestroy()`. `launchFilePicker`,
   `onFileRequestLost`, `showWarning`, and `showDisplayText` arrive on the main
   thread; the other host methods arrive on the calculator thread, and post
   their Android work to the main handler or hand it to `CalculatorAnswers`.
   What must outlive an Activity stays in `CalculatorEngine`: the one
   `NativeFileRequestGate`, and the toast for a lost write, from the application
   context. An upstream warning is a dialog on the host; with no host it is
   logged, and the latest three wait in `HeldWarnings` for the next Activity to
   attach.
4. `NativeDisplayRefreshLoop` is the single UI-side poller for LCD and keypad
   scene state.
5. `NativeDisplayRefreshLoop` watches packed-display and keypad-snapshot
  generations, refreshes `NativeKeypadSnapshotStore` with the current
  main-key mode code from `ReplicaOverlayController`, and emits a lightweight
  `DeveloperPerformanceSnapshot` for Android-owned observability.
6. `ReplicaOverlayController.currentKeypadSnapshot()` resolves that cached
  `KeypadSnapshot`, which native composed for the main-key mode, `user`
  included, blanks it for `virtuoso`, applies the softkey `graphic` or `off`
  mask, and `ReplicaKeypadLayout` applies scene
  changes after a real layout boundary. Runtime-provided non-null snapshots
  from `NativeDisplayRefreshLoop` also pass through the same softkey-mode mask
  normalization before scene apply.

The performance snapshot stays Android-local. `MainActivity` wires it from
`NativeDisplayRefreshLoop` to `ReplicaOverlay`,
`MainActivityPreferenceController` owns the `show_developer_performance_hud`
preference, and `ReplicaOverlay` may paint the red developer HUD in the top
shell area. This is a manual observability aid, not a runtime-policy seam or a
replacement for real benchmark and profiler work.

This page stops at the coordination boundary. Read
`runtime-hot-paths.md` for cadence, skip gates, and the thread rule;
`ui-rendering-and-gtk-mapping.md` for geometry formulas and label placement;
and `upstream-interface-surfaces.md` for the exact JNI entry points and
up-calls.

## Lifecycle contract

- `onCreate()` executes five startup phases in order:
  `configureActivityShell()` sets the music stream, inflates view binding,
  and sets content view; `initializeStartupControllers()`
  wires `WindowModeController`, `FactoryResetController`,
  `StorageAccessCoordinator`, `DisplayActionController`, and
  `PhysicalKeyboardInputController`;
  `initializeOverlayAndPreferences(...)` binds `ReplicaOverlay`,
  `ReplicaOverlayController`, `MainActivityPreferenceController` with its
  initial pass, which applies the stored LCD palette before the overlay's first
  draw, deferred overlay preference application, and the settings-discovery
  tap handler;
  `startCalculator()` passes the autosave setting to native, calls
  `CalculatorEngine.start()`, and creates the display loop; `handleInitialIntent()` routes
  factory-reset intents after the
  shell and runtime are ready.
- `onNewIntent()` is the reuse path for root-activity actions such as the
  controlled factory-reset request. `MainActivity` is exported, so that request
  carries a token this process made, and an intent from another app does not reset.
- `onStart()` attaches this Activity as the host, starts the audio thread if it is not
  running, with an empty queue, since tones a program queued while no thread played
  belong to a moment past, tells native the host is visible, starts the display loop,
  and starts `CalculatorWatchdog`, which `onStop()` ends. Once a second it reads
  `unansweredMsNative()`, how long the calculator has run with no poll, 0 while it
  waits for a key, a sleep, or a picker. A program's SOLVE or INT runs its function
  as a nested engine that upstream never lets poll, so no key stops one that does
  not converge, and none stops a running program's `READP` or `IMPORTr` waiting for a
  provider that does not answer
  ([native core and JNI](native-core-and-jni.md#file-io-boundary)). After 10 s the watchdog offers
  a restart, once per such silence, and its message names both. The
  restart starts the Activity again in a new process from the last save and saves
  nothing from the stuck run. `MainActivity`
  is exported, so a second instance can sit on the first, and on a large screen or in
  desktop windowing two can run side by side. Android starts the Activity coming back
  before it stops or destroys the one leaving, so the last one started speaks for the
  calculator. `CalculatorHostSlot` holds that rule over every live and every started
  Activity: the stop of one while another is started does nothing, the end of the
  current one hands the host to the last started, else the last live, and the end of
  one stops the audio only when no host is left. A picker's answer goes only to the
  Activity that launched it or to what Android recreates from it, which keeps its
  `hostId` in its saved instance state, so only that id owns the request, and only its
  finish cancels it.
  `onStop()` is the first point at which the system may kill the process, and PiP's
  close arrives there with no pause before it. It stops the display loop, hands
  `DataFolderMirror` its copy of the core's prints to run on its own worker, and for
  the last Activity started to stop `CalculatorEngine.onHostStopped(...)` does three things in order: it releases a
  key still down, since `wait_for_key_release(0)` holds the calculator thread until
  a release arrives; it queues a save, when `auto_save_minimize` is on and no factory
  reset is in progress; and it tells native the host stopped, which parks the
  calculator thread at rest. A running program or computation goes on: its next
  poll runs the queued save, and the state it ends in is saved again at the next
  rest.
- An idle calculator, or one already saving, finishes that save inside
  `SAVE_FENCE_MILLIS`, and the save is
  display-passive: `saveCalc` does not touch the LCD. A calculator in a computation,
  a program's pause, or a parked file request cannot answer, so the wait gives up
  after a short grace period and the save stays pending until it can run
  ([runtime hot paths](runtime-hot-paths.md#calculator-thread)). If the process dies first, the
  last completed save stands, whole. `auto_save_minimize` also governs the idle
  checkpoint, the save before a picker, and the save after OFF, whose default action
  minimizes the app, through `setAutoSaveNative`. This is read
  from the code and held on the host; none of it has run on a device.
- `onResume()` lets the overlay-side resume path run without forcing a native
  LCD redraw, and queries no document provider: the work directory is checked
  when a file request needs it. The app asks for no directory at startup. A
  normal Settings round-trip must preserve the current calculator snapshot.
- `MainActivity` overrides no `onPause()`. Entering PiP pauses without stopping,
  so it neither saves nor parks.
- `onCalculatorOff()` is the up-call that follows OFF, once the calculator has
  saved: it posts `moveTaskToBack(true)`, or `finishAndRemoveTask()` when
  `force_close_on_exit` is on. The calculator thread goes back into the main
  loop, so the next launch finds a running calculator.
- `onDestroy()` cancels, when the activity is finishing, a launched picker that has
  not answered, since its result will never arrive. A recreated Activity leaves the
  picker alone, because the `NativeFileRequestGate` lives in `CalculatorEngine` and
  the new Activity receives the answer. A load's private copy carries the ticket
  `beginTransfer()` gave, so a copy that outlives its canceled request closes and
  answers no later one. It stops the display loop and detaches as the
  host. Finishing does not stop the calculator, whose thread lives as long as the
  process.
- A factory reset is the one path that ends it.
  `CalculatorEngine.stopForFactoryReset()` asks for no save, which turns
  `r47_save_settled()` into a no-op, and joins up to `STOP_JOIN_FENCE_MILLIS`.
  `FactoryResetController.handleDestroy(...)` then clears internal app data and ends
  the process, whether or not the thread returned: a program that never polls cannot
  save into the wiped directory, and the alarm's relaunch starts with every native
  static fresh. `FactoryResetControllerTest` holds the wipe and the end of the
  process on the controller alone, with no calculator thread, and the calculator
  thread harness holds that a stop with no save ends a computation and writes
  nothing; no test wipes with the thread still running.
- `onPictureInPictureModeChanged()` routes PiP state through
  `ReplicaOverlayController`, which switches the overlay between normal shell
  mode and PiP mode and treats PiP exit as a geometry-replay boundary for the
  current keypad snapshot.
  `WindowModeController.handlePictureInPictureModeChanged()` hands the change
  over inside the callback, not in a posted message: a traversal the window's
  resize has already scheduled holds plain messages behind its sync barrier, so
  a posted switch would let it lay the whole keypad out, and draw it, at the
  PiP size first. `WindowModeControllerTest` holds the handover inside the
  callback.
- `WindowModeController.enterPictureInPicture()` is the PiP entry seam. It
  always builds `PictureInPictureParams` with the LCD's fixed `400 x 240`
  width-over-height ratio instead of the portrait shell bounds, so Android PiP
  tracks the native LCD contract rather than a device-window snapshot.

Activity Result launchers are registered during
`initializeStartupControllers()` when `createStorageAccessCoordinator()` calls
`StorageAccessCoordinator.registerLaunchers()`. Helper construction must stay
side-effect free after resume so tests can call `deliverLoadResult()` and
`deliverSaveResult()`
without violating the Activity Result lifecycle contract.

Focused verification for this lifecycle contract lives in
`DisplayLifecycleInstrumentedTest.kt`, `StorageAccessCoordinatorTest.kt`,
`WorkDirectoryTest.kt`, `StorageAccessCoordinatorInstrumentedTest.kt`,
`DocumentLoopInstrumentedTest.kt`, which drives the registered launchers through a
real file request, and `MainShellThemeTest.kt` as mapped in
`tests-and-contracts.md`.

## Input surfaces

The Kotlin shell accepts input from five paths:

- on-screen keys built by `ReplicaKeypadLayout`
- accessibility click activation on those same key views once they hold focus,
  each announced as a button with a name in words: `KeySpeech` speaks the R47
  fonts' private glyphs by function (x squared, not ROMAN NUMERAL THREE), any
  other glyph by the define in upstream's `src/c47/fonts.h` that spells it
  (U+0378 is `STD_x_BAR`, "x BAR"), from a table the build's
  `generateUpstreamGlyphNames` writes from that file, and Zen or hidden
  softkey labels keep the name of the labels they hide. A main key's name has
  one writer, `CalculatorKeyView.refreshMainKeyRenderSpec`, which every layout
  pass and press runs, so the name Zen keeps survives both
  (`ReplicaOverlayControllerLabelModeTest.kt`)
- physical keyboard events, which `PhysicalKeyboardInputController` sends as PC
  keys in `PcKeys`' X11 terms
- the projected top-bezel main-menu button coordinated by
  `DisplayActionController`
- a mouse or trackpad, as Android's large-screen input guidance tests one:
  a right click anywhere on the replica presses no key and opens the
  main menu, a left click presses a key as a tap does, the wheel over the LCD
  zooms the graph as a pinch does (`GraphTouchVisualPolicy.WHEEL_NOTCH_SCALE`
  per notch, under the same switch), and every key and the menu button show the
  hand pointer

A PiP window is not a path: the system takes every touch on it for its own
controls, so the app receives none
([PiP](https://developer.android.com/develop/ui/views/picture-in-picture)).

The LCD is a bitmap, so a screen reader reaches the display through
`ReplicaOverlay.lcdAccessibilityNode`, a child laid over the LCD window of the
current chrome. Its description is the display's text, a polite live region
speaks a new one, and an error the screen shows is also the node's error
(`AccessibilityNodeInfo.setError`). While an accessibility service runs, every
LCD frame restarts a wait of `DISPLAY_DESCRIPTION_SETTLE_MS` (300 ms), so a typed
number or a running program asks once, after it, through `describeDisplayNative`;
the calculator answers when it is at rest, and requests that come while one waits are
that one, so a program is read once, at its stop
([upstream interface surfaces](upstream-interface-surfaces.md)). With no service running, nothing is
asked. A keypad rebuild keeps the node (`clearReplicaViews`).

Each path ultimately resolves to a key or a PC key on the FIFO, a service request,
or a small Android-side action.

Every key, from the keypad and the physical keyboard, goes through the one
FIFO in `hal/keys.c`, in the order it was pushed, and Kotlin never decides what a
key means. `R/S` and `EXIT` have no path of their own: a running program or a
long operation polls the buffer and sees them
([runtime hot paths](runtime-hot-paths.md#what-a-key-does-during-a-computation)). A touch the
platform cancels sends `KeyInput.Cancel` instead of a release, and
what the press had left to do on its release does not happen: a function does not
run, a single step does not step, and an `ASSIGN` does not assign. What upstream does
on the press itself stays done: a digit is already entered.

The on-screen keypad takes one key at a time, as the hardware scans it:
`ReplicaOverlay` disables motion-event splitting, so a second finger reaches
the first touched key view as `ACTION_POINTER_*`, which the key listeners
ignore. The core keeps one pressed key and has one release code for every key,
so a second `ACTION_DOWN` on another key would leave the first key pressed with
no release.

The physical keyboard maps nothing in Kotlin. `PcKeys` turns each Android key
event into what X11 gives upstream's GTK simulator, the keysym and the modifiers
before the event, and `PhysicalKeyboardInputController` sends every press and
release (`sendPcKeyNative`). On the calculator thread `pc_keyboard.c`, a port of
GTK's own handler, decides what the key does in the mode it lands in: a shortcut
row, a typed character, a hex digit, a register name, or a key click
([upstream interface surfaces](upstream-interface-surfaces.md#input-dispatch-contract)). A key that is
no PC key, such as Back or a volume key, stays with Android. Ctrl+C, Ctrl+D, and
Ctrl+A copy X, the stack, and every register through GTK's own commands. Two keys
also reach the app's menu, which GTK has no counterpart of: Ctrl+V runs `Paste
Number` and still reaches the calculator, where GTK binds nothing to it and it
only marks Ctrl as used, so the Ctrl release toggles no shift; and the
keyboard's Menu key, no PC key, opens the main menu. A Shift or Ctrl whose up
Android cancels, as it does when focus leaves the window, goes as a cancel
(`cancelPcKeyNative`), which ends the key and toggles no shift: it was not let go
on purpose. Any other canceled up is still sent as a release.

`Paste Number` enters one real or complex number, or refuses the clip whole, since
a number typed from part of a clip is a wrong number on the stack. `PasteNumber.kt`
refuses text it cannot read as one number: a date, two numbers, `1,234` (1.234 or
1234 by locale), digits other than ASCII, or digits apart by any Unicode space,
a no-break space among them. Its classes are spelled out, since `\d` and `\s` match
Unicode on Android and ASCII on the JVM that runs its tests. `pasteNumberNative` then queues one service request, so a clip
pasted during a computation waits for rest instead of being lost, and a full
queue refuses it. At rest `r47_paste_number` enters the items through
`processKeyAction`, below the key tables, in one call on the calculator thread, so
USER assignments, a pending shift, and the multi-press timers cannot turn a digit
into a function and no key press can land inside the number. The answer returns
through `onPasteResult`, and only a refusal shows a toast.

It refuses when the core would read digits as something else: alpha entry, a
parameter prompt, a catalog, or a matrix cell the user is still typing. A number with
its unit still open closes first if the core can read the unit; if not, the clip is
refused and the entry stays as typed. The digits
enter as typed digits do, so the last short integer base applies to them. It also
backs the entry out when the core drops a token, which number entry does with no
error: a digit past the display width, an exponent digit past the `RNG` setting,
the radix mark in integer input mode. The width depends on the grouping settings,
so no fixed length guards it. `PasteNumberTest.kt` locks clip text to tokens,
`DisplayActionControllerTest.kt` locks the one request and the refusals,
`CalculatorAnswersTest.kt` locks the answer,
`clipboard_overflow_harness.c` locks tokens to stack values against the live core,
and `calculator_thread_harness.c` locks a paste across a computation
([tests and contracts](tests-and-contracts.md)). It does not paste dates, times, tagged angles,
matrices, or strings.

`ReplicaOverlay` also owns the shell-level focus policy for the physical-
keyboard path. It stays focusable in touch mode, blocks descendant focus
navigation, and keeps touchscreen focus from suppressing the shell, so the
first DPAD event reaches `MainActivity` and the physical-keyboard controller
instead of Android focus search on keypad descendants.

## Persistence model

- the app holds one calculator state, `backupR47.cfg` in the app's files
  directory, and `SAVE` and the automatic save are `SAVFILES/R47.sav` and
  `SAVFILES/R47auto.sav`: upstream's simulator names, from its `hal/io.h`.
  An install from before 0.3.0 named all three with a slot number, `_0`;
  `hal/io.c` moves each such file to the new name once, when the base path is
  set, never over a file of the new name. `AppPreferences.NAME` is the shared
  preferences file every setting uses, and `AppPreferences.RETIRED_SLOTS_NAME`
  is the slot list those versions wrote, which a factory reset deletes
- SAF-backed user files remain outside the internal app directory contract
- `DataFolderMirror` copies the files the core writes by a relative name in
  `<filesDir>/DATA`, its working directory, to the work directory: prints to DATA and
  captures a `SNAP` left unnamed to SCREENS, as the firmware files them. When the
  Activity stops it copies, on its own worker, each file whose time or size changed
  since its last copy, whole, making a new one as `application/octet-stream` so a
  provider keeps its name. A copy that fails is made at the next stop. With no work
  directory the app can write, the files wait, and the user is told once for each new
  print that a Work Directory gets them. The private files are never deleted, so
  Auto Backup leaves `DATA` and the record of copies out: a program that `SNAP`s in
  a loop would grow them past the 25 MB an app's backup may hold, where Android
  stops backing the app up, and the copies are the user's already
- the work directory is chosen in one place: `SettingsActivity` launches
  `OpenDocumentTree()` and stores the pick through
  `WorkDirectory.persistSelectedTreeUri(...)`, the persistable grant plus the
  stored tree, its only caller. The app asks for none at startup. A file request
  whose stored tree the app can no longer reach starts its picker with no folder,
  so the system picker opens where it last was (`PickerStart`,
  `PickerStartTest.aWorkDirectoryTheAppCannotUse_isNotAskedForAFolder`)
- no provider call runs on the main thread, since a provider is another app and a
  binder call to it can block for as long as it takes to answer. A file request finds
  where its picker starts on the calculator thread, which waits for the answer anyway:
  `PickerStart` gives the work directory's folder for the file type, made for a save
  and only found for a load, so a canceled load leaves no folder, or the work
  directory itself with no such folder. Settings shows the
  stored Work Directory at once and changes the summary only if `ProviderLookup`'s
  worker finds it gone; the saved manual's tap and pick ask on that worker too
- the work-directory contract is a user-facing SAF tree, not a replacement for
  the app-internal native base path
- a setting's default has two holders that must agree: `root_preferences.xml`,
  which Settings shows while nothing is stored, and the `DEFAULT_` constant of the
  class that reads the key, which every read passes; `AudioEngine` starts from the
  beeper's constants until the stored values arrive.
  `SettingsPreferenceSummaryTest` holds the pairs and
  `test_settings_default_reads_contract.py` the reads
- `SavedManual` keeps a read grant to the one PDF the user picks in Settings and
  the name it had, and `SavedManualEntries` hands it to a PDF app with
  `ACTION_VIEW`, so a downloaded manual reopens in one tap with no network and
  no storage permission. A tap asks the provider whether the file can be reached,
  and a pick asks for its name, both on `ProviderLookup`'s worker, and the file
  opens with the answer; opening Settings asks nothing, and the no-PDF dialog
  shows the stored name. A document it cannot reach stays remembered until the user picks
  another, because a removed card can come back; a new pick releases the old
  grant. A provider can answer for a file that is gone, as Downloads does for a
  raw path, and the PDF app then reports it. A picker that gives no lasting
  grant opens the file once. With no PDF app a dialog offers the hosted manual
  and opens nothing until asked, because that copy needs a network and may be
  another version
- deleting the preferences does not end a grant, so a factory reset also releases
  every persisted grant through `FactoryResetController`
- `android/app/src/main/res/xml/backup_rules.xml` and, for cloud backup and device
  transfer alike, `android/app/src/main/res/xml/data_extraction_rules.xml` exclude
  the same files: `R47WorkDirPrefs.xml`, the work-directory and saved-manual URIs,
  because a SAF grant is device-specific; the retired `R47Slots.xml`; the state
  file's temporary copy, `backupR47.cfg.tmp`, and its restore marker,
  `backupR47.cfg.restoring`; and `DATA` with `R47DataFolderMirror.xml`, its record
  of copies (above). The state file and the other preferences go into a backup. No
  test holds the two files to each other

## Current platform shape

- the app is view-based and uses view binding, and stays so by decision, not by
  default: no defect needs Jetpack Compose, the keypad and LCD are drawn on a
  `Canvas` under either toolkit, and a move would rewrite every screen for no
  change a user sees. Revisit it when a feature needs something only Compose
  offers
- `MainActivity` remains portrait-first in the manifest for shell fidelity.
  From targetSdk 36 the platform ignores that lock on large screens (smallest
  width 600 dp and up), so there the activity takes whatever window it gets and
  `ReplicaOverlay` letterboxes the replica into it; the lock still holds on
  phones. The lock alone would make Google Play require a portrait screen and
  hide the app from devices that report none, and Play Console refuses to send
  such a release for review; the manifest therefore declares
  `android.hardware.screen.portrait` with `android:required="false"`, which
  changes what Play filters and nothing on a device
- the application is explicitly resizable, which decides multi-window support
  on screens below smallest width 600 dp. On larger screens the platform
  ignores `resizeableActivity` and the portrait lock, the activity fills
  whatever window it gets, and a system letterbox appears only if the user
  picks one in the device's aspect ratio settings
- Picture-in-Picture is enabled
- settings live in a separate non-exported `SettingsActivity`
- `MainActivity` installs one projected top-right orange-left and blue-right
  rectangle touch target into `ReplicaOverlay` after keypad rebuild. The
  visible marker sits near the LCD top edge, but the touch zone extends around
  and above it.
  `DisplayActionController` anchors the shell popup there for `Settings`,
  `Copy...`, `Paste Number`, and `Picture in Picture`. `Copy...` opens a
  dedicated follow-up popup that mirrors the upstream desktop clipboard actions
  with `Copy X Register`, `Copy Stack Registers`, and `Copy All Registers`.
  Both popup layers use a dedicated dark popup theme so device light mode can
  never flip the shell menu to a light surface, while `ReplicaOverlay` treats
  only the projected marker as the settings target, not the full top bezel, and
  dismisses the onboarding card on the first shell touch while LCD graph touch
  is on; with it off, the card waits for a menu tap
- `SettingsActivity` is Preference-based and its host layout is adaptive: the
  base `settings_activity.xml` uses `ConstraintLayout`, and
  `layout-w600dp/settings_activity.xml` centers the preferences inside a
  bounded `MaterialCardView` panel for larger or resizable windows
- the settings-owned activity stack uses the dedicated
  `Theme.R47.Settings` dark Material 3 theme from `AndroidManifest.xml`, so
  settings, the notice screens, and settings-owned dialogs do not fall back to
  white surfaces when the device stays in light theme
- the notice screens are `RepoNoticeIndexActivity` over an asset index and
  `NoticeAssetActivity` for one text. The repo-owned notices come from
  `android/compliance/repo-notices/components.json`, one for each component the
  SPDX inventory names outside Maven, under its declared license: PCG's
  copyright with the Apache 2.0 text beside it, decNumber, GMP's notice with the
  LGPL version 3 and GPL version 2 texts from its release, xlsxio, and the GPL;
  the Android library licenses come from the `oss-licenses` Gradle plugin,
  which reads each runtime dependency's POM and embedded license, and from
  `generate<Variant>LibraryLicenseAssets` in `app/build.gradle`, which turns
  its output into `library-licenses/NOTICE-INDEX.json`. Where the plugin's
  entry for a Maven library is only the Apache 2.0 URL, the entry shows one
  shared copy of the tracked
  `android/compliance/repo-notices/source-texts/apache-2.0.txt`, and the task
  fails on any other entry that is only a link. The app links no
  license-viewer library: `play-services-oss-licenses` pulls in Compose, Play
  services, and Guava for that one screen. A debug variant lists the plugin's single placeholder entry
- `root_preferences.xml` sets the user-facing behavior copy for
  `fullscreen_mode` and `force_close_on_exit` from `strings.xml`; those
  summaries stay fixed and describe what enabling each toggle does instead of
  duplicating the visible on or off state
- `MainActivity` keeps the calculator shell dark even on a light-themed
  device: `Theme.R47` is a fixed dark Material 3 theme, not a DayNight theme,
  and the phone light or dark setting must never change the app theme.
  `DisplayActionController` also wraps popup menus in the dedicated dark
  `Theme.R47.PopupMenu` context so that invariant still holds if future work
  touches activity theming. The projected main-menu affordance stays on that
  same dark shell surface instead of depending on a hidden top-bezel gesture
- every activity draws edge to edge on every API level, the layout targetSdk
  35 and later enforces, through `SystemBarInsets.kt`: transparent bars with
  light icons over the activity's own dark background, and a root padded by
  the system-bar and display-cutout insets. The Settings-family screens always
  pad; `WindowModeController` pads the main screen by them only while
  fullscreen is off, and in fullscreen hides the bars and pads by the caption bar
  alone, which a desktop window keeps for its controls and a phone does not
  have. The root
  consumes the insets, so no descendant pads for them again, and
  `ReplicaOverlay` projects the calculator into whatever size that leaves
- Every stored setting but the three haptic ones has one descriptor in
  `ShellSettings.kt`, its key, its default, and how a stored value reads: a
  boolean as stored, a number clamped to its range, a choice parsed with an
  unknown string reading as the default, and the LCD theme moved from the
  legacy `lcd_mode` key. `ShellSettings.read` reads them all into one immutable
  value and returns, beside it, the fixes that store a value read as another
  back, so Settings shows what the shell applies; it names no Android type.
  `MainActivityPreferenceController.kt` reads the value on start and after
  each change, stores the fixes in one edit, and applies the changed key's
  effect; `MainActivity.kt` and `SettingsActivity.kt` read a setting through
  its descriptor. `HapticFeedbackController.kt` reads the haptic settings
  together, since the Android default applies only at the default strength
- LCD appearance stays on a curated Android-local theme list owned by
  `LcdTheme.kt`, which `LcdThemePolicy.kt` resolves to a palette; the
  `lcd_theme` descriptor normalizes stored values, `lcd_luminance` is clamped to
  `MIN_LCD_LUMINANCE..MAX_LCD_LUMINANCE`, and the controller routes the optional
  `lcd_negative` inverse-display toggle before `MainActivity.kt` applies the
  selected palette
- `show_developer_performance_hud` is a developer-only Android setting.
  `MainActivityPreferenceController.kt` reads that toggle plus the companion
  `developer_performance_hud_window_millis` slider, pushes the toggle to
  `ReplicaOverlay.kt`, and keeps both values, which `NativeDisplayRefreshLoop.kt`
  reads each frame through lambdas `MainActivity` hands it, while the
  loop supplies the sampled `DeveloperPerformanceSnapshot` label data used by
  the overlay. The fixed settings copy names those fields as UI Hz, LCD Hz,
  dirty-row percent, and LCD update ms (`Upd` on the HUD: copy, decode, and
  redraw request, not the copy alone). The first field is the UI-thread
  `Choreographer#doFrame(...)` cadence, not the phone panel's raw refresh
  rate. The second field counts accepted non-empty packed LCD snapshot copies,
  not raw native row writes. Read `runtime-hot-paths.md` for the default
  `500 ms` sample window, the `100..1000 ms` clamp, and the exact `DR` and
  `Upd` semantics.
- keypad haptics are Android-view concerns first: `ReplicaKeypadLayout` uses
  press-only keypad haptics for calculator interaction. `ACTION_DOWN`
  uses `HapticFeedbackConstants.VIRTUAL_KEY`, while `ACTION_UP` clears pressed
  state and sends `KeyInput.Release` and `ACTION_CANCEL` clears it and sends
  `KeyInput.Cancel`,
  neither with a release pulse. `HapticFeedbackController` owns the three
  preference-driven states
  behind that press path: `haptic_enabled` is the master gate,
  `haptic_use_android_default` is a dependent default-on toggle, and
  `haptic_keypress_duration_ms` is a custom `0..100 ms` slider that only
  applies when the Android-default toggle is off. With the default toggle on,
  the controller uses the Android view path alone: when the view declines, which
  on API 32 and below is how the system says the user turned touch feedback off,
  nothing vibrates. With it off, positive
  values switch to short app-owned one-shot press pulses that intentionally
  override the system touch-haptics setting, while `0 ms` means no app pulse
- haptics, audio, fullscreen state, LCD display theme, keypad
  label modes, touch-zone overlays, and the developer-only performance HUD are
  preference-driven Android concerns
- `SettingsFragment` keeps the haptics surface intentionally lean and
  duration-focused: `Haptic feedback` is the master switch,
  `Use system duration` is the dependent toggle that keeps the stock Android
  press response on by default, and `Custom duration (ms)` is the right-value
  `SeekBarPreference` that only enables when the app is in custom mode

## Kotlin-side change rules

- Keep `MainActivity` as a coordinator, not as a second calculator engine.
- Keep blocking work off the main thread.
- Add new Android integrations through focused helper types when they do not
  belong in `MainActivity`.
- Keep `registerForActivityResult()` calls in the unconditional activity or
  fragment initialization path, not in helper constructors or late callbacks.
- When adding a native call, update the Kotlin external declaration and the JNI
  registration table together.
- When a feature needs both Android lifecycle logic and native execution,
  prefer a small Kotlin coordinator plus a service request that answers through
  an up-call instead of splitting state across both sides.
- Never run core code from another thread. A new native pushes a key, queues a
  service request, or copies what the calculator thread published.
- If a new feature needs durable calculator state, decide first whether the true
  owner is the native core or Android preferences.
