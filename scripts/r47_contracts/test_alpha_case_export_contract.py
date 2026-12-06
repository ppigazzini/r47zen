"""Audit repo sources that implement alpha-case export and layout behavior."""

from __future__ import annotations

import json
import re
import unittest
from typing import TYPE_CHECKING, Final

from r47_contracts._keypad_wire import keypad_wire_layout, label_index
from r47_contracts._kotlin_sources import kotlin_sources_declaring
from r47_contracts._repo_paths import (
    ANDROID_CPP_ROOT,
    KEYPAD_FIXTURES_ROOT,
    STAGED_NATIVE_C47_ROOT,
    UPSTREAM_R47_ASSIGN_PATH,
    UPSTREAM_R47_ITEMS_PATH,
)

if TYPE_CHECKING:
    from pathlib import Path

KEYPAD_SCENE_PATH = ANDROID_CPP_ROOT / "keypad_scene.c"
KEY_VIEW_PATH = kotlin_sources_declaring("CalculatorKeyView")[0]
KEYPAD_LAYOUT_PATH = kotlin_sources_declaring("ReplicaKeypadLayout")[0]
_ALPHA_SCENES: Final = ("alpha-upper", "alpha-lower", "alpha-prog-transition")
# Key 23's f label, and key 28's, where the snapshot's wire layout puts them.
_F_LANE_OF_KEY_23: Final = label_index(keypad_wire_layout(), 23, "f")
_F_LANE_OF_KEY_28: Final = label_index(keypad_wire_layout(), 28, "f")


def _resolve_contract_source(staged_path: Path, upstream_path: Path) -> Path:
    """Prefer the staged copy, but fail loudly if it has drifted from upstream.

    The staged native tree is a build-time mirror of the upstream source. In CI
    it is refreshed before the contract runs, so the two match. On a dev machine
    with a stale staged tree they can diverge, and silently testing the outdated
    staged copy would let the contract pass against sources the build no longer
    uses. Comparing the two here surfaces that staleness instead of hiding it.
    """
    if not staged_path.exists():
        return upstream_path
    upstream_drifted = (
        upstream_path.exists()
        and staged_path.read_bytes() != upstream_path.read_bytes()
    )
    if upstream_drifted:
        message = (
            f"Staged {staged_path} has drifted from upstream {upstream_path}; "
            "re-stage the native tree before running the alpha-case contract "
            "(the staged copy is a build-time mirror, not an independent source)."
        )
        raise AssertionError(message)
    return staged_path


ASSIGN_PATH = _resolve_contract_source(
    STAGED_NATIVE_C47_ROOT / "assign.c",
    UPSTREAM_R47_ASSIGN_PATH,
)
ITEMS_PATH = _resolve_contract_source(
    STAGED_NATIVE_C47_ROOT / "items.c",
    UPSTREAM_R47_ITEMS_PATH,
)


def _assert_true(condition: object) -> None:
    if not condition:
        raise AssertionError


