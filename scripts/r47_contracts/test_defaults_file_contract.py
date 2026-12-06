"""Hold android/r47-defaults.properties to what every reader reads alike.

Three kinds of reader parse the file: Gradle through java.util.Properties,
build_android.sh by sourcing it as shell, and the scripts through `r47_default`.
They agree only on plain lines: Properties unescapes a backslash and keeps the
last of a repeated key, the shell runs `$(...)` and stops a value at a space,
and `r47_default` refuses a repeated key. So each line is a comment, a blank,
or `KEY=value` with a value of letters, digits, and `._:/@+,-`; each key is set
once; and the keys are held both ways to the code: a key no tracked script,
workflow, or Gradle file names is dead, and a key the code names that the file
lacks reads as nothing. Each rule first refuses a seeded case.
"""

from __future__ import annotations

import re
import shutil
import subprocess
import unittest
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Iterable

_DEFAULTS: Final = "android/r47-defaults.properties"
_LINE: Final = re.compile(r"(?:#.*|[A-Z][A-Z0-9_]*=[A-Za-z0-9._:/@+,-]+)?")
_KEY: Final = re.compile(r"^([A-Z][A-Z0-9_]*)=", re.MULTILINE)
_NAMED: Final = re.compile(r"\bR47_DEFAULT_[A-Z0-9_]*[A-Z0-9]\b")


def grammar_problems(text: str) -> list[str]:
    """Return each line of a defaults `text` that a reader could read otherwise."""
    problems = [
        f"line {number}: {line!r} is not a comment, a blank, or KEY=plain-value"
        for number, line in enumerate(text.splitlines(), start=1)
        if not _LINE.fullmatch(line)
    ]
    keys = _KEY.findall(text)
    problems.extend(
        f"{key} is set {keys.count(key)} times"
        for key in sorted(set(keys))
        if keys.count(key) > 1
    )
    return problems


def naming_problems(defined: Iterable[str], named: Iterable[str]) -> list[str]:
    """Return the keys defined and never named, and named and never defined."""
    defined_set, named_set = set(defined), set(named)
    dead = [
        f"{key} is defined and named nowhere" for key in sorted(defined_set - named_set)
    ]
    missing = [
        f"{key} is named and not defined" for key in sorted(named_set - defined_set)
    ]
    return dead + missing


def _named_in_code() -> set[str]:
    """Return every R47_DEFAULT_ key tracked scripts, workflows, and Gradle name."""
    git = shutil.which("git")
    if git is None:
        message = "git is not on PATH, so the tracked files cannot be searched"
        raise AssertionError(message)
    pathspecs = ["scripts", ".github", "*.gradle", "*.gradle.kts", f":!{_DEFAULTS}"]
    # Fixed arguments: the pattern and pathspecs are literals. -I skips binaries.
    found = subprocess.run(  # noqa: S603
        [
            git,
            "-C",
            str(REPO_ROOT),
            "grep",
            "-I",
            "-ohP",
            _NAMED.pattern,
            "--",
            *pathspecs,
        ],
        capture_output=True,
        check=False,
        text=True,
    )
    if found.returncode not in {0, 1}:
        message = f"git grep failed: {found.stderr.strip()}"
        raise AssertionError(message)
    return set(found.stdout.split())


def _require(problems: list[str], what: str) -> None:
    """Fail with `problems` unless empty."""
    if problems:
        raise AssertionError(f"{what}:\n" + "\n".join(problems))


class DefaultsFileContractTest(unittest.TestCase):
    """The defaults file holds only lines every reader reads alike."""

    def test_the_grammar_refuses_what_readers_read_otherwise(self) -> None:
        """Seeded lines each fail; a comment, a blank, and a plain value pass."""
        for seed in ("A=$(id)", "A=a\\b", "A=two words", "A=", "a=lower", "A=1\nA=2"):
            if not grammar_problems(seed + "\n"):
                message = f"the grammar check passed {seed!r}"
                raise AssertionError(message)
        _require(grammar_problems("# note\n\nA=v1.2_x:/@+,-\n"), "a plain file")

    def test_the_file_meets_the_grammar(self) -> None:
        """Every line of the tracked defaults is one every reader reads alike."""
        text = (REPO_ROOT / _DEFAULTS).read_text(encoding="utf-8")
        if not _KEY.findall(text):
            message = f"{_DEFAULTS} defines no key, so checked none"
            raise AssertionError(message)
        _require(grammar_problems(text), _DEFAULTS)

    def test_the_keys_match_the_code_both_ways(self) -> None:
        """No key is dead, and no key the code names is missing."""
        if naming_problems(["A", "B"], ["A", "C"]) != [
            "B is defined and named nowhere",
            "C is named and not defined",
        ]:
            message = "the naming check misjudged a seeded pair"
            raise AssertionError(message)
        defined = _KEY.findall((REPO_ROOT / _DEFAULTS).read_text(encoding="utf-8"))
        _require(naming_problems(defined, _named_in_code()), _DEFAULTS)


if __name__ == "__main__":
    unittest.main()
