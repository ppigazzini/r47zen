"""Hold the contracts' Kotlin lookup to declarations, not file paths.

A contract that reads Kotlin names the top-level type it reads, and
`kotlin_sources_declaring` finds the file that declares it, wherever it sits
under the source root. A behavior-preserving move of a file, into a package or
under another name, then keeps every contract green. A name declared at top
level in two files fails, since a contract could read the wrong one; a name
declared in none fails, since a contract would read nothing.

On synthetic source trees, it returns the files once each, in the order of their names,
and refuses a nested or a longer name too.
"""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from r47_contracts._kotlin_sources import kotlin_sources_declaring


def _tree(test: unittest.TestCase, files: dict[str, str]) -> Path:
    """Write `files` under a fresh directory that `test` removes, and return it."""
    scratch = tempfile.TemporaryDirectory()
    test.addCleanup(scratch.cleanup)
    root = Path(scratch.name)
    for relative, text in files.items():
        path = root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
    return root


class KotlinSourcesContractTest(unittest.TestCase):
    """The lookup finds a declaration by name, exactly once."""

    def test_a_declaration_is_found_in_a_package_directory(self) -> None:
        """A file moved into a package keeps its contract."""
        root = _tree(
            self,
            {"core/geometry/Shapes.kt": "internal object R47Geometry {\n}\n"},
        )
        found = kotlin_sources_declaring("R47Geometry", root=root)
        if found != [root / "core/geometry/Shapes.kt"]:
            message = f"expected the package file, found {found}"
            raise AssertionError(message)

    def test_files_come_once_each_in_the_order_of_their_names(self) -> None:
        """Names in one file return that file once, ahead of a later file."""
        root = _tree(
            self,
            {
                "A.kt": "object First {\n}\nprivate object Second {\n}\n",
                "B.kt": "internal data class Third(val x: Int)\n",
            },
        )
        found = kotlin_sources_declaring("Third", "First", "Second", root=root)
        if found != [root / "B.kt", root / "A.kt"]:
            message = f"expected B.kt then A.kt once each, found {found}"
            raise AssertionError(message)

    def test_a_name_declared_twice_fails(self) -> None:
        """Two top-level declarations of one name leave the contract ambiguous."""
        root = _tree(
            self,
            {
                "A.kt": "object Twice {\n}\n",
                "pkg/B.kt": "internal class Twice\n",
            },
        )
        try:
            found = kotlin_sources_declaring("Twice", root=root)
        except LookupError:
            return
        message = f"a name declared twice resolved to {found}"
        raise AssertionError(message)

    def test_a_name_declared_nowhere_fails(self) -> None:
        """A contract must not read nothing and pass."""
        root = _tree(self, {"A.kt": "object Present {\n}\n"})
        try:
            found = kotlin_sources_declaring("Absent", root=root)
        except LookupError:
            return
        message = f"a name declared nowhere resolved to {found}"
        raise AssertionError(message)

    def test_a_nested_or_prefixed_name_is_not_a_declaration(self) -> None:
        """Only a top-level declaration of exactly that name counts."""
        root = _tree(
            self,
            {
                "A.kt": "object Outer {\n    object Inner {\n    }\n}\n",
                "B.kt": "object InnerPolicy {\n}\n",
            },
        )
        try:
            found = kotlin_sources_declaring("Inner", root=root)
        except LookupError:
            return
        message = f"a nested name resolved to {found}"
        raise AssertionError(message)


if __name__ == "__main__":
    unittest.main()
