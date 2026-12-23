# UI Rendering And GTK Mapping

This page covers geometry ownership and rendering rules. Read
`kotlin-shell-architecture.md` for lifecycle ownership and
`upstream-interface-surfaces.md` for the scene-export contract and
`runtime-hot-paths.md` for the refresh hot paths. Read
`tests-and-contracts.md` for the geometry, fixture, and visual-regression
surfaces.

## Rendering Flow

```mermaid
flowchart LR
  A[Native LCD and keypad export]
  B[KeypadSnapshot and LCD pixel buffers]
  C[ReplicaOverlayController]
  D[ReplicaKeypadLayout]
  E[CalculatorKeyView and CalculatorSoftkeyPainter]
  F[ReplicaOverlay projection and invalidation]

  A --> B --> C --> D --> E
  B --> F
  E --> F
```

## Geometry owners at a glance

- `R47Geometry.kt` owns the logical canvas, keypad constants, borderless shell
  geometry, and LCD pixel contract.
- `ReplicaChromeLayout` owns projection from logical canvas into the current
  window.
- `ReplicaOverlay` owns shell drawing, LCD bitmap updates, and touch-to-logical
  projection.
- `KeypadTopology` owns the Android-local 43-key lane, family, and column map.
- `ReplicaKeypadLayout` owns key placement, touch-cell geometry, and row-local
  label-lane solving.
- `CalculatorKeyView` and `CalculatorSoftkeyPainter` own per-key spec
  resolution, custom drawing, and softkey-specific rendering.

## Geometry contract stack

| Contract surface | Owner chain | Source of truth | Locked by |
| --- | --- | --- | --- |
| logical canvas, borderless shell frame, and LCD frame | `R47ReferenceGeometry`, `R47AndroidChromeGeometry`, `R47LcdContract` -> `ReplicaChromeLayout` -> `ReplicaOverlay` | `scripts/r47_contracts/data/r47_physical_geometry.json`, `scripts/r47_contracts/data/r47zen_ui_contract.json`, and `scripts/r47_contracts/derive_shell_geometry.py` | `scripts/r47_contracts/test_shell_geometry_contract.py`, `ReplicaOverlayGoldenTest.kt` |
| shared touch grid and key slots | `KeypadTopology` -> `ReplicaKeypadLayout` | `scripts/r47_contracts/data/r47_physical_geometry.json` plus `scripts/r47_contracts/derive_touch_grid.py` | grouped `scripts/r47_contracts` validation lane, `KeypadFixtureContractTest.kt` |
| top-label lane placement | `TopLabelLaneLayout` -> `ReplicaKeypadLayout` -> `CalculatorKeyView` | `TopLabelLaneLayout.kt` and `R47TopLabelSolverPolicy` | `TopLabelLaneLayoutTest.kt`, `KeypadTopLabelLayoutTest.kt` |
| per-key label offsets and body geometry | `R47KeySurfacePolicy`, `R47LabelLayoutPolicy`, `R47TopLabelSolverPolicy` -> `MainKeyFrame` -> `MainKeySpecBuilder.build()` -> `KeyRenderSpec` | `scripts/r47_contracts/data/r47zen_ui_contract.json`, `scripts/r47_contracts/derive_key_label_geometry.py`, `scripts/r47_contracts/derive_key_visual_policy.py`, `KeyRenderSpec.kt` | `scripts/r47_contracts/test_key_label_geometry_contract.py`, `scripts/r47_contracts/test_key_visual_policy_contract.py`, `CalculatorKeyViewRenderSpecTest.kt` |
| softkey visuals and overlay states | `CalculatorSoftkeyPainter.buildRenderSpec()` -> `KeyRenderSpec` | native scene roles plus `KeyVisualPolicy` constants and `scripts/r47_contracts/data/r47zen_ui_contract.json` softkey geometry fields; the live fill split is gray-32 for native clear-scene empties, gray-64 for populated standard or barred items, and gray-96 for reverse submenu items, and row-decoration bits like dotted-row or preview targeting do not change that content split | `CalculatorSoftkeyPainterContractTest.kt`, `CalculatorSoftkeyPainterCanvasTest.kt`, `ExportedKeypadFixtureRenderTest.kt` |

## Shell projection contract

- the live logical canvas is the measured reference frame `1820 x 3403`
- all shell projection, LCD placement, keypad children, and touch zones resolve
  from that logical canvas before projection into the current window
- `chrome.native_shell_draw_corner_radius` is `0`, so the native shell keeps no
  painted outer body and retains only the projected top-right menu affordance
  zone plus LCD frame as shared shell chrome
- the Android shell ships one adaptive projection path with one shared
  visible-frame trim of `48 / 49 / 48 / 56`
- `chrome.lcd_windows` keeps one native LCD rectangle on that shared canvas:
  `85 / 242 / 1650 / 990`
- the native LCD stays horizontally centered on the `1820` logical canvas and
  preserves the exact integer `400 x 240` frame-buffer aspect ratio while its
  bottom edge aligns with `softkey_touch_row_top`; the last LCD pixel row is
  `1231` and the first softkey touch-row pixel is `1232`
- `ReplicaOverlay` projects one borderless native shell surface from the shared
  logical contract
- `ReplicaKeypadLayout` owns one normalized shared touch-cell map, and
  `MainActivity` installs one projected top-right orange-blue marker touch
  target through `ReplicaOverlay.addReplicaView(...)`, so `ReplicaOverlay`
  treats only that marker, not the whole top bezel, as the settings target
- `DisplayActionController` keeps the Android shell menu replica-first by
  keeping `Settings`, `Copy...`, `Paste Number`, and `Picture in Picture` on
  the primary popup, then opening a follow-up `Copy...` popup for the
  upstream-style clipboard exports on that same projected top-right affordance.
  Both popups are forced through the dark popup theme so phone light mode can
  never change shell menu surfaces, and the retained onboarding card clears on
  the first shell touch while LCD graph touch is on, instead of waiting for a
  menu tap
- PiP uses the LCD-only contract: `WindowModeController` requests the exact
  native `400 x 240` width-over-height ratio, then `ReplicaOverlay` draws the
  LCD full-window, so the native shell projection does not change PiP geometry.
  The window takes no input: the system keeps every touch on it

Projection is the first owner to inspect when the whole shell, LCD frame, and
keypad all look correct locally but are globally misplaced together.

## Display and scene handoff

- the native core exports one `400 x 240` LCD pixel buffer plus separate keypad
  metadata and label arrays
- `KeypadSnapshot.fromNative(...)` decodes those arrays into named Kotlin
  fields; downstream Android code should not re-index raw metadata offsets
