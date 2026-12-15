"""Hold the app's Kotlin packages to one direction and its files to no cycle.

The shell splits into packages by what each may depend on: `core.model` on
nothing, `core.geometry` on the model, `render` on the core, `ui` on rendering
and the core, `storage` on the model, the JNI-bound root on the core and
storage, and `shell` on everything. Code under `core` imports no Android, so it
runs on the plain JVM. This reads each main Kotlin file's package, its imports,
and the names its code spells out in full, outside a comment or string, and fails
on one across packages `DIRECTION` does not allow, and on an Android one under
`core`. Inside the packages, files join when one names
another's top-level type or object outside a comment or string; every strongly
connected part of more than one file must be in `ALLOWED` with its reason, and
every entry there must still be a cycle. Seeded inputs prove each rule fails
first.

Limit: a name a local declaration shadows can join two files that do not depend
on each other.

Nothing under `core` names the generated `R`, `BuildConfig`, or view bindings
either. The seeds: a new cycle, a stale entry, an upward import, an Android import
in `core`, the same two spelled out in full with no import, and a package the table
lacks; and a file naming Android only in a comment and a string passes.
"""

from __future__ import annotations

import re
import unittest
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Mapping

_SOURCES: Final = REPO_ROOT / "android/app/src/main/java/io/github/ppigazzini/r47zen"
_BASE: Final = "io.github.ppigazzini.r47zen"
_DECLARATION: Final = re.compile(
    r"^(?:(?:public|internal|private|data|sealed|enum|abstract|open|value|annotation)\s+)*"
    r"(?:class|object|interface)\s+([A-Z][A-Za-z0-9_]*)",
    re.MULTILINE,
)
# A string and a comment in one pass: "*/*" in a string opens no comment.
_CODE: Final = re.compile(r'"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|//[^\n]*|/\*[\s\S]*?\*/')
_PACKAGE: Final = re.compile(r"^package ([\w.]+)$", re.MULTILINE)
_IMPORT: Final = re.compile(r"^import ([\w.]+)", re.MULTILINE)
_ANDROID: Final = ("android.", "androidx.", "com.google.android.")
# The package and import lines, which _IMPORT and _PACKAGE read.
_HEADER: Final = re.compile(r"^(?:package|import) [^\n]*$", re.MULTILINE)
# A name spelled out from its root package, such as android.graphics.Rect().
_QUALIFIED: Final = re.compile(
    r"(?<![\w.])((?:androidx?|com\.google\.android|"
    + re.escape(_BASE)
    + r")(?:\.\w+)+)",
)
# What the build generates in the app's namespace: resources, build fields, and
# view bindings, Android-facing, so outside core only.
_GENERATED: Final = (f"{_BASE}.R", f"{_BASE}.BuildConfig", f"{_BASE}.databinding.")

# What each package may import from the others; "" is the JNI-bound root.
DIRECTION: Final[dict[str, frozenset[str]]] = {
    "core.model": frozenset(),
    "core.geometry": frozenset({"core.model"}),
    "render": frozenset({"core.model", "core.geometry"}),
    "ui": frozenset({"core.model", "core.geometry", "render"}),
    "storage": frozenset({"core.model"}),
    "": frozenset({"core.model", "core.geometry", "storage"}),
    "shell": frozenset({"core.model", "core.geometry", "render", "ui", "storage", ""}),
}

# File cycles that stay, each with its reason.
ALLOWED: Final = {
    frozenset({"MainActivity", "SettingsActivity", "FactoryResetController"}): (
        "MainActivity owns the controller, and the intents name the Activities"
    ),
}


