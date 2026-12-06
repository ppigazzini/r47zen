"""Read the keypad snapshot's wire layout from the header that defines it.

`keypad_fixture_bridge.h` names every number of the layout in its
`R47_KEYPAD_*` enum: the key count, the labels a key carries and the slot of
each, and the offset of every meta lane. The Kotlin decoder and the exported
fixtures must agree with it, which `test_keypad_snapshot_wire_contract.py`
holds; every Python reader of the fixtures takes the layout from here, so none
keeps a number of its own that a protocol change would leave behind.
"""

from __future__ import annotations

import re
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import ANDROID_CPP_ROOT

if TYPE_CHECKING:
    from collections.abc import Mapping
    from pathlib import Path

KEYPAD_BRIDGE_HEADER: Final = ANDROID_CPP_ROOT / "keypad_fixture_bridge.h"

# The label lanes of a key, each to the enumerator naming its slot.
LANE_SLOT_NAMES: Final = {
    "primary": "LABEL_PRIMARY",
    "f": "LABEL_F",
    "g": "LABEL_G",
    "letter": "LABEL_LETTER",
}

_PREFIX: Final = "R47_KEYPAD_"
_ENTRY: Final = re.compile(r"R47_KEYPAD_(?P<name>\w+)\s*=\s*(?P<expr>[^,}]+)")


def _term(token: str, values: Mapping[str, int]) -> int:
    """Evaluate one enum term: a literal, an earlier name, or `a << b`."""
    if "<<" in token:
        base, shift = (part.strip() for part in token.split("<<"))
        return _term(base, values) << _term(shift, values)
    if token.isdigit():
        return int(token)
    return values[token.removeprefix(_PREFIX)]


def keypad_wire_layout(header: Path = KEYPAD_BRIDGE_HEADER) -> dict[str, int]:
    """Return every `R47_KEYPAD_*` enumerator of `header`, prefix dropped.

    The enum is read in order, each value a sum of literals, earlier names, and
    shifts, as the header writes them.
    """
    text = header.read_text(encoding="utf-8")
    start = text.find("enum {")
    end = text.find("};", start)
    if start < 0 or end < 0:
        message = f"keypad enum block not found in {header}"
        raise AssertionError(message)
    values: dict[str, int] = {}
    for match in _ENTRY.finditer(text[start:end]):
        values[match.group("name")] = sum(
            _term(term.strip(), values) for term in match.group("expr").split("+")
        )
    if not values:
        message = f"no R47_KEYPAD_ enumerator in {header}"
        raise AssertionError(message)
    return values


def lane_slots(layout: Mapping[str, int]) -> dict[str, int]:
    """Return each label lane's slot within a key's labels."""
    return {lane: layout[name] for lane, name in LANE_SLOT_NAMES.items()}


def label_index(layout: Mapping[str, int], key_code: int, lane: str) -> int:
    """Return where key `key_code`'s `lane` label sits in the flat label array."""
    return (key_code - 1) * layout["LABELS_PER_KEY"] + lane_slots(layout)[lane]