- `NativeDisplayRefreshLoop` is the only UI-side poller for LCD and keypad
  state; this page covers ownership while `runtime-hot-paths.md` covers the
  cadence and skip gates
- `ReplicaOverlayController` owns geometry-triggered same-snapshot replay for
  the keypad path. The overlay bind and PiP exit mark a geometry
  change, wait for a real overlay layout boundary, then replay the current
  scene once.
- `ReplicaChromeLayout` owns the native LCD rectangle and shell projection.
  Change that geometry there instead of branching the draw path in
  `ReplicaOverlay`.
- the replica is left to right in every language. `ReplicaOverlay` places its
  children by absolute position and sets `LAYOUT_DIRECTION_LTR`, so its key
  views do not inherit an RTL window's direction, and each key computes its
  body from its own top-left corner, so no body moves to the other side of its
  cell while the rows stay put.
  `ReplicaOverlayLayoutDirectionTest` holds every key body in an RTL window to
  its place in an LTR one
- `ReplicaOverlay.updatePackedLcd(...)` is the live LCD handoff. Its
  `PackedLcdRaster` decodes each packed row whose transport flag is set --
  native sets it only on rows whose pixels changed -- or every row of the
  first frame it receives, into the backing `Bitmap`, and the overlay requests
  one redraw, with no rectangle, which the platform would ignore. It is the only
  way a frame reaches the bitmap; the tests drive it with packed frames too
- the animated settings-discovery hint stays Android-owned in `ReplicaOverlay`,
  but its banner geometry and `StaticLayout` are cached and rebuilt only on a
  real size or layout change, so `dispatchDraw()` updates the pulse stroke and
  reuses the prebuilt text layout. Its text is in sp, so it follows the system
  font size, and the card's height is the text's. With animations off (Remove
  animations, or an animator duration scale of 0) the card is drawn still and
  asks for no next frame. The card is painted, so no screen reader sees it:
  while it shows, `onSettingsDiscoveryHintShown` has `MainActivity` give the
  main menu button a description that carries the welcome, in words rather
  than the colors the card points at
- keypad content and state stay native-owned, while Android owns measurement,
  projection, and drawing
- `LAYOUT_CLASS_ALPHA` hides the unused fourth-label text but keeps the spacer
  reserved so XEQ/PROG and related alpha scenes stay on the canonical painted
  key body width

## Measured keypad geometry

`ReplicaKeypadLayout` places all 43 keys from `R47ReferenceGeometry` in the
same `1820 x 3403` logical canvas used by shell projection. `KeypadTopology`
owns the Android-local 43-key lane, family, and column map that the layout code
consumes for view construction and touch-row membership. The live constants are:

- standard left: `134`
- standard pitch: `272`
- standard key body width: `192`
- matrix first visible left: `465`
- matrix pitch: `331`
- matrix key body width: `228`
- enter width: `462`
- measured row height: `144`
- row step: `260`
- softkey touch-row top: `1232`
- softkey row top: `1290`
- first small-row top: `1550`
- enter-row top: `2070`
- first large-row top: `2330`
- non-softkey view height: `236`

The row families resolve as:

```text
softkey_x(c) = 134 + 272 * c      where c = 0..5
softkey_y = 1290

small_row_x(c) = 134 + 272 * c    where c = 0..5
small_row_y(r) = 1550 + 260 * r   where r = 0..1

enter_key_x = 134
enter_key_y = 2070
enter_key_width = 462
enter_row_small_x(c) = 134 + 272 * c   where c = 2..5

large_row_left_x = 134
large_row_matrix_x(c) = 465 + 331 * c where c = 0..3
large_row_y(r) = 2330 + 260 * r        where r = 0..3
```

Rendered slot and body rules:

- softkeys use `192 x 144` outer slots and a `2`-pixel draw inset on each side
- small-row standard keys use `272`-unit slots and `192`-unit bodies inside a
  `236`-unit non-softkey view height
- key `13` uses the measured `462`-unit width and is not re-derived from a
  nominal two-column gap model
- visible matrix keys use `331`-unit slots and `228`-unit bodies
- base-operator keys use `192`-unit slots with no fourth-label spacer

The touch-cell map follows the same measured geometry but does not reuse the
rendered key-view bounds. The upper keypad uses a `4 x 6` touch grid with the
enter key spanning two columns, the lower keypad uses a `4 x 5` grid, and all
touch-row bands have height `260`. Android still maps GTK font roles and label
semantics, but the live coordinates come from the measured reference canvas,
not from a copied GTK screen layout.

## Per-key renderer

Every key is a `CalculatorKeyView`, and the per-key draw path is spec-first.
Main keys resolve one `KeyRenderSpec` before draw, then paint the body, labels,
and accessibility output from that resolved spec. The spec holds its own value
types, `TextAlign` and `StrokeCap`, and plain float rectangles; the painters map
them to `Paint` at draw through `render/PaintMapping.kt`, the one place they
meet Android's. Its labels carry no `Typeface`: the painters draw them in
`KeypadFontSet.labelFace`, the face they are measured in.

Softkeys stay on a dedicated function-key renderer path because the native
scene contract carries reverse-video, overlay, and preview rules that the
main-key path does not. `CalculatorSoftkeyPainter` resolves the same
shared `KeyRenderSpec` vocabulary first, then draws softkey-only decorations
from that spec, while `CalculatorKeyView` owns the decision of whether a key is
on the main-key or function-key branch.

For empty-slot fill classification, Android treats dotted-row and preview
markers as decorator bits layered on top of the native scene meaning. A native
empty slot stays on the gray-32 capsule even when the export marks its row as
dotted or highlights the current preview target.

Render split:

- `MainKeySpecBuilder`, in `render`, builds the main key's `KeyRenderSpec`
  with no view: the painted body, which `MainKeyFrame` in `core.geometry`
  derives from the key's size and its family's design widths, the primary
  anchor, the top-label group, the fourth-label anchor, the menu markers, and
  the spoken name. It measures every label through `MainKeyTextMeasure`, in
  the font set's label face, and gives the lane solver the same widths through
  `laneInput()`. `CalculatorKeyView` hands it the frame, a snapshot of its four
  labels, its scene state, its top-label placement, and its press
- `CalculatorKeyView` also caches `mainKeyRenderSpec` and refreshes it on
  size, label, and layout-class changes before draw so steady-state main-key
  `onDraw()` work stays in the painter stage
- `MainKeyLabelMirrors.kt` holds the four labels' text, size, color, and
  visibility in detached `TextView`s that tests inspect; its `snapshot()` hands
  them to the builder as plain `MainKeyLabelInput` values