def _code(text: str) -> str:
    """Return `text` with its comments dropped and its strings emptied."""
    return _CODE.sub(lambda m: '""' if m.group(0).startswith('"') else "", text)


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
    """Return file -> files whose top-level types or objects it names."""
    owner = {
        name: file
        for file, text in texts.items()
        for name in _DECLARATION.findall(text)
    }
    pattern = re.compile(r"\b(" + "|".join(map(re.escape, sorted(owner))) + r")\b")
    return {
        file: {owner[name] for name in pattern.findall(_code(text))} - {file}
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


def _subpackage(name: str) -> str | None:
    """Return the app package `name` lies in, "" for the root, None outside."""
    if name == _BASE:
        return ""
    if not name.startswith(_BASE + "."):
        return None
    return ".".join(
        part for part in name.removeprefix(_BASE + ".").split(".") if part.islower()
    )


def references(text: str) -> list[tuple[str, str]]:
    """Return each name a file imports, then each its code spells out in full."""
    named = _QUALIFIED.findall(_HEADER.sub("", _code(text)))
    return [("imports", n) for n in _IMPORT.findall(text)] + [
        ("names", n) for n in named
    ]


def direction_problems(texts: Mapping[str, str]) -> list[str]:
    """Return each import or name that crosses packages against `DIRECTION`."""
    problems = []
    for file, text in sorted(texts.items()):
        declared = _PACKAGE.search(text)
        mine = _subpackage(declared.group(1)) if declared else None
        if mine is None or mine not in DIRECTION:
            problems.append(
                f"{file} is in package {mine!r}, which DIRECTION does not name",
            )
            continue
        for verb, imported in references(text):
            generated = imported.startswith(_GENERATED)
            if mine.startswith("core") and imported.startswith(
                (*_ANDROID, *_GENERATED),
            ):
                problems.append(
                    f"{file} ({mine}) {verb} {imported}: core runs without Android",
                )
            theirs = None if generated else _subpackage(imported.rpartition(".")[0])
            if theirs is not None and theirs != mine and theirs not in DIRECTION[mine]:
                problems.append(f"{file} ({mine or 'root'}) {verb} {imported}")
    return problems


def _main_sources() -> dict[str, str]:
    """Return every main Kotlin file's stem and text."""
    texts = {
        p.stem: p.read_text(encoding="utf-8") for p in sorted(_SOURCES.rglob("*.kt"))
    }
    if len(texts) <= 1:
        message = f"found {len(texts)} Kotlin files under {_SOURCES}, so checked none"
        raise AssertionError(message)
    return texts


class KotlinDirectionContractTest(unittest.TestCase):
    """One import direction between packages, no file cycle but the allowed ones."""

    def test_the_checks_refuse_seeded_breaks(self) -> None:
        """Seeded: a cycle, a stale entry, an upward name, Android in core."""
        allowed = sorted(next(iter(ALLOWED)))
        ring = {a: {b} for a, b in zip(allowed, allowed[1:] + allowed[:1], strict=True)}
        if not cycle_problems({**ring, "A": {"B"}, "B": {"A"}}) or not cycle_problems(
            {},
        ):
            message = "the cycle check passed a new cycle or a gone allowed one"
            raise AssertionError(message)
        if cycle_problems(ring):
            message = "the cycle check refused the allowed cycle"
            raise AssertionError(message)
        seeded = {
            "Up": f"package {_BASE}.core.model\n\nimport {_BASE}.render.Painter\n",
            "Droid": f"package {_BASE}.core.geometry\n\nimport android.graphics.Rect\n",
            "Stray": f"package {_BASE}.misc\n",
            "UpInFull": (
                f"package {_BASE}.core.model\n\nval p = {_BASE}.render.Painter()\n"
            ),
            "DroidInFull": (
                f"package {_BASE}.core.geometry\n\nval r = android.graphics.Rect()\n"
            ),
        }
        for name, text in seeded.items():
            if not direction_problems({name: text}):
                message = f"the direction check passed seeded file {name}"
                raise AssertionError(message)
        quiet = (
            f"package {_BASE}.core.model\n\n// See android.graphics.Rect.\n"
            'val action = "android.intent.action.VIEW"\n'
        )
        if direction_problems({"Quiet": quiet}):
            message = (
                "the direction check refused Android named in a comment and a string"
            )
            raise AssertionError(message)

    def test_the_main_sources_hold_no_other_cycle(self) -> None:
        """The live file graph's cycles are exactly the allowed ones."""
        problems = cycle_problems(reference_graph(_main_sources()))
        if problems:
            raise AssertionError("\n".join(problems))

    def test_the_packages_import_in_one_direction(self) -> None:
        """No import crosses packages against DIRECTION; core has no Android."""
        texts = _main_sources()
        if not any(
            _subpackage(m.group(1))
            for text in texts.values()
            if (m := _PACKAGE.search(text))
        ):
            message = (
                "no main file lies in a subpackage, so the direction checked nothing"
            )
            raise AssertionError(message)
        problems = direction_problems(texts)
        if problems:
            raise AssertionError("\n".join(problems))


if __name__ == "__main__":
    unittest.main()
