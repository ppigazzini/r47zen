"""Hold the app's Kotlin files to no reference cycle but the ones a ledger names.

A cycle of files means none of them can change, move, or be tested without the
others: the view that hosts a palette its painters import back, the engine that
reads its defaults from the controller that configures it. This reads each main
Kotlin file's top-level types and objects, joins two files when one names the
other's declaration outside a comment, and finds the strongly connected parts.
Every part of more than one file must be in `ALLOWED`, with the reason it stays,
and every entry there must still be a cycle. Seeded graphs prove both
directions fail first.

Limit: a reference is a whole-word name in the code, so a name a string or a
local declaration shadows can join two files that do not depend on each other.
"""

from __future__ import annotations

import re
import unittest
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Mapping

_SOURCES: Final = REPO_ROOT / "android/app/src/main/java/io/github/ppigazzini/r47zen"
_DECLARATION: Final = re.compile(
    r"^(?:(?:public|internal|private|data|sealed|enum|abstract|open|value|annotation)\s+)*"
    r"(?:class|object|interface)\s+([A-Z][A-Za-z0-9_]*)",
    re.MULTILINE,
)
_COMMENT: Final = re.compile(r"//[^\n]*|/\*.*?\*/", re.DOTALL)

# Cycles that stay, each with its reason.
ALLOWED: Final = {
    frozenset({"MainActivity", "SettingsActivity", "FactoryResetController"}): (
        "Activities name each other's classes in their intents"
    ),
}


def _pop_part(stack: list[str], on_stack: set[str], root: str) -> frozenset[str]:
    """Pop the stack down to `root`; return what was popped."""
    part = set()
    while True:
        top = stack.pop()
        on_stack.discard(top)
        part.add(top)
        if top == root:
            return frozenset(part)


def strongly_connected(graph: Mapping[str, set[str]]) -> list[frozenset[str]]:
    """Return the parts of more than one node, by Tarjan's algorithm."""
    index: dict[str, int] = {}
    low: dict[str, int] = {}
    stack: list[str] = []
    on_stack: set[str] = set()
    parts: list[frozenset[str]] = []

    def visit(node: str) -> None:
        index[node] = low[node] = len(index)
        stack.append(node)
        on_stack.add(node)
        for nxt in sorted(graph.get(node, ())):
            if nxt not in index:
                visit(nxt)
                low[node] = min(low[node], low[nxt])
            elif nxt in on_stack:
                low[node] = min(low[node], index[nxt])
        if low[node] == index[node]:
            part = _pop_part(stack, on_stack, node)
            if len(part) > 1:
                parts.append(part)

    for node in sorted(graph):
        if node not in index:
            visit(node)
    return parts


def reference_graph(texts: Mapping[str, str]) -> dict[str, set[str]]:
    """Return file -> files whose top-level declarations it names."""
    owner = {
        name: file
        for file, text in texts.items()
        for name in _DECLARATION.findall(text)
    }
    pattern = re.compile(r"\b(" + "|".join(map(re.escape, sorted(owner))) + r")\b")
    return {
        file: {owner[n] for n in pattern.findall(_COMMENT.sub("", text))} - {file}
        for file, text in texts.items()
    }


def cycle_problems(graph: Mapping[str, set[str]]) -> list[str]:
    """Return each cycle not allowed and each allowed one that is gone."""
    parts = strongly_connected(graph)
    found = [
        f"cycle {sorted(part)} is not in ALLOWED"
        for part in parts
        if part not in ALLOWED
    ]
    found.extend(
        f"ALLOWED names {sorted(part)}, which is no longer a cycle"
        for part in ALLOWED
        if part not in parts
    )
    return found


class KotlinCyclesContractTest(unittest.TestCase):
    """No file cycle but the allowed ones."""

    def test_the_check_refuses_a_new_cycle_and_a_stale_entry(self) -> None:
        """Seeded graphs: a new cycle and a gone allowed one each fail."""
        allowed = next(iter(ALLOWED))
        ring = {
            a: {b}
            for a, b in zip(
                sorted(allowed),
                sorted(allowed)[1:] + sorted(allowed)[:1],
                strict=True,
            )
        }
        if cycle_problems({**ring, "A": {"B"}, "B": {"A"}}) == []:
            message = "the check passed a new two-file cycle"
            raise AssertionError(message)
        if cycle_problems({}) == []:
            message = "the check passed an allowed cycle that is gone"
            raise AssertionError(message)
        if cycle_problems(ring):
            message = "the check refused the allowed cycle"
            raise AssertionError(message)

    def test_the_main_sources_hold_no_other_cycle(self) -> None:
        """The live graph's cycles are exactly the allowed ones."""
        texts = {
            p.stem: p.read_text(encoding="utf-8") for p in sorted(_SOURCES.glob("*.kt"))
        }
        if len(texts) <= 1:
            message = (
                f"found {len(texts)} Kotlin files under {_SOURCES}, so checked none"
            )
            raise AssertionError(message)
        problems = cycle_problems(reference_graph(texts))
        if problems:
            raise AssertionError("\n".join(problems))


if __name__ == "__main__":
    unittest.main()
