"""Exercise the live R47 keyboard-layout contract against the current tree.

It holds the `assign.c` layout-truth rules, the `items.c` shift and display vocabulary
for the audited slice, representative generated `assign.c` semantics, the shift keys'
hints `HOME` and `CUST`, the name GTK's g caption gives the menu the core calls `MyM`,
the blank g label, the U+00B7 visible-space placeholder, and the formatter assists,
among them GTK's AIM cut of `SUP UP` and `SUB DN` to `SUP` and `SUB`, and fails on
drift between the live payload and `r47_keyboard_layout_contract.json`.
"""

from __future__ import annotations

import unittest
from typing import ClassVar, cast

from r47_contracts._contract_data import load_keyboard_layout_contract
from r47_contracts.derive_keyboard_layout_contract import (
    ASSIGN_VARIANT_TABLE_NAMES,
    EXPECTED_VARIANT_KEY_COUNT,
    R47_VARIANTS,
    build_keyboard_layout_contract_payload,
)


class KeyboardLayoutContractTest(unittest.TestCase):
    """Verify the maintained keyboard-layout contract against live repo sources."""

    expected_contract: ClassVar[dict[str, object]]
    canonical_source: ClassVar[dict[str, object]]
    variant_key_counts: ClassVar[dict[str, int]]
    shift_legends: ClassVar[dict[str, dict[str, str]]]
    assign_shift_rows: ClassVar[dict[str, dict[str, str]]]
    representative_assign_rows: ClassVar[dict[str, dict[str, str]]]
    core_display_names: ClassVar[dict[str, str]]
    android_static_overrides: ClassVar[dict[str, dict[str, str]]]
    android_formatter_assists: ClassVar[dict[str, bool]]
    android_fixture_expectations: ClassVar[dict[str, dict[str, dict[str, str]]]]

    @classmethod
    def setUpClass(cls) -> None:
        """Load the derived contract payload once for the class."""
        payload = build_keyboard_layout_contract_payload()
        cls.expected_contract = load_keyboard_layout_contract()
        cls.canonical_source = cast("dict[str, object]", payload["canonical_source"])
        cls.variant_key_counts = cast(
            "dict[str, int]",
            payload["variant_key_counts"],
        )
        cls.shift_legends = cast(
            "dict[str, dict[str, str]]",
            payload["shift_legends"],
        )
        cls.assign_shift_rows = cast(
            "dict[str, dict[str, str]]",
            payload["assign_shift_rows"],
        )
        cls.representative_assign_rows = cast(
            "dict[str, dict[str, str]]",
            payload["representative_assign_rows"],
        )
        cls.core_display_names = cast(
            "dict[str, str]",
            payload["core_display_names"],
        )
        cls.android_static_overrides = cast(
            "dict[str, dict[str, str]]",
            payload["android_static_overrides"],
        )
        cls.android_formatter_assists = cast(
            "dict[str, bool]",
            payload["android_formatter_assists"],
        )
        cls.android_fixture_expectations = cast(
            "dict[str, dict[str, dict[str, str]]]",
            payload["android_fixture_expectations"],
        )

    def test_keyboard_layout_payload_matches_contract_json(self) -> None:
        """Freshness guard only: the committed JSON equals the live deriver output.

        This compares the deriver against its own committed snapshot, so it cannot
        catch a correct-looking-but-wrong payload -- on drift the documented fix is
        to re-run the deriver, which re-blesses whatever new output appears. The
        real oracles are the structural tests below that assert literal labels
        parsed from assign.c/items.c and the JNI bridge against fixed expectations;
        this one only flags an un-regenerated snapshot.
        """
        actual = build_keyboard_layout_contract_payload()
        if actual != self.expected_contract:
            message = "Keyboard-layout contract JSON is stale; re-run the deriver"
            raise AssertionError(message)

    def test_canonical_source_points_at_assign_items_and_android_bridge(self) -> None:
        """The maintained keyboard audit is rooted in assign.c, items.c, and JNI."""
        assert self.canonical_source["assign_path"] == "src/c47/assign.c"
        assert self.canonical_source["items_path"] == "src/c47/items.c"
        assert (
            self.canonical_source["keypad_scene_path"]
            == "android/app/src/main/cpp/r47zen/keypad_scene.c"
        )

    def test_assign_tables_expose_complete_r47_variant_family(self) -> None:
        """Assign tables expose the full four-variant R47 family with 37 keys each."""
        for variant_name in R47_VARIANTS:
            assert self.variant_key_counts[variant_name] == EXPECTED_VARIANT_KEY_COUNT

    def test_items_define_shift_legends_for_the_r47_variant_family(self) -> None:
        """Assign primary items resolve through items.c to the expected shift labels."""
        assert self.core_display_names["ITM_SHIFTf"] == "f"
        assert self.core_display_names["ITM_SHIFTg"] == "g"
        assert self.core_display_names["KEY_fg"] == "f/g"
        assert self.shift_legends["R47"] == {"35": "f", "36": "g"}
        assert self.shift_legends["R47bkfg"] == {"35": "", "36": "f/g"}
        assert self.shift_legends["R47fgbk"] == {"35": "f/g", "36": ""}
        assert self.shift_legends["R47fg_g"] == {"35": "f/g", "36": "g"}

    def test_assign_tables_keep_shift_variant_structure(self) -> None:
        """Generated assign tables keep the expected shift-variant structure."""
        assert self.assign_shift_rows["R47"] == {"35": "ITM_SHIFTf", "36": "ITM_SHIFTg"}
        assert self.assign_shift_rows["R47bkfg"] == {"35": "ITM_NULL", "36": "KEY_fg"}
        assert self.assign_shift_rows["R47fgbk"] == {"35": "KEY_fg", "36": "ITM_NULL"}
        assert self.assign_shift_rows["R47fg_g"] == {"35": "KEY_fg", "36": "ITM_SHIFTg"}

        assert set(self.assign_shift_rows) == set(ASSIGN_VARIANT_TABLE_NAMES)

    def test_assign_tables_keep_representative_semantic_rows(self) -> None:
        """Generated assign tables keep the representative semantic rows we rely on."""
        assert self.representative_assign_rows["51"] == {
            "primary": "ITM_XEQ",
            "f_shifted": "ITM_AIM",
            "g_shifted": "ITM_GTO",
        }
        assert self.representative_assign_rows["52"] == {
            "primary": "ITM_7",
            "f_shifted": "ITM_sin",
            "g_shifted": "ITM_arcsin",
        }
        assert self.representative_assign_rows["61"] == {
            "primary": "ITM_UP1",
            "f_shifted": "ITM_BST",
            "g_shifted": "ITM_RBR",
        }
        assert self.representative_assign_rows["81"] == {
            "primary": "ITM_EXIT1",
            "f_shifted": "ITM_OFF",
            "g_shifted": "-MNU_INFO",
        }
        assert self.representative_assign_rows["84"] == {
            "primary": "ITM_RS",
            "f_shifted": "ITM_PR",
            "g_shifted": "-MNU_PFN",
        }
        assert self.representative_assign_rows["85"] == {
            "primary": "ITM_ADD",
            "f_shifted": "-MNU_CATALOG",
            "g_shifted": "-MNU_CONST",
        }

    def test_android_static_overrides_stay_limited_to_renderer_specific_exceptions(
        self,
    ) -> None:
        """Key 37 follows the shared visible-space formatter, not a slot literal."""
        assert self.core_display_names["MNU_HOME"] == "HOME"
        assert self.core_display_names["MNU_MyMenu"] == "MyM"
        assert "11" not in self.android_static_overrides
        assert "12" not in self.android_static_overrides
        assert "37" not in self.android_static_overrides

    def test_android_formatter_assists_stay_explicit(self) -> None:
        """Android label compaction and glyph assists remain explicit code policy."""
        assert self.android_formatter_assists["space_placeholder"]
        assert self.android_formatter_assists["mode_hash_to_hash"]
        assert self.android_formatter_assists["linpol_to_lnp_in_primary_f_and_g"]
        assert self.android_formatter_assists["my_menu_to_cust_in_g_and_hint"]
        assert self.android_formatter_assists["slash_to_divide_glyph_in_tam"]
        assert self.android_formatter_assists["sup_up_sub_dn_to_sup_sub_in_aim"]

    def test_android_fixture_expectations_capture_representative_app_layouts(
        self,
    ) -> None:
        """Representative keypad fixtures stay aligned with the shared contract.

        This keeps the shared JSON resource anchored to current exported app
        states.
        """
        assert self.android_fixture_expectations["default-keypad"]["11"] == {
            "primary_label": "f",
            "f_label": "HOME",
            "g_label": "",
            "letter_label": "",
        }
        assert (
            self.android_fixture_expectations["default-keypad"]["11"]["primary_label"]
            == self.core_display_names["ITM_SHIFTf"]
        )
        assert self.android_fixture_expectations["default-keypad"]["12"] == {
            "primary_label": "g",
            "f_label": "CUST",
            "g_label": "",
            "letter_label": "",
        }
        assert (
            self.android_fixture_expectations["default-keypad"]["12"]["primary_label"]
            == self.core_display_names["ITM_SHIFTg"]
        )
        assert (
            self.android_fixture_expectations["shift-f-preview"]["35"]["primary_label"]
            == "SHOW"
        )
        assert (
            self.android_fixture_expectations["shift-g-preview"]["35"]["primary_label"]
            == "a b/c"
        )
        assert (
            self.android_fixture_expectations["default-keypad"]["37"]["letter_label"]
            == "·_·"
        )
        # The hint shows the faceplate's CUST in every scene, never the core's name
        # for the menu; run_main_key_parity_contract.sh holds it to GTK's caption.
        for scene_expectations in self.android_fixture_expectations.values():
            assert scene_expectations["12"]["f_label"] == "CUST"
            for key_expectation in scene_expectations.values():
                assert (
                    key_expectation["f_label"] != self.core_display_names["MNU_MyMenu"]
                )


if __name__ == "__main__":
    unittest.main()
