"""Lock Kotlin visual-policy constants to the Python visual-policy payload."""

import unittest
from typing import Final

import pytest

from r47_contracts._kotlin_consts import parse_kotlin_const_values_from_paths
from r47_contracts._kotlin_sources import kotlin_sources_declaring
from r47_contracts.derive_key_visual_policy import build_key_visual_policy_payload

_KOTLIN_VISUAL_POLICY_PATH = kotlin_sources_declaring("R47KeySurfacePolicy")[0]


def _require_mapping(value: object, *, name: str) -> dict[str, object]:
    if not isinstance(value, dict):
        message = f"Expected {name} to be a dict, got {type(value).__name__}"
        raise TypeError(message)
    return {
        key: nested_value for key, nested_value in value.items() if isinstance(key, str)
    }


def _require_number(value: object, *, name: str) -> float:
    if isinstance(value, bool) or not isinstance(value, int | float):
        message = f"Expected {name} to be numeric, got {type(value).__name__}"
        raise TypeError(message)
    return float(value)


# The tolerance every float comparison here allows, absolute and inclusive.
TOLERANCE: Final = 1e-6


class KeyVisualPolicyContractTest(unittest.TestCase):
    """Verify that Kotlin visual-policy constants match the Python payload."""

    @classmethod
    def setUpClass(cls) -> None:
        """Load the shared payload and Kotlin constants once for the module."""
        cls.payload: dict[str, object] = build_key_visual_policy_payload()
        cls.kotlin: dict[str, float] = parse_kotlin_const_values_from_paths(
            [_KOTLIN_VISUAL_POLICY_PATH],
        )

    def test_visual_policy_constants_match_python_contract(self) -> None:
        """Keep the Kotlin visual-policy constants aligned with the Python payload."""
        expected = _require_mapping(
            self.payload["visual_policy_constants"],
            name="visual_policy_constants",
        )
        for name, value in expected.items():
            assert self.kotlin[name] == pytest.approx(
                _require_number(value, name=f"visual_policy_constants.{name}"),
                abs=TOLERANCE,
            )


if __name__ == "__main__":
    unittest.main()
