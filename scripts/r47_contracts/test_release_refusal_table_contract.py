"""Hold the release page's refusal table to the messages the release scripts print.

A release operator searches the release page's "When the workflow refuses" table for
the line the run printed, so a script that rewords a refusal leaves its row
unfindable. Each code span with a blank in a row's first cell quotes a message.
Split at its `<...>` placeholders, its `...` elisions, and its numbers, which a
script prints from a variable, every piece of at least six characters must appear in
a tracked script or workflow under `scripts/` or `.github/`. A contract or a test
does not count: it prints a message with the values filled in, so it would vouch for
a row the real script no longer prints. A span with no blank, such as a job name, is
a name, not a message. Seeded tables prove each refusal first.
"""

from __future__ import annotations

import re
import shutil
import subprocess
from typing import Final

from r47_contracts._repo_paths import REPO_ROOT

PAGE: Final = REPO_ROOT / "android" / "docs" / "dev" / "cutting-a-release.md"
SECTION: Final = "## When the workflow refuses"
MIN_PIECE: Final = 6

_SPAN: Final = re.compile(r"`([^`]+)`")
_SPLIT: Final = re.compile(r"<[^>]+>|\.\.\.|(?<!\w)\d+(?!\w)")
_NOT_A_SOURCE: Final = re.compile(
    r"(^|/)(run_[^/]*_contract\.sh|test_[^/]*)$|^scripts/r47_contracts/"
)


def source_texts() -> str:
    """Return the text of every tracked script and workflow that can print a refusal."""
    git = shutil.which("git")
    if git is None:
        message = "git is not on PATH, so the tracked scripts cannot be listed"
        raise AssertionError(message)
    # Fixed arguments: the pathspecs are literals.
    listed = subprocess.run(  # noqa: S603
        [git, "-C", str(REPO_ROOT), "ls-files", "scripts", ".github"],
        capture_output=True,
        check=True,
        text=True,
    ).stdout.split()
    texts = []
    for path in listed:
        if _NOT_A_SOURCE.search(path) or not path.endswith((".sh", ".py", ".yml")):
            continue
        texts.append((REPO_ROOT / path).read_text(encoding="utf-8"))
    return "\n".join(texts)


def table_rows(page: str) -> list[str]:
    """Return the body rows of the section's table."""
    _, _, rest = page.partition(SECTION + "\n")
    section = rest.split("\n## ", 1)[0]
    rows = [line for line in section.split("\n") if line.startswith("| ")]
    return [row for row in rows[1:] if not row.startswith("|---")]


def row_problems(rows: list[str], sources: str) -> list[str]:
    """Name each quoted piece of a refusal that no script prints."""
    if not rows:
        return [f"no table under {SECTION!r}"]
    problems = []
    for row in rows:
        first = row[2:].split(" | ", 1)[0]
        for span in _SPAN.findall(first):
            if " " not in span:
                continue
            pieces = [piece.strip() for piece in _SPLIT.split(span)]
            problems += [
                f"no script prints {piece!r}, from {span!r}"
                for piece in pieces
                if len(piece) >= MIN_PIECE and piece not in sources
            ]
    return problems


def test_each_quoted_refusal_is_printed() -> None:
    """Every message the tracked table quotes is one a release script prints."""
    rows = table_rows(PAGE.read_text(encoding="utf-8"))
    assert row_problems(rows, source_texts()) == []


_SEED_SOURCES: Final = 'fail "Release tag ${tag} already exists; refusing it."\n'
_SEED_PAGE: Final = """# Seed

## When the workflow refuses

| message | what it means | do this |
|---|---|---|
| `Release tag <tag> already exists; ...` | released | bump |
| `upload-to-play` fails | Play | rerun |

## Next
"""


def test_the_seed_table_passes() -> None:
    """The seed each refusal below edits is clean, so each edit alone fails."""
    assert row_problems(table_rows(_SEED_PAGE), _SEED_SOURCES) == []


def test_each_seeded_drift_is_refused() -> None:
    """A reworded message, a value where a placeholder belongs, or no table fails."""
    seeds = {
        "a reworded message": ("already exists;", "is taken;"),
        "a value in place of a placeholder": ("<tag>", "r47zen-v1.2.3"),
        "a section renamed, so no table is read": ("refuses\n", "stops\n"),
    }
    for what, (old, new) in seeds.items():
        assert _SEED_PAGE.count(old) == 1, what
        rows = table_rows(_SEED_PAGE.replace(old, new))
        assert row_problems(rows, _SEED_SOURCES), what
