"""Hold every tracked shell script to a lane, and every lane's script to the tree.

A script no lane runs is a gate nobody runs: it can rot red and every lane stays
green. A lane runs a script when its name appears, outside a comment, in a
workflow, a composite action, `.pre-commit-config.yaml`, or a script a lane
already runs, which is how a step, a hook, `run_workflow_contracts.sh`'s lists,
and one script calling another all name the scripts they run. Every tracked
`*.sh` is reached that way or named in `EXCUSED` with its reason; an excuse for a
reached script is stale and fails; every `scripts/**/*.sh` a lane names exists;
and every `STAGED_TREE_CONTRACTS` member, which `run_workflow_contracts.sh`
leaves to linux-ci, is a step of `linux-ci.yml`. The Python suite's own lane is
held the same way: every `test_*.py` beside this file is in
`run_contract_suite.sh`'s `TEST_MODULES`, and every module listed is on disk.
"""

from __future__ import annotations

import re
import shutil
import subprocess
import unittest
from pathlib import Path
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping

# Scripts no lane runs, each with the reason.
EXCUSED: Final = {
    "scripts/workload-regressions/make_state_fixture.sh": (
        "a maintainer tool: it writes a state fixture from a past release, which "
        "is committed, and the harness lanes test the fixture"
    ),
}

_WORKFLOWS: Final = REPO_ROOT / ".github" / "workflows"
_COMMENT: Final = re.compile(r"^\s*#")
_NAMED_SCRIPT: Final = re.compile(r"\bscripts/[\w./-]+\.sh\b")


def live_text(text: str) -> str:
    """Return `text` without its whole-line comments."""
    return "\n".join(line for line in text.splitlines() if not _COMMENT.match(line))


def reached(roots: Iterable[str], scripts: Mapping[str, str]) -> set[str]:
    """Return the scripts the `roots` texts run, directly or through each other.

    `scripts` maps each script's path to its text. A script is reached when its
    file name appears, outside a comment, in a root or in a reached script.
    """
    names = {path: Path(path).name for path in scripts}
    found: set[str] = set()
    frontier = [live_text(text) for text in roots]
    while frontier:
        text = frontier.pop()
        for path, name in names.items():
            if path in found:
                continue
            if re.search(rf"(?<![\w.-]){re.escape(name)}(?![\w-])", text):
                found.add(path)
                frontier.append(live_text(scripts[path]))
    return found


def listing_problems(listed: Iterable[str], on_disk: Iterable[str]) -> list[str]:
    """Return one line per test module listed but absent, or present but unlisted."""
    listed_set, disk_set = set(listed), set(on_disk)
    return [
        *(
            f"{name} is in TEST_MODULES but not on disk"
            for name in sorted(listed_set - disk_set)
        ),
        *(
            f"{name} is on disk but not in TEST_MODULES"
            for name in sorted(disk_set - listed_set)
        ),
    ]


def _tracked_scripts() -> dict[str, str]:
    """Return every tracked `*.sh` path with its text."""
    git = shutil.which("git")
    if git is None:
        message = "git is not on PATH, so the tracked scripts cannot be listed"
        raise AssertionError(message)
    # Fixed arguments: the pathspec is a literal.
    listed = subprocess.run(  # noqa: S603
        [git, "-C", str(REPO_ROOT), "ls-files", "*.sh"],
        capture_output=True,
        check=True,
        text=True,
    ).stdout.split()
    return {path: (REPO_ROOT / path).read_text(encoding="utf-8") for path in listed}


def _root_texts() -> list[str]:
    """Return the text of every file a lane starts from."""
    roots = [
        *sorted(_WORKFLOWS.glob("*.yml")),
        *sorted((REPO_ROOT / ".github" / "actions").glob("*/action.yml")),
        REPO_ROOT / ".pre-commit-config.yaml",
    ]
    return [path.read_text(encoding="utf-8") for path in roots]