- every softkey sends its press to the core, as the GTK simulator does, and
  the core answers it: a key upstream drew a label on, struck through or not,
  shows the function's name, then runs it or says why not. A blank key's press
  acts too: on the blank base menu it runs `NOP`, which adds a program step in
  program entry, ends a number being typed, and consumes a shift; in SHOW it
  closes the screen; in `ASSIGN` it fills that slot. A pressed blank key shows
  the press like any other. On a softkey the scene's enabled flag gates no press:
  it says upstream drew a label there, and the painter draws an empty slot where
  it did not, which the parity lane's `empty-slot` class holds. A key the core
  has pressed always gets its release, even if it turned disabled while held.
  Physical `F1` to `F6` send their press the same way; the Picture in Picture
  window takes no input
- `CalculatorSoftkeyPainter` owns softkey overlay center, preview accents,
  reverse-video states, and the final softkey `KeyRenderSpec`; `SoftkeyMarks.kt`
  builds and draws its strike marks and upstream's tick, hatch, rivets, and pair
  divider. Each text color it draws meets the 4.5:1 that Android's core app
  quality asks of small text on every fill it is drawn on. Two limits stand. The
  check and radio marks are raw pixels that do not grow with the key, and the
  replica scales to fit its window with no minimum, so its touch targets fall
  under 48 dp in a window under about 609 dp tall, such as a small split-screen
  pane: a minimum would cut those panes off
- `CalculatorSoftkeyPainter` caches that softkey spec by snapshot, font set,
  size, and pressed state, then routes shared chrome,
  label, and line stages through `KeyRenderPainter` while delegating overlay-
  only marks to `SoftkeyOverlayPainter`
- both key renderers keep Android-owned font rendering quality local to the
  painter path by enabling subpixel and linear text on the calculator font
  paints instead of widening the geometry or snapshot contracts
- pressed-state polish also stays renderer-local: main keys and softkeys add a
  narrow top highlight and bottom shadow only while the key is pressed, so the
  native snapshot contract still decides labels and scene role while Android
  owns the tactile visual finish
- `ReplicaOverlayController` owns the keypad label-mode policy split: it
  passes the main-key mode, `on`, `alpha`, `user`, or `off`, to the app-facing
  native snapshot export as its code, and native composes each; for `user`,
  with the USER keyboard on, `keypad_scene.c` fills the printed `off` legends
  and lays the USER keyboard's labels over them. After decode the controller
  composes only `virtuoso`, from the `off` snapshot by blanking rendered key
  content, and applies the softkey `graphic` or `off` mask before
  `ReplicaKeypadLayout.updateDynamicKeys()`
- `ReplicaKeypadLayout.updateDynamicKeys()` ignores a snapshot with no scene,
  `hasScene` false, and requests layout when scene changes can affect label
  widths, visibility, or layout class
- `ReplicaKeypadLayout` also owns the keyboard-like touch cadence for on-screen
  keys: `ACTION_DOWN` marks the key pressed, dispatches
  `HapticFeedbackConstants.VIRTUAL_KEY`, and sends the key code; `ACTION_UP`
  clears the pressed state and sends `KeyInput.Release` with no release
  haptic; `ACTION_CANCEL` also clears the pressed state but sends
  `KeyInput.Cancel`, so the press's release action does not run
- `HapticFeedbackController` owns the strength policy behind that touch
  cadence: `haptic_use_android_default = true` keeps the Android-default
  `VIRTUAL_KEY` view path alone, and nothing vibrates when the view declines,
  while custom mode uses `haptic_keypress_duration_ms` in
  the `0..100 ms` range. Positive values bypass the view path and emit
  app-owned one-shot press pulses so the app can override the system
  touch-haptics setting when the user opts in; `0 ms` in custom mode is an
  explicit silent setting

## Label mode policy

The Android shell applies two keypad label policies, and the special
`virtuoso` main-key mode deliberately forces blank softkey capsules too.

Main keys:

- `on`: fully dynamic main-key presentation
- `alpha`: dynamic relabeling only while the calculator is in an alphabetic
  state, the unit of a number being typed (`f` `.`) among them
- `user`: keep printed main-key legends and, while USER mode is active, overlay
  USER `f` and `g` top labels without relabeling the main key body
- `off`: fixed printed legends even while alpha, USER, or TAM states are active
- `virtuoso`: reuse the static `off` snapshot, blank all rendered main-key
  legends, and force softkeys to the blank-capsule presentation

Softkeys:

- `on`: full native softkey scene
- `graphic`: keep reverse video, overlays, preview accents, and strike marks
  but drop the label
- `off`: remove those dynamic softkey graphics and leave the default softkey
  capsule

The split is intentional. `on`, `alpha`, `user`, and `off` main-key
presentation depend on upstream-owned key tables and label-role export, so
native composes them, `user` included. `virtuoso` and the softkey `graphic` and
`off` modes are Android-only renderer policy, so the app applies them to the
decoded scene instead of widening the softkey draw logic in native code.

In AIM with NUM on, a key types the digit its `g` face holds, so the scene draws the
primary and `f` faces through upstream's `numlockReplacements`, as GTK's
`labelCaptionAim` and `labelCaptionAimFa` do: the key that shows N shows 7. With NUM
off the faces are the key table's.

`projectUtf8MainKeyLabel` in `keypad_scene.c` rewrites a few main-key labels as
it exports them, and `test_keyboard_layout_contract.py` records each rule. Five
follow GTK's simulator: the space placeholder `·_·`, `/` to the division sign in
TAM, GTK's AIM caption cut (`labelCaptionAim` in `gtkGui.c`) of `SUP UP` and
`SUB DN` to `SUP` and `SUB` in the `g` lane, and two names GTK's normal caption
(`labelCaptionNormal`) gives: `LNP` for `LINPOL` in the primary, `f`, and `g`
lanes, and `CUST` for the menu the core calls `MyM` or `MyMenu` in a `g` label.
No key of the default layouts in `assign.c` carries either item, so apart from
the `g` key's hint, only a user assignment reaches them; the main-key parity
lane's `user-renamed` state makes one of each. `CUST` is the legend the R47
prints above its `g` key, and names no core item. GTK sets a shift key's
long-press hint in its `g` label, and the scene carries it in the `f` label, so
`resolveR47StaticSingleHintLabel` renames the hint itself; elsewhere an `f`
label keeps the core's name, as in GTK. GTK also cuts `CASE UP` and `CASE DN` to
`CASE` in the `f` lane (`labelCaptionAimFa`); the app keeps them whole, a choice
made with the commit `fix(android-keypad): restore alpha legend parity`, and
`test_alpha_case_export_contract.py` holds the exported alpha scenes to it. One
rule does not follow GTK: `MODE#` to `#` on the `g` label of key id `22`. No
default layout puts the item upstream labels `MODE#` there, so only a user
assignment reaches it.

