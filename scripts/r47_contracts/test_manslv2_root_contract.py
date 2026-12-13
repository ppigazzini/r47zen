"""Hold the MANSLV2 root oracle to the Dottie number, computed apart from the core.

MANSLV2 solves cos x = x and leaves in Y the root's first 999 digits after
"0.". host_workload_regression.c and ProgramFixtureInstrumentedTest.kt each keep
a copy of those digits, which their MANSLV2 scenarios hold Y to. This contract
computes the root by Newton's method on cos x - x in Python's decimal module, to
1030 digits, and requires both copies to be its first 999 digits after "0.",
and the digits after them to keep the cut away from a rounding edge.
"""

from __future__ import annotations

import re
import unittest
from decimal import Decimal, localcontext
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from pathlib import Path

_HARNESS: Final = (
    REPO_ROOT / "scripts" / "workload-regressions" / "host_workload_regression.c"
)
_ANDROID_TEST: Final = (
    REPO_ROOT
    / "android"
    / "app"
    / "src"
    / "androidTest"
    / "java"
    / "io"
    / "github"
    / "ppigazzini"
    / "r47zen"
    / "ProgramFixtureInstrumentedTest.kt"
)
_DIGITS: Final = 999
_PRECISION: Final = 1030


def _cos_sin(x: Decimal, tiny: Decimal) -> tuple[Decimal, Decimal]:
    """Return cos x and sin x by their Taylor series, to below tiny."""
    cos, sin = Decimal(1), x
    cos_term, sin_term = Decimal(1), x
    x2 = x * x
    k = 1
    while abs(cos_term) >= tiny or abs(sin_term) >= tiny:
        cos_term = -cos_term * x2 / ((2 * k - 1) * (2 * k))
        sin_term = -sin_term * x2 / ((2 * k) * (2 * k + 1))
        cos += cos_term
        sin += sin_term
        k += 1
    return cos, sin


def dottie_digits() -> str:
    """Return the root of cos x = x, as the digits after "0.", to _PRECISION."""
    with localcontext() as context:
        context.prec = _PRECISION + 10
        tiny = Decimal(10) ** -(_PRECISION + 5)
        x = Decimal("0.739")
        step = Decimal(1)
        while abs(step) >= tiny:
            cos, sin = _cos_sin(x, tiny)
            step = (cos - x) / (-sin - 1)
            x -= step
        cos, _ = _cos_sin(x, tiny)
        if abs(cos - x) >= Decimal(10) ** -_PRECISION:
            msg = "Newton's method did not converge on cos x = x"
            raise AssertionError(msg)
        text = f"{x:.{_PRECISION}f}"
    return text.removeprefix("0.")


def _quoted_digits(path: Path, start: str, end: str) -> str:
    """Return the digits of the string literals between start and end."""
    text = path.read_text(encoding="utf-8")
    found = re.search(re.escape(start) + r"(.*?)" + re.escape(end), text, re.DOTALL)
    if found is None:
        msg = f"{path.name} holds no {start!r} ... {end!r}"
        raise AssertionError(msg)
    return "".join(re.findall(r'"([0-9]+)"', found[1]))


class Manslv2RootContract(unittest.TestCase):
    """Both copies of the MANSLV2 root are the Dottie number's digits."""

    root: str

    @classmethod
    def setUpClass(cls) -> None:
        """Compute the root once for every test."""
        cls.root = dottie_digits()

    def test_root_starts_as_the_program_listing_says(self) -> None:
        """MANSLV2.p47u's header gives the root's first 34 digits."""
        assert self.root.startswith("7390851332151606416553120876738734")

    def test_the_cut_is_away_from_a_rounding_edge(self) -> None:
        """The digits after the 999th are neither all zeros nor all nines."""
        after = self.root[_DIGITS : _DIGITS + 4]
        assert after not in {"0000", "9999"}, after

    def test_harness_holds_the_root(self) -> None:
        """host_workload_regression.c's kManslv2RootDigits is the root."""
        digits = _quoted_digits(
            _HARNESS, "static const char kManslv2RootDigits[] =", ";"
        )
        assert digits == self.root[:_DIGITS], digits

    def test_android_test_holds_the_root(self) -> None:
        """ProgramFixtureInstrumentedTest.kt's MANSLV2_ROOT_DIGITS is the root."""
        digits = _quoted_digits(
            _ANDROID_TEST, "private const val MANSLV2_ROOT_DIGITS =", "\n    }"
        )
        assert digits == self.root[:_DIGITS], digits


if __name__ == "__main__":
    unittest.main()