class LaneCoverageContractTest(unittest.TestCase):
    """Every script runs somewhere, and every script a lane names exists."""

    def test_every_tracked_script_runs_in_a_lane_or_is_excused(self) -> None:
        """No tracked script is left for nobody to run."""
        scripts = _tracked_scripts()
        if not scripts:
            message = "git lists no tracked script, so nothing was checked"
            raise AssertionError(message)
        orphans = sorted(set(scripts) - reached(_root_texts(), scripts) - set(EXCUSED))
        if orphans:
            message = f"no lane runs, and EXCUSED does not name: {orphans}"
            raise AssertionError(message)

    def test_every_excuse_names_a_tracked_script_no_lane_runs(self) -> None:
        """An excuse for a missing or a reached script is stale."""
        scripts = _tracked_scripts()
        runs = reached(_root_texts(), scripts)
        stale = sorted(path for path in EXCUSED if path not in scripts or path in runs)
        if stale:
            message = (
                f"EXCUSED names scripts that are gone or that a lane runs: {stale}"
            )
            raise AssertionError(message)

    def test_every_script_a_lane_names_exists(self) -> None:
        """A step or hook naming a script that is not there runs nothing."""
        named = {
            match.group(0)
            for text in _root_texts()
            for match in _NAMED_SCRIPT.finditer(live_text(text))
        }
        if not named:
            message = "the lanes name no script under scripts/, so nothing was checked"
            raise AssertionError(message)
        missing = sorted(path for path in named if not (REPO_ROOT / path).is_file())
        if missing:
            message = f"lanes name scripts that do not exist: {missing}"
            raise AssertionError(message)

    def test_every_staged_tree_contract_is_a_linux_ci_step(self) -> None:
        """The contracts the host runner leaves to linux-ci run there."""
        runner = (REPO_ROOT / "scripts/android/run_workflow_contracts.sh").read_text(
            encoding="utf-8",
        )
        block = re.search(
            r"^STAGED_TREE_CONTRACTS=\(\n(.*?)^\)",
            runner,
            re.MULTILINE | re.DOTALL,
        )
        if block is None:
            message = "run_workflow_contracts.sh has no STAGED_TREE_CONTRACTS list"
            raise AssertionError(message)
        staged = block.group(1).split()
        linux_ci = live_text((_WORKFLOWS / "linux-ci.yml").read_text(encoding="utf-8"))
        absent = [name for name in staged if name not in linux_ci]
        if not staged or absent:
            message = f"linux-ci.yml runs none of, or misses, {absent or staged}"
            raise AssertionError(message)

    def test_every_python_test_module_is_in_the_runner_list(self) -> None:
        """A test module the runner does not list never runs."""
        runner = (REPO_ROOT / "scripts/r47_contracts/run_contract_suite.sh").read_text(
            encoding="utf-8",
        )
        block = re.search(
            r"^TEST_MODULES=\(\n(.*?)^\)",
            runner,
            re.MULTILINE | re.DOTALL,
        )
        listed = block.group(1).split() if block is not None else []
        on_disk = [
            f"r47_contracts.{path.stem}"
            for path in (REPO_ROOT / "scripts/r47_contracts").glob("test_*.py")
        ]
        if not listed or not on_disk:
            message = "found no TEST_MODULES list or no test module, so checked none"
            raise AssertionError(message)
        problems = listing_problems(listed, on_disk)
        if problems:
            raise AssertionError("\n".join(problems))

    def test_the_listing_check_sees_both_directions(self) -> None:
        """Seeded: an unlisted module and a listed missing one are both reported."""
        problems = listing_problems(
            ["m.test_a", "m.test_gone"],
            ["m.test_a", "m.test_new"],
        )
        expected = [
            "m.test_gone is in TEST_MODULES but not on disk",
            "m.test_new is on disk but not in TEST_MODULES",
        ]
        if problems != expected:
            message = f"expected {expected}, got {problems}"
            raise AssertionError(message)

    def test_the_walk_reaches_through_scripts_and_not_through_comments(self) -> None:
        """Seeded: a chain is reached, a comment and an orphan are not."""
        scripts = {
            "scripts/a.sh": 'bash "$DIR/b.sh"\n',
            "scripts/b.sh": "echo b\n",
            "scripts/c.sh": "echo c\n",
            "scripts/d.sh": "echo d\n",
        }
        roots = ["run: bash scripts/a.sh\n# bash scripts/c.sh\n"]
        found = reached(roots, scripts)
        if found != {"scripts/a.sh", "scripts/b.sh"}:
            message = f"expected a.sh and b.sh only, reached {sorted(found)}"
            raise AssertionError(message)


if __name__ == "__main__":
    unittest.main()
