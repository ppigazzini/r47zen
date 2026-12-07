"""Prove the laws of the pure helpers the contract derivers and gates rest on.

A re-derived golden only proves the deriver agrees with itself. These helpers
compute what reaches a golden or a gate, so each is held to a law over inputs
hypothesis generates, not only over today's data:

* the font golden's codepoint ranges expand back to the codepoints compressed,
  sorted, disjoint, and maximal;
* the touch grid's centerline boundaries are one more than the centers,
  strictly increasing, put each center strictly inside its cell, and move with
  a translation of the centers;
* a Kotlin ARGB constant read as a signed int32 lands in the int32 range,
  congruent to the value modulo 2^32, and keeps a value already in range;
* the 16 KB gate's varint reader decodes what an independent encoder wrote and
  reports where the next field starts;
* a module group resolves from Google's repository exactly when it is a listed
  group or one of its subgroups, never a mere prefix.

Each property runs derandomized with no example database, so a contract run is
reproducible; each was seen to fail on a mutated helper.

The int32 property takes the range's edges as explicit examples.
"""

from __future__ import annotations

import string
import unittest
from itertools import pairwise
from typing import Final

from hypothesis import example, given, settings
from hypothesis import strategies as st

from r47_contracts._kotlin_consts import _to_signed_int32
from r47_contracts.derive_key_font_policy import _compress_codepoint_ranges
from r47_contracts.derive_touch_grid import _centerline_boundaries
from r47_contracts.page_alignment_16k import _varint
from r47_contracts.spdx_inventory import GOOGLE_MAVEN, MAVEN_CENTRAL, repository_for

_INT32_MIN: Final = -(2**31)
_INT32_SPAN: Final = 2**32
_LAWS: Final = settings(
    derandomize=True,
    database=None,
    deadline=None,
    max_examples=300,
)
_GROUP: Final = st.text(alphabet=string.ascii_lowercase, min_size=1, max_size=6)


def _encode_varint(value: int) -> bytes:
    """Encode VALUE as a base-128 varint, the low group first."""
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        if not value:
            out.append(byte)
            return bytes(out)
        out.append(byte | 0x80)


def _fail(message: str) -> None:
    raise AssertionError(message)


class DeriverLawsContractTest(unittest.TestCase):
    """Each helper holds its law over generated inputs."""

    @_LAWS
    @given(st.sets(st.integers(min_value=0, max_value=0x10FFFF), max_size=60))
    def test_codepoint_ranges_round_trip(self, codepoints: set[int]) -> None:
        """Ranges expand to the codepoints and are sorted, disjoint, maximal."""
        ranges = _compress_codepoint_ranges(sorted(codepoints))
        expanded = {c for start, end in ranges for c in range(start, end + 1)}
        if expanded != codepoints:
            _fail(f"{ranges} expands to other codepoints than {sorted(codepoints)}")
        for (_, end), (start, _) in pairwise(ranges):
            if start <= end + 1:
                _fail(f"{ranges} has ranges out of order, overlapping, or adjacent")

    @_LAWS
    @given(
        st.lists(st.integers(min_value=1, max_value=40), min_size=1, max_size=12),
        st.integers(min_value=-500, max_value=500),
        st.integers(min_value=-1000, max_value=1000),
    )
    def test_boundaries_frame_each_center(
        self,
        gaps: list[int],
        first: int,
        shift: int,
    ) -> None:
        """Boundaries are increasing, frame each center, and translate with them."""
        centers = [float(first)]
        for gap in gaps:
            centers.append(centers[-1] + gap)
        boundaries = _centerline_boundaries(centers, label="generated")
        if len(boundaries) != len(centers) + 1:
            _fail(f"{len(boundaries)} boundaries for {len(centers)} centers")
        for index, center in enumerate(centers):
            if not boundaries[index] < center < boundaries[index + 1]:
                _fail(f"center {center} is not inside {boundaries[index : index + 2]}")
        moved = _centerline_boundaries([c + shift for c in centers], label="moved")
        if moved != [b + shift for b in boundaries]:
            _fail(f"shifting the centers by {shift} did not shift the boundaries")

    @_LAWS
    @given(st.integers(min_value=-(2**40), max_value=2**40))
    # The edges of the range and of the wrap, which random draws rarely hit.
    @example(2**31 - 1)
    @example(2**31)
    @example(-(2**31))
    @example(-(2**31) - 1)
    @example(2**32 - 1)
    def test_int32_wrap(self, value: int) -> None:
        """The result is an int32 congruent to the value modulo 2^32."""
        wrapped = _to_signed_int32(float(value))
        if not _INT32_MIN <= wrapped < _INT32_MIN + _INT32_SPAN:
            _fail(f"{value} wraps to {wrapped}, outside int32")
        if (wrapped - value) % _INT32_SPAN:
            _fail(f"{value} wraps to {wrapped}, not congruent modulo 2^32")
        if _INT32_MIN <= value < _INT32_MIN + _INT32_SPAN and wrapped != value:
            _fail(f"{value} is an int32 and wraps to {wrapped}")

    @_LAWS
    @given(st.integers(min_value=0, max_value=2**64 - 1), st.binary(max_size=4))
    def test_varint_round_trip(self, value: int, prefix: bytes) -> None:
        """The reader decodes the encoder's bytes and points past them."""
        start = len(prefix)
        encoded = _encode_varint(value)
        data = prefix + encoded + b"\x01"
        if _varint(data, start) != (value, start + len(encoded)):
            _fail(
                f"{value} encoded as {encoded.hex()} decodes as {_varint(data, start)}",
            )

    @_LAWS
    @given(st.lists(_GROUP, min_size=1, max_size=4), _GROUP, _GROUP)
    def test_subgroups_resolve_from_google(
        self,
        names: list[str],
        listed_suffix: str,
        other: str,
    ) -> None:
        """A listed group and its subgroups are Google's; a mere prefix is not."""
        groups = tuple(f"com.{name}" for name in names)
        group = groups[0]
        for resolved in (group, f"{group}.{listed_suffix}"):
            if repository_for(resolved, groups) != GOOGLE_MAVEN:
                _fail(f"{resolved} under {groups} does not resolve from Google")
        prefixed = f"{group}{other}"
        if prefixed not in groups and repository_for(prefixed, groups) != MAVEN_CENTRAL:
            _fail(f"{prefixed} only starts with {group} and resolves from Google")


if __name__ == "__main__":
    unittest.main()