class AlphaCaseExportContractTest(unittest.TestCase):
    """Verify repo sources keep the alpha-case export contract intact."""

    @classmethod
    def setUpClass(cls) -> None:
        """Load shared fixtures for the test class."""
        cls.keypad_scene = KEYPAD_SCENE_PATH.read_text(encoding="utf-8")
        cls.assign = ASSIGN_PATH.read_text(encoding="utf-8")
        cls.items = ITEMS_PATH.read_text(encoding="utf-8")
        cls.key_view = KEY_VIEW_PATH.read_text(encoding="utf-8")
        cls.keypad_layout = KEYPAD_LAYOUT_PATH.read_text(encoding="utf-8")

    def test_alpha_arrows_still_map_to_case_items(self) -> None:
        """Alpha arrows still map to the case items on f and script items on g."""
        _assert_true(re.search(r"ITM_CASEUP\s*,\s*ITM_SUPUP", self.assign))
        _assert_true(re.search(r"ITM_CASEDN\s*,\s*ITM_SUBDN", self.assign))

    def test_items_define_full_case_labels(self) -> None:
        """Items define full case labels."""
        _assert_true('"CASE UP"' in self.items)
        _assert_true('"CASE DN"' in self.items)

    def test_exported_alpha_scenes_keep_case_labels_whole(self) -> None:
        """The exported alpha scenes keep CASE UP and CASE DN whole in the f lane.

        GTK's AIM caption cuts both to CASE; the app keeps them whole by choice.
        This reads what keypad_scene.c exported, so a cut in any form fails here
        once the fixtures are exported again.
        """
        for scene in _ALPHA_SCENES:
            payload = json.loads(
                (KEYPAD_FIXTURES_ROOT / f"{scene}.json").read_text(encoding="utf-8"),
            )
            labels = payload["labels"]
            _assert_true(labels[_F_LANE_OF_KEY_23] == "CASE UP")
            _assert_true(labels[_F_LANE_OF_KEY_28] == "CASE DN")

    def test_jni_uses_core_case_selection_rule(self) -> None:
        """Jni uses core case selection rule."""
        _assert_true(
            re.search(
                re.compile(
                    r"static bool_t isLowercaseAlphaSelected\(void\) \{"
                    r"\s*return \(alphaCase == AC_LOWER && !shiftF\) \|\|"
                    r"\s*\(alphaCase == AC_UPPER && shiftF\);"
                    r"\s*\}",
                    re.DOTALL,
                ),
                self.keypad_scene,
            ),
        )

    def test_jni_matches_upstream_alphabetic_key_gate(self) -> None:
        """Jni matches upstream alphabetic key gate."""
        _assert_true(
            re.search(
                re.compile(
                    r"static bool_t isAlphaKeyboardActive\(void\) \{\s*"
                    r"extern bool_t getSystemFlag\(int32_t sf\);\s*"
                    r"bool_t alphaFlag = getSystemFlag\(FLAG_ALPHA\);\s*"
                    r"return \(calcMode == CM_AIM\) \|\|\s*"
                    r"\(catalog && catalog != CATALOG_MVAR &&"
                    r" calcMode != CM_NIM\) \|\|\s*"
                    r"\(calcMode == CM_EIM\) \|\| tam\.alpha \|\|\s*"
                    r"\(calcMode == CM_ASSIGN &&\s*"
                    r"\(previousCalcMode == CM_AIM \|\|"
                    r" previousCalcMode == CM_EIM\)\) \|\|\s*"
                    r"\(calcMode == CM_PEM && alphaFlag\);\s*"
                    r"\}",
                    re.DOTALL,
                ),
                self.keypad_scene,
            ),
        )

    def test_jni_limits_case_swaps_to_latin_pairs(self) -> None:
        """Jni limits case swaps to latin pairs."""
        _assert_true("upper[0] >= 'A' && upper[0] <= 'Z'" in self.keypad_scene)
        _assert_true("lower[0] == (upper[0] - 'A' + 'a')" in self.keypad_scene)

    def test_jni_promotes_dynamic_alpha_preview_into_primary_label(self) -> None:
        """Jni promotes dynamic alpha preview into primary label, under NUM as GTK."""
        _assert_true(
            re.search(
                re.compile(
                    r"case KEYPAD_LABEL_PRIMARY: \{\s*"
                    r"const int16_t item = previewF\s*\?\s*key->fShiftedAim"
                    r"\s*:\s*previewG\s*\?\s*key->gShiftedAim"
                    r"\s*:\s*\(casePair && lowercaseSelected\)\s*\?\s*key->fShiftedAim"
                    r"\s*:\s*key->primaryAim;"
                    r"\s*return withNumLock\(item, previewF, previewG\);",
                    re.DOTALL,
                ),
                self.keypad_scene,
            ),
        )

    def test_jni_keeps_static_alpha_second_and_third_slots(self) -> None:
        """Jni keeps static alpha second and third slots, the f one under NUM as GTK."""
        _assert_true(
            re.search(
                re.compile(
                    r"case KEYPAD_LABEL_F:\s*"
                    r"return withNumLock\(key->fShiftedAim, true, false\);",
                    re.DOTALL,
                ),
                self.keypad_scene,
            ),
        )
        _assert_true(
            re.search(
                re.compile(
                    r"case KEYPAD_LABEL_G:\s*return key->gShiftedAim;",
                    re.DOTALL,
                ),
                self.keypad_scene,
            ),
        )

    def test_jni_builds_legacy_presentation_for_dynamic_snapshot_meta(self) -> None:
        """Jni builds legacy presentation for dynamic snapshot meta."""
        _assert_true(
            re.search(
                re.compile(
                    r"static void fillKeypadMeta\("
                    r"jint \*fill, jboolean isDynamic"
                    r"\) \{\s*"
                    r"bool_t alphaOn = isAlphaKeyboardActive\(\);\s*"
                    r"bool_t userKeyboardEnabled = "
                    r"isUserKeyboardEnabled\(\);\s*"
                    r"keypadMainLabelPresentation_t presentation = "
                    r"buildLegacyMainLabelPresentation\(\s*"
                    r"isDynamic != 0, alphaOn, userKeyboardEnabled\);\s*"
                    r"fillKeypadMetaForPresentation\(fill, &presentation\);\s*"
                    r"\}",
                    re.DOTALL,
                ),
                self.keypad_scene,
            ),
        )
        _assert_true(
            "resolveMainLabelRoles(key, keyCode, presentation);" in self.keypad_scene,
        )

    def test_main_key_primary_label_fits_to_button_width(self) -> None:
        """Main key primary label fits to button width."""
        _assert_true(
            "val primaryMaxWidth = "
            "primaryLabelMaxWidthPx(referenceCellToViewWidthScale)" in self.key_view,
        )
        _assert_true(
            "val resolvedPrimarySize = normalizedTextSizePx(primaryLabel, primarySize)"
            in self.key_view,
        )
        _assert_true(
            "fittedTextSizePx(primaryLabel, resolvedPrimarySize, primaryMaxWidth)"
            in self.key_view,
        )
        _assert_true(
            "C47TextRenderer.fittedTextSize(" in self.key_view,
        )
        _assert_true(
            "minScale = R47LabelLayoutPolicy.FITTED_TEXT_MIN_SCALE" in self.key_view,
        )

    def test_alpha_layout_keeps_letter_spacer_reserved_and_hidden(self) -> None:
        """Alpha layout keeps letter spacer reserved and hidden."""
        _assert_true(
            (
                "buttonParams.matchConstraintPercentWidth = "
                "(1f - letterRatio).coerceIn(0f, 1f)"
            )
            in self.key_view,
        )
        _assert_true(
            "keyState.layoutClass == KeypadSceneContract.LAYOUT_CLASS_ALPHA ||"
            in self.key_view,
        )
        _assert_true("letterLabel.visibility = View.INVISIBLE" in self.key_view)

    def test_alpha_layout_refreshes_offsets_without_forcing_lane_reset(self) -> None:
        """Alpha layout refreshes offsets without forcing lane reset."""
        _assert_true(
            re.search(
                re.compile(
                    r"override fun onSizeChanged\(w: Int, h: Int,"
                    r" oldw: Int, oldh: Int\) \{\s*"
                    r"super\.onSizeChanged\(w, h, oldw, oldh\)\s*"
                    r"updateFontSize\(currentShiftFOn, currentShiftGOn\)\s*"
                    r"updateFaceplateOffsets\(\)\s*"
                    r"\}",
                    re.DOTALL,
                ),
                self.key_view,
            ),
        )
        _assert_true(
            re.search(
                re.compile(
                    r"override fun onLayout\(changed: Boolean, left: Int,"
                    r" top: Int, right: Int, bottom: Int\) \{\s*"
                    r"super\.onLayout\(changed, left, top, right, bottom\)\s*"
                    r"updateFaceplateOffsets\(\)\s*"
                    r"\}",
                    re.DOTALL,
                ),
                self.key_view,
            ),
        )
        _assert_true(
            "internal fun applyTopLabelPlacementsAfterLayout(overlay: ReplicaOverlay) {"
            in self.keypad_layout,
        )
        _assert_true(
            re.search(
                re.compile(
                    r"mainKeyState = keyState\s*"
                    r"primaryLabel\.text = keyState\.primaryLabel\s*"
                    r"fLabel\.text = keyState\.fLabel\s*"
                    r"gLabel\.text = keyState\.gLabel\s*"
                    r"letterLabel\.text = keyState\.letterLabel\s*"
                    r"currentShiftFOn = resolvedShiftFOn\s*"
                    r"currentShiftGOn = resolvedShiftGOn\s*"
                    r"applySceneStyling\(keyState\)\s*"
                    r"applyLabelVisibility\(keyState\)\s*"
                    r"updateFontSize\(currentShiftFOn, currentShiftGOn\)\s*"
                    r"refreshMainKeyRenderSpec\(\)\s*"
                    r"requestLayout\(\)\s*"
                    r"invalidate\(\)",
                    re.DOTALL,
                ),
                self.key_view,
            ),
        )
        _assert_true(
            re.search(
                re.compile(
                    r"internal fun applyTopLabelPlacement\("
                    r"placement: TopLabelLanePlacement\?\) \{.*?"
                    r"val resolvedPlacement = placement"
                    r" \?: TopLabelLanePlacement\.DEFAULT\s*"
                    r"if \(topLabelPlacement == resolvedPlacement\) \{\s*return\s*\}\s*"
                    r"val scaleChanged =\s*"
                    r"topLabelPlacement\.fScale != resolvedPlacement\.fScale \|\|\s*"
                    r"topLabelPlacement\.gScale != resolvedPlacement\.gScale\s*"
                    r"topLabelPlacement = resolvedPlacement\s*"
                    r"if \(scaleChanged\) \{\s*"
                    r"updateFontSize\(currentShiftFOn, currentShiftGOn\)\s*"
                    r"requestLayout\(\)\s*"
                    r"\} else \{\s*"
                    r"updateFaceplateOffsets\(\)",
                    re.DOTALL,
                ),
                self.key_view,
            ),
        )
        _assert_true(
            not re.search(
                re.compile(
                    r"internal fun updateLabels\(snapshot: KeypadSnapshot\) \{.*?"
                    r"topLabelPlacement = TopLabelLanePlacement\.DEFAULT",
                    re.DOTALL,
                ),
                self.key_view,
            ),
        )


if __name__ == "__main__":
    unittest.main()