The main-key faces are a port: `keypad_scene.c` decides each from the core's key
tables, where the softkeys come from what upstream drew. `run_main_key_parity_contract.sh`
holds the port to the original. It compiles upstream's caption code, copied out
of `gtkGui.c` unchanged, and in each state of its `STATES` table compares every
main key's four labels in label mode ON with what GTK's view for that mode shows
in the same place ([tests and contracts](tests-and-contracts.md#host-regression-and-build-contracts)).
A difference no class of `main_key_parity.c` explains fails it. GTK sets the long-press hint
of the `f` and `g` keys in its `g` label, and the scene carries it in the `f`
label, which the app draws alone, so the lane compares those two crosswise. The
classes that a user sees, each a difference from the simulator:

- with `f` or `g` held, the scene shows on each key face the function the shift
  selects, which GTK never does. The face is GTK's own `f` or `g` text but for
  `BST` and `SST`, whose `f` label GTK and the scene draw as a faceplate glyph,
  and which the face names
- `CASE UP` and `CASE DN` stay whole in AIM, as above
- in AIM the app draws the `g` labels of the backspace key and of EXIT, `CLA`
  and `SNAP`, which GTK's AIM view sets and leaves hidden, and no letter under
  the key that shows `_`, where GTK's AIM view shows a second `_`. The app draws
  no letter on a key the scene lays out in the ALPHA class

The scene also exports the letters of ENTER and backspace, which GTK sets and
hides; `KeypadTopology` hides them in the app too, so the lane counts them
apart from the rest.

## Top-label lane contract

Owner chain:

- `TopLabelLaneLayout.solve(...)` computes per-lane horizontal placement and
  scale decisions
- `ReplicaKeypadLayout.applyTopLabelPlacementsAfterLayout()` applies those
  results only after a real overlay layout boundary
- `MainKeySpecBuilder.build()` resolves the final top-label group bounds,
  baseline, per-label anchors, and scales

Non-negotiable invariants:

- keep the `f` and `g` intragap fixed inside one group
- keep neighboring groups at or above the mandatory `2 * gap` inter-group rule
- keep each group inside its widened neighbor corridor: five intragaps before
  the left neighbor border to five intragaps after the right neighbor border
- clamp the first and last visible groups to the smartphone screen edges
  `0 .. overlay.width`
- keep vertical placement fixed; there is no runtime vertical lane solver or
  stagger model
- allow the two labels inside one group to differ by at most one fixed scale
  step
- place each label at the width it draws: `TopLabelLaneGroupInput.fWidthAt`
  and `gWidthAt` give a label's ink span ([below](#typography-and-label-roles))
  at a scale, and `MainKeySpecBuilder` measures it at the size `updateFontSize`
  gives that scale. Without a function the solver scales the text width linearly
- scale only text: a label's `fFixedWidth` or `gFixedWidth` in
  `TopLabelLaneGroupInput`, the width a menu-label marker adds that does not
  follow the label's size, such as a box outline's stroke, moves with its
  group and never shrinks, and every rule above holds on bounds that include
  it

Solve order:

1. bounded local move of the current offender
2. bounded whole-row translation
3. fixed-step scale on the longest label of the worst offender
4. fixed-step scale on the sibling label if that same group is still worst
5. preferred-shift-budget overflow only after the preferred minimum scale is
   exhausted and overlap still remains

Regression surfaces:

- `TopLabelLaneLayoutTest.kt`: every rule above against the solver the app
  runs, with two Kotest sweeps over dense standard and ENTER rows
- `TopLabelLaneLayoutPropertyTest.kt`: the solver's own invariants on random
  rows, before any rewrite of its search: one placement per key; every scale
  in `[0, 1]` and on its ladder, whole steps down from 1 or a floor, even on a
  row no layout satisfies; a row that already fits comes back untouched; and
  a row it can lay out keeps the `2 * gap` rule between neighbors. Staying
  within the preferred shift budget is not an invariant: step 5 above
  overflows it
- `KeypadTopLabelLayoutTest.kt`: the layout applies what the solver returns;
  with the shipped fonts every exported scene of printed legends lays out
  unscaled at FHD+, HD+, and QHD+ phone sizes under every menu marker, and
  centered under every marker that takes no width, a box being free to shift
  a label to make room; the exported USER scene, whose 7-glyph user menu
  names fill whole rows, is shifted and scaled at those sizes with the
  spacing, screen-edge, and one-step scale rules above holding in every lane,
  on the labels as the keys draw them
- `tests-and-contracts.md` for the full contract-to-lane map

Any future faceplate-offset change must stay on those fixed formulas and layout
boundaries. Running label placement from a pre-layout `post { ... }`, a refresh
callback before layout, or reintroducing vertical solving, staggering, or
multi-label adaptive scaling recreates the first-run and mode-switch bug where
labels are wrong until some later UI event replaces the rendered scene.

Renderer process rules for live maintenance:

- if a change affects child size or placement, call `requestLayout()` at the
  owning view or view-group boundary and replay the scene after the next real
  layout if the snapshot payload itself is unchanged
- PiP exit is one of those geometry changes; keep it on the controller-owned
  replay path instead of repairing labels with direct view tweaks or a native
  redraw
- if a change affects drawing only, call `invalidate()` so marker, color,
  and text-shaping updates do not wait for the next key event

Main keys and softkeys share one view class, and the seam is one shared spec
model plus family-specific geometry builders: `MainKeySpecBuilder` builds the
main-key spec, `CalculatorSoftkeyPainter` builds the softkey spec, and both
painter paths consume the same `KeyRenderSpec` vocabulary.

Current native key-surface contract:

- default dark key fill is `RGB(64, 64, 64)`
- F accents use `RGB(255, 195, 111)` for faceplate labels, F-shift key fills,
  and the combined FG shift fill
- G accents use `RGB(142, 218, 254)` for faceplate labels and G-shift key
  fills
- those base accent values are fixed Android palette inputs; pressed F/G/FG
  fills keep the standard `+10` HSL lightness lift over that user-selected
  pair
- the Android touch path keeps no separate hover palette; F/G/FG styles use
  dedicated brighter pressed fills for touch feedback, while alpha keeps its
  base accent fill
- reverse-video states keep their state-specific fill colors
- main keys draw as plain rounded fills with no extra border, top bar, or
  bottom bar
- main-key corner radius is `20 * MainKeyFrame.bodyScale`
- softkey corner radius is `20 * softkeySurfaceScale`

Base text sizes before per-key scaling:

- primary label: `76` standard, `114` numeric, `94` shifted
- second and third labels: `64`
- fourth label: `66`

For main keys, the painted body rectangle is derived from the key's body, the
share of the view the fourth-label strip leaves, from the view's top-left
corner, and the shared optical width delta. `CalculatorKeyView` is a plain
`View` with no children, and rounds each body side to the nearest pixel:

```text
body_width = round(body_width_fraction * view_width)
body_height = round(MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW * view_height)
bodyScale = body_width / designButtonWidth
inset = bodyScale
half_width_bonus = (MAIN_KEY_BODY_OPTICAL_WIDTH_DELTA * bodyScale) / 2

surface.left = max(inset - half_width_bonus, inset)
surface.top = inset
surface.right = min(body_width - inset + half_width_bonus,
                    view_width - inset)
surface.bottom = body_height - inset
```

That `MainKeyFrame.surface` then drives the label placement rules:

```text
button_center_x = surface.centerX()
raw_button_center_x = body_width / 2
primary_translation_x = button_center_x - raw_button_center_x

gap = 10 * cell_scale
group_width = measured_f_width + gap + measured_g_width
group_left = surface.centerX() - group_width / 2

f_top = -86 * cell_scale
g_top = -86 * cell_scale

letter_left = surface.right + 16 * cell_scale
letter_top = 80 * cell_scale
```

The primary label is centered on the painted body, the `f` plus `g` pair is
centered as one group on that same body centerline, and the fourth label is
anchored from the painted body right edge rather than from the middle of the
spare lane. `MainKeySpecBuilder` applies the fixed `16`, `80`, and `86` values
from `R47LabelLayoutPolicy`, and it must not recompute fourth-label placement
from runtime glyph width or font-height compensation: a second source for that
placement is how the Kotlin render drifts from the checked-in contract.

For softkeys, the slot is intentionally larger than the painted body:

```text
softkey_view_width = STANDARD_KEY_WIDTH
softkey_view_height = ROW_HEIGHT
softkey_rect = [2, 2, width - 2, height - 2]

painted_softkey_width = width - 4
painted_softkey_height = height - 4
```

Softkeys therefore use the measured `192 x 144` function-key slot while keeping
a dedicated interior drawing path for text, preview accents, overlays, strike
marks, and reverse-video states.

The settings-owned activity stack uses `Theme.R47.Settings`, a dedicated dark
Material 3 theme wired from `AndroidManifest.xml`. It reuses the same fixed
accent pair through `colorPrimary = RGB(255, 195, 111)` and
`colorSecondary = RGB(142, 218, 254)`, but it applies those accents on dark
`colorSurface` and `colorSurfaceContainer` roles so settings screens and
`MaterialAlertDialogBuilder` prompts stay dark even when the device theme is
light. It also keeps the role split between `colorPrimary` and the blue
container or activated roles so the slider does not collapse to one color.

The privacy policy, `android/app/src/main/assets/privacy-policy.html`, which
`NoticeAssetActivity` shows in a WebView, carries its own colors: a light set,
and under `prefers-color-scheme: dark` a dark set drawn from
`Theme.R47.Settings`'s surface, text, and accent colors. A WebView sets that
query from the theme's `isLightTheme`, false for a dark Material 3 theme, so on
the settings stack the policy renders dark
([Darken web content in WebView](official-references.md#view-based-ui-and-rendering)).
The Pages site serves the same file, where the browser's setting picks the set,
and the home page, `android/site/index.html`, carries the same two. No test
renders a WebView, so only a device shows the policy dark in the app.

The calculator shell keeps the same dark presentation on the main activity even
when the device theme is light. With fullscreen off the bars are transparent
over the black main-screen root, which `WindowModeController` pads by the bar
and cutout insets so the projection never reaches under them (see
[kotlin-shell-architecture.md](kotlin-shell-architecture.md)), and
`ReplicaOverlay` draws the
settings-discovery hint card on fixed dark shell fills with light text rather
than on light-theme Material surfaces.

Typography and style come from scene data plus staged calculator fonts. Android
chooses how to measure and draw those roles; native code chooses which roles are
active.

For non-softkeys, inspect `CalculatorKeyView` first when label centering
diverges from the measured key body rather than from the full cell bounds.

## Softkey scene states

A softkey shows what upstream last drew on the LCD's softkey row that shift
selects. `resolveSoftkeyScene` in `keypad_scene.c` reads it from the softkey
capture ([upstream interface surfaces](upstream-interface-surfaces.md#softkey-capture)):

- the key's strings, left to right and one space apart, as upstream composed
  them: a setting's value or a flag's state in the label, a catalog's symbol, a
  conversion key's unit and its arrow, which the right key of a pair draws first
- reverse video, from the strings' video
- the checkbox, radio-button, or macro mark, as `SCENE_FLAG_SHOW_CB` and the
  overlay lane, upstream's mark code, which `KeypadSnapshot.fromNative(...)`
  decodes once to a `SoftkeyMark`: a code upstream numbers that the enum does
  not is `UNKNOWN`, which draws nothing and reserves no room, never a guessed
  mark
- strike-through and strike-out, and their ink (`SCENE_FLAG_STRIKE_LIGHT_INK`)
- the tick over a key whose double press is blocked or on the stopwatch's top
  row, the diagonal hatch of `diagonalsOnTop`, which upstream draws over the
  stopwatch's g-row key hints, and ASSIGN's corner rivets (`SCENE_FLAG_TICK`,
  `SCENE_FLAG_HATCH`, `SCENE_FLAG_RIVETS`)
- the half of a conversion pair the key is, and a configured pair's double
  divider (`SCENE_FLAG_PAIR_LEFT`, `SCENE_FLAG_PAIR_RIGHT`,
  `SCENE_FLAG_DOUBLE_DIVIDER`)

A key upstream drew nothing on is blank: in a browser, on the blank base menu,
in SHOW. The menu's entries set only `SCENE_FLAG_MENU`, on a key whose entry
opens a menu, and stand in for the draw in two cases: a build of the glue
without the capture, and a draw that filled the rows but left no string in the
capture, which logs once and fails the parity lane's `fallback` class.
`run_softkey_parity_contract.sh` holds the export to upstream's draw in every
state it walks; its text, video, mark, strike, tick, hatch, rivets, pair, and
`empty-slot` classes are enforced. The scene also carries function-preview
targeting and the dotted row.

Upstream draws some marks on a key with no text: in ASSIGN with an item chosen,
the rivets over each empty MyAlpha slot the item can go to. The scene carries a
key's marks whatever its text, and the painter keeps such a slot's empty fill
under them.

`SoftkeyMarks.kt` builds the strikes, at the keypad's own insets, and places
the tick, hatch, rivets, and divider where `showSoftmenuCurrentPart` places
them on the LCD, sized in em of the softkey label: upstream's standard font is
a 20-pixel line, so p LCD pixels are p / 20 em, and each mark keeps its size
against the text on every screen. The rivets are circles. A pair's single
divider is the gap between its two keys; a double divider is a line on each key
at the edge the two share. Each half's text sits against that edge too, the
left key's right-aligned and the right key's left-aligned, so the two read as
one pair as upstream draws them.

The keypad's colors are not the LCD's, so the painter maps ink, not color: the
LCD ink of a key's text draws in the key's text color, the other ink in its
fill, so a mark in the background's ink shows only where it crosses the text,
on the keypad as on the LCD. The tick is always dark ink, a strike dark or
light as `SCENE_FLAG_STRIKE_LIGHT_INK` says, and the hatch, rivets, and divider
take the key's video. The `OFF` softkey mode drops every one of these flags;
`graphic` keeps them.

A label shrinks to fit its key down to `FITTED_TEXT_MIN_SCALE`, as every keypad
label does. On the LCD upstream sets a wide label's glyphs a pixel closer
together (`compressString` in `softmenus.c`) and trims one that does not fit
even so, and the capture holds that trimmed text. The keypad's key is
proportioned otherwise, so some labels, a long conversion unit such as
`survey ft`, are still too wide at that scale: the painter then condenses the
label horizontally at that size until it fits, rather than let it run over the
key's edge. Only a label more than a pixel over is condensed, a pixel the key's
side inset holds, and a condensed label's ink span is measured from its own
outline rather than from its glyphs' cached ink. A key too narrow to leave its
label any room between the side inset and the right reserve, as a window too
small for the keypad lays a softkey out, draws no label, as upstream trims a
label to the room it has; with room, every pass narrows the label, so its
horizontal scale is positive and at most one.
`CalculatorSoftkeyPainterCanvasTest` holds both at every width from one pixel
to a full key's, with a mark and without.

The native snapshot also carries menu and dotted-row flags, and reserves
top-line and bottom-line flags that nothing sets. `CalculatorSoftkeyPainter`
does not draw those four flags directly; audit the native scene contract and
Android renderer together before treating any of them as visible Android
surfaces.

The softkey capsule fill keys off the decoded scene type, not blank text
alone:

- the native clear-scene softkey state uses the darker empty capsule
  `RGB(32, 32, 32)`
- populated standard and barred items keep the base fill `RGB(64, 64, 64)`
- reverse-video submenu items keep `RGB(96, 96, 96)`

For barred or unavailable softkeys, the Android strike-out slash follows the
native LCD menu convention: it runs from the lower-left inset toward the
upper-right inset rather than from upper-left to lower-right.

When the user selects softkey `graphic` or `off`, Android masks the decoded
scene before the painter sees it. `graphic` clears the label only. `off` also
clears reverse-video, overlay, preview, and strike flags so the key falls back
to the populated default softkey capsule rather than pretending it is a native
empty slot.

## Typography and label roles

`CalculatorKeyView` uses the staged calculator fonts and scene roles rather than
hardcoding one text style for all keys. In practice that means:

- primary labels can use different visual roles from faceplate labels
- all visible keypad text goes through one custom `Canvas` text path owned by
  `C47TextRenderer`
- `CalculatorKeyView` keeps detached `TextView` mirrors only as holders for
  text, size, color, and test inspection through `MainKeyLabelMirrors.kt`;
  runtime geometry, accessibility, and raster output start from the resolved
  `KeyRenderSpec`
- `CalculatorSoftkeyPainter` owns softkey chrome, overlays, and preview marks,
  `SoftkeyMarks.kt` the strike lines, and the painter reuses the same text-paint
  helper as the main-key path rather than carrying a separate text-paint policy
- `C47TextRenderer` resolves fitted-label size and final bounds through one
  internal resolved-metrics helper, so a fitted label reaches its final geometry
  without a second label-spec builder
- every label is measured and aligned by its ink span, as upstream measures a
  string it centers: `_calculateStringWidth` in `src/c47/charString.c`, with
  both of its empty-column flags false, leaves out the first glyph's leading
  blank columns and the last glyph's trailing ones, and `src/c47/softmenus.c`
  centers a softkey label on that width. `C47TextRenderer.inkSpan` is the
  label's advance less the first glyph's leading blank and the last glyph's
  trailing blank, each read from the glyph's outline once per face and code
  point. The span is the label's bounds, so it is the width the label fit,
  the top-label lane solver, and a menu-label marker use, and
  `LabelSpec.penOffsetX` moves the text call's pen so that the ink, not the
  advance, sits where the alignment says. Most of the standard font's glyphs
  end in a 2-design-pixel blank, the letter gap, and almost none start with
  one, so centering the advance put a centered label one design pixel left of
  center, two device pixels or more wherever a label is drawn at 2x or more.
  `SmoothLabelsKeypadTest` measures every label's ink on its span, on its key,
  and inside its box
- main-key and softkey labels use the staged standard calculator font as the
  primary keypad typeface across all shipped lanes. The render spec carries no
  face: `KeypadFontSet.labelFace`, the standard face, or the tiny one when the
  standard failed to load, is the face every label is measured and drawn in,
  so the spec holds no Android type. One Keypad Layout switch,
  Smooth Labels (`smooth_labels`, on by default), shapes a label in that face:
  on, `KeyRenderPainter.drawLabel` draws it from the font's own pixels, and off
  it stays vector text, the design pixels hard-edged. `ScaledPixelText`
  rasterizes the label at the font's native size,
  `KeypadFonts.STANDARD_NATIVE_EM_PX`, where one design-grid cell is one pixel,
  into an alpha bitmap built in memory. `PixelLabelScaler` takes it to the
  label's device size in four steps, and the result is drawn 1:1. First
  `TriangulationMagnifier` doubles the bitmap twice by data-dependent
  triangulation: each square of four pixels splits along the diagonal whose ends
  differ least, the ink one on a tie, so a 1:1 stair becomes a straight edge,
  the steps of a steeper stroke are beveled, and a one-pixel diagonal stays
  whole. Then `PixelLabelScaler` cuts the 4x surface hard at its outline, to ink
  or paper; nothing blurs an edge. Then `DesignPixelGuards` keeps every design
  pixel's center at its value, and a paper pixel between two ink pixels in its
  row or its column paper whole, so no pixel is lost and no gap narrows; a pixel
  with no ink neighbor is drawn as an octagon. Last, `AreaReducer` averages the
  area each device pixel covers, the label's only antialiasing. The label keeps
  the vector path's anchor and line metrics, and its raster's ink, from its
  first inked column to its last, is aligned as the vector path aligns its ink
  span, then snapped to whole device pixels; its letters keep the design's
  spacing. So does vector text, spaced by the font's own advances
  (`LINEAR_TEXT_FLAG`, below): the two options measure every label alike, at the
  width it draws, and a switch moves no label. Rasters are cached by text, face,
  and size, and scaled bitmaps also by the label's size and horizontal scale.
  A label at no positive, finite size or horizontal scale has no pixels to
  scale: `ScaledPixelText.draw` draws nothing for it, before any allocation, as
  vector text at a zero scale leaves no ink.
  The raster covers the label's ink, with its top at the line box's, so every
  label of one face and size has its baseline on one raster row. A menu label's
  marker is not in it: `KeyRenderPainter.drawMenuLabelMarker` draws the marker
  as a vector shape beside the label, as on the vector path. A set whose
  standard face failed to load sets its labels in the tiny face, and they stay
  vector text; so does a softkey overlay's menu letter.
  `ReplicaOverlayController` swaps the new font set into the existing key views
  with no keypad rebuild, and puts it back on the vector keys a rebuild makes.
  `PixelLabelScalerTest` holds the scaler's properties, `ScaledPixelTextTest`
  holds the raster to the font's design pixels, the placement to the vector
  path's, and a label it cannot scale to drawing nothing,
  `SmoothLabelsKeypadTest` measures both options on the assembled keypad and
  draws every key with either in every window of the PiP shape, and
  `scripts/r47_contracts/derive_key_font_policy.py` holds the native size to
  the hydrated font
- all shipped keypad-label lanes fall back to the staged tiny calculator font
  only when the standard font is unavailable
- numeric and softkey roles can diverge without changing geometry ownership
- a faceplate f or g label that opens a menu carries a menu-label marker
  because the native snapshot gives it the f or g underline role, not because
  Android inspects label text. The roles keep the names of the GTK widgets
  that style such a label, `fShiftedUnderline` and `gShiftedUnderline`, and
  mean "opens a menu", whatever shape marks it. `MenuLabelMarkerGeometry`
  turns a marked label into a `MenuLabelMarkerSpec` adornment of the key's
  render spec, and `KeyRenderPainter.drawMenuLabelMarker` draws it as a vector
  shape with the float overloads of `drawRect` and `drawRoundRect`, never as
  a text decoration, so no text path or label raster carries it. The Keypad
  Layout setting Menu Labels (`menu_label_marker`, `MenuLabelMarkerStyle`)
  picks the shape, listed as below, the default first and the rest by name,
  and the label's color never shifts to mark a menu: a tone is a relative
  cue, unreadable when every label opens a menu.
  - Rounded Box, the default: a rounded rectangle outlined in the label's
    color, `BOX_PAD_EM` outside the label's ink span and outside the band of
    its caps (`CAP_HEIGHT_EM`) and descent, that band centered on the caps,
    so a menu name, capitals almost always, sits midway between the top and
    bottom edges; a descender reaches past the bottom by half the descent
    less the pad. Its `BOX_CORNER_RADIUS_EM` corners follow the label's size
    and its `BOX_STROKE_EM` stroke the unscaled top-label size, so a label
    the lane solver shrinks keeps a full-weight outline. A shrunk USER label
    keeps its bottom where its lane's labels end, so its box centers on its
    own smaller caps. Drawn after the label.
  - Reverse Video: the same box filled in the label's color, drawn before the
    label, which turns `REVERSE_TEXT_COLOR`, black, as the LCD inverts a
    submenu softkey.
  - Tab: the underline's line and weight, centered under the label's ink span
    and `TAB_WIDTH_EM` long at the unscaled top-label size, so a tab is one
    length under every label however far the solver shrank it, and no
    exported menu label is shorter.
  - Underline: a bar under the label's ink span, drawn after the label,
    `BAR_THICKNESS_EM` thick at the unscaled top-label size and a fixed
    distance under the line-box bottom, which every label of a lane shares, so
    a lane shows one weight on one line however far the solver shrank a label.
    Unscaled it is the standard font's underline, `BAR_TOP_EM` under the
    baseline: `MenuLabelMarkerTest.kt` holds both constants to
    `Paint.getUnderlinePosition()` and `getUnderlineThickness()`, the API 29
    getters the app does not call, so that API 24 to 28 mark labels alike.
  A screen reader hears the same thing whatever the shape: `KeySpeech.mainKey`
  names a label that opens a menu "f DISP menu", from the roles
  (`KeypadKeySnapshot.opensMenu`), never from the style.
  A box widens its label: the pad rides in the label's width at each scale
  and the stroke in `fFixedWidth`/`gFixedWidth`, the intragap runs between the
  boxes, and the lane solver places them (lane contract below), so on a
  printed keypad it may shift a label to make room but never scales one. The
  tab and the underline take no width and move no label. A change to or from
  a box re-runs the solver: `ReplicaKeypadLayout.applyMenuLabelMarkerStyle`
  requests layout, and `ReplicaOverlay.onLayout` calls `onGeometryLaidOut`; a
  change between two shapes of one width is an in-place restyle. The style
  lives in the preference, `MainActivityPreferenceController`,
  `ReplicaOverlayController`, and each `CalculatorKeyView`, all on the main
  thread; `onSharedPreferenceChanged` moves it, and a keypad rebuild applies
  the controller's style to the new keys
- label-role changes should come from native scene metadata, not from ad hoc
  Android string inspection

Main-label projection keeps a small set of explicit renderer assists shared
with the GTK-style presentation layer instead of restating source vocabulary in
Kotlin. Raw plain-space legends render as the visible-space placeholder `·_·`
rather than as a blank lane, and key `37` follows that shared formatter path
rather than carrying an Android-only underscore literal.

The current keypad rule is standard-first rather than coverage-gated. It does
not reinterpret native label-role metadata or change geometry ownership.
`CalculatorKeyViewFontSelectionTest.kt` locks the main-key owner policy, while
`scripts/r47_contracts/data/r47_key_font_policy_contract.json` and
`scripts/r47_contracts/test_key_font_policy_contract.py` remeasure the runtime
font cmaps, Kotlin fallback owners, and lane-by-lane keypad-fixture corpus that
keep the standard-first rule aligned across the repo.
The same JSON contract still carries `numeric` as a coverage alias in the data
model so the evidence stays inspectable, but that alias is not a runtime
fallback commitment.

The current text-paint policy is also explicit:

- `C47TextRenderer.newTextPaint` makes every key's text paint, with
  `ANTI_ALIAS_FLAG`, `SUBPIXEL_TEXT_FLAG`, and `LINEAR_TEXT_FLAG`;
  `C47TextRendererTest` holds the three flags, and `derive_key_font_policy.py`
  the last two
- linear text keeps each glyph's advance the font's own. Hinted, each advance
  rounds to whole pixels, and where the design's advance is fractional the
  rounding adds up along a label and moves vector text off the design;
  `SmoothLabelsKeypadTest` holds vector text to within half a pixel of the
  design on the assembled keypad, and a smoothed label's measured span, from
  `Paint.getRunAdvance`, which does not round to whole pixels as `measureText`
  does, to within 0.1 px of the design's ink. The official Android `Paint` docs
  describe the flag as a smooth-scale helper that disables font hinting and
  glyph caching; what that costs on a device, edges no longer snapped to whole
  pixels and the cached glyphs, is unmeasured. With Smooth Labels on, a key
  draws a label as vector text only when the standard face fails to load
- primary-label fit math still happens against the main-key body width, but the
  horizontal padding term is explicit in the checked-in Android UI contract
  JSON and the Python label-geometry payload rather than a Kotlin-only literal

The verification surface for this text-rendering split is:

- `CalculatorKeyViewRenderSpecTest.kt` for main-key body bounds, including the
  left-anchored percent-width body layout, primary anchors, top-label group
  bounds, fourth-label anchors, and spec-owned accessibility text
- `C47TextRendererTest.kt` for shared paint flags, fit-floor behavior, and
  resolved fitted-label bounds equivalence
- `CalculatorKeyViewCanvasTest.kt` for main-key primary, top-label, and fourth-
  label canvas output: each lane must draw its exact text color, which the
  same render before the lane is given that color must not hold
- `CalculatorSoftkeyPainterCanvasTest.kt` and
  `CalculatorSoftkeyPainterContractTest.kt` for softkey text, chrome output,
  the empty-versus-populated capsule split, and a label only where the key
  leaves it room
- `SoftkeyTextContrastTest.kt` for the 4.5:1 of each softkey text color on
  each fill it is drawn on, by WCAG 2's contrast ratio
- `scripts/r47_contracts/test_key_label_geometry_contract.py` and
  `scripts/r47_contracts/test_key_font_policy_contract.py` for the checked-in
  geometry, shared painter-stage, and font-policy contracts
- `.github/workflows/android-ci.yml` and `.github/workflows/android-release.yml`,
  which run the JVM suite as `:app:testReleaseUnitTest`

For the faceplate legends specifically, Android keeps the upstream GTK rule
and not its shape: a marked F or G label opens a menu, an unmarked one is a
direct function. GTK marks the label with a darker background, not an
underline: its CSS gives `#fShiftedUnderline` and `#gShiftedUnderline` the
`$menubackground` color (`res/c47_pre.css`, hydrated from upstream). A tab
or an underline sits under the label's line box and moves no label; a box
widens its label, and the lane solver makes room for it under the same
spacing, centering, and size rules.

## PiP interaction model

PiP mode keeps the native LCD aspect ratio instead of the full portrait shell.
`WindowModeController` enters PiP with the exact `400 x 240` width-over-height
ratio, and `ReplicaOverlay` stops drawing the full shell and draws the LCD
alone. A PiP window is a view of the display, not a keypad: the system takes
every touch on it for its own controls
([PiP](https://developer.android.com/develop/ui/views/picture-in-picture):
"Users cannot interact with your app's UI elements when the app is in PiP
mode"), and the app adds no PiP actions.

The PiP guide has `onPictureInPictureModeChanged` arrive when the enter
animation completes, and orders it against no resize of the window, so until
that callback switches the overlay, the whole keypad can be laid out, and
drawn, at the PiP size: fitted to a window that low, a softkey is a few pixels
wide. Every key therefore draws at any size; `SmoothLabelsKeypadTest` draws
every key, with either Smooth Labels option, in every window of the PiP shape
from 60 to 480 px high.

PiP exit is part of the rendering contract: the raw visual mode switch
stays in `ReplicaOverlay`, but `ReplicaOverlayController` replays the current
keypad scene after the restored full-window layout so faceplate-label placement
returns with the shell instead of waiting for a later UI event.

## Ownership of rendering decisions

When a visual rule is controlled by scene data, fix it in the native scene
contract. When it is controlled by Android-only projection or measurement, fix it
in the overlay, layout, or key renderer.

Use this split:

1. native scene data decides what a key means and which state is visible
2. `KeypadTopology` decides the Android-local row, family, and column contract
  for each key code
3. `ReplicaKeypadLayout` decides where the key lives in logical space
4. `ReplicaOverlay` decides how logical space maps into the current window
5. `MainKeySpecBuilder` or `CalculatorSoftkeyPainter` decides what render spec
  is built for one key, and `CalculatorKeyView` or the softkey painter how that
  spec is drawn

When a change touches more than one layer, prefer fixing the highest true owner
first.

## Debug by symptom

Start with the resolved render spec before you inspect painter internals. If
the spec is wrong, stay in `MainKeySpecBuilder.build()` or
`CalculatorSoftkeyPainter.buildRenderSpec()`. If the spec is right but pixels
are wrong, stay in the painter stage.

Kotlin-side render-spec access goes through typed slot enums in
`KeyRenderSpec.kt` while the serialized `id` strings stay stable for Python
contracts and checked-in payloads.

| Symptom | First owner to inspect |
| --- | --- |
| wrong text, wrong mode state, wrong menu semantics | native scene export and `KeypadSnapshot.fromNative(...)` |
| every key shifted together | `ReplicaKeypadLayout`, `ReplicaChromeLayout`, or `ReplicaOverlay` |
| one key drawn wrong but content is right | the resolved `KeyRenderSpec` for that key, then `CalculatorKeyView` |
| softkey overlay, preview, or strike mismatch | the resolved softkey `KeyRenderSpec`, then `CalculatorSoftkeyPainter` |
| unchanged scene still causes keypad churn | `KeypadSnapshotRefreshGate`, `CalculatorKeyView.refreshMainKeyRenderSpec()`, then `CalculatorSoftkeyPainter.draw(...)` |
| shell and LCD both look locally correct but globally misplaced | projection in `ReplicaChromeLayout` or `ReplicaOverlay` |
