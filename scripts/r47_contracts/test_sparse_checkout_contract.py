"""Hold each partial checkout to the files its job runs.

A job that checks out only some files, through `actions/checkout`'s
`sparse-checkout`, keeps the rest of the repository out of a job that handles
untrusted input or a secret. A listed script that calls a file the list leaves
out fails only when that job runs, and the release jobs run on dispatch alone,
so no push would show it. Every repository script a step of the job names, and
every file beside a listed script that the script names outside its comments,
must be listed, to a fixed point. A step names a script by running it, with
bash, sh, python3, or source, or as a command; prose in a heredoc does not
count. A Python script names a neighbor in a string or an import, not in a
docstring. A seeded tree whose script calls an unlisted neighbor fails first.
"""

from __future__ import annotations

import ast
import re
import tempfile
import unittest
from pathlib import Path
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT
from r47_contracts._workflows import jobs_of, read_workflow, workflow_files

if TYPE_CHECKING:
    from collections.abc import Iterator

_CHECKOUT: Final = "actions/checkout@"
_RUN: Final = re.compile(
    r"(?:\b(?:bash|sh|python3?|source)\s+(?:-\S+\s+)*|(?:^|\$\(|[;&|])[ \t]*)"
    r"\.?/?(scripts/[\w./-]+\.(?:sh|py))\b",
    re.MULTILINE,
)
_NEIGHBOR: Final = re.compile(r"\b[\w-]+\.(?:sh|py)\b")


def _steps(job: dict[str, object]) -> list[dict[str, object]]:
    """Return the job's steps that are mappings."""
    steps = job.get("steps")
    return (
        [step for step in steps if isinstance(step, dict)]
        if isinstance(steps, list)
        else []
    )


def sparse_jobs(workflow: dict[str, object]) -> Iterator[tuple[str, set[str], str]]:
    """Yield each job with a sparse checkout: its id, its list, and its run text."""
    for job_id, job in jobs_of(workflow).items():
        listed: set[str] = set()
        runs = []
        for step in _steps(job):
            uses, options = step.get("uses"), step.get("with")
            if (
                isinstance(uses, str)
                and uses.startswith(_CHECKOUT)
                and isinstance(options, dict)
            ):
                sparse = options.get("sparse-checkout")
                if isinstance(sparse, str):
                    listed.update(
                        line.strip() for line in sparse.splitlines() if line.strip()
                    )
            run = step.get("run")
            if isinstance(run, str):
                runs.append(run)
        if listed:
            yield job_id, listed, "\n".join(runs)


def _docstrings(tree: ast.Module) -> set[int]:
    """Return the ids of the module's, classes', and functions' docstring nodes."""
    found = set()
    for node in ast.walk(tree):
        body = getattr(node, "body", None)
        if isinstance(body, list) and body and isinstance(body[0], ast.Expr):
            found.add(id(body[0].value))
    return found


def _code(path: Path) -> str:
    """Return what in a script can name a file it runs.

    A shell script's lines but its comments; a Python script's string literals
    but its docstrings, and the modules it imports.
    """
    text = path.read_text(encoding="utf-8")
    if path.suffix != ".py":
        return "\n".join(
            line for line in text.splitlines() if not line.lstrip().startswith("#")
        )
    tree = ast.parse(text)
    skipped = _docstrings(tree)
    named = [
        node.value
        for node in ast.walk(tree)
        if isinstance(node, ast.Constant)
        and isinstance(node.value, str)
        and id(node) not in skipped
    ]
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            named += [f"{alias.name}.py" for alias in node.names]
        elif isinstance(node, ast.ImportFrom) and node.module:
            named.append(f"{node.module}.py")
    return "\n".join(named)


def missing_files(root: Path, listed: set[str], runs: str) -> list[str]:
    """Return each file the job runs, itself or through a listed file, unlisted."""
    needed = {path for path in _RUN.findall(runs) if (root / path).is_file()}
    pending = sorted(needed | {path for path in listed if (root / path).is_file()})
    seen: set[str] = set()
    while pending:
        current = pending.pop()
        if current in seen:
            continue
        seen.add(current)
        folder = Path(current).parent
        for name in set(_NEIGHBOR.findall(_code(root / current))):
            neighbor = (folder / name).as_posix()
            if neighbor != current and (root / neighbor).is_file():
                needed.add(neighbor)
                pending.append(neighbor)
    return sorted(needed - listed)


class SparseCheckoutContractTest(unittest.TestCase):
    """Every partial checkout lists what its job runs."""

    def test_a_seeded_script_calling_an_unlisted_neighbor_fails(self) -> None:
        """A listed script that runs a neighbor the list leaves out is caught."""
        with tempfile.TemporaryDirectory() as scratch:
            root = Path(scratch)
            (root / "scripts").mkdir()
            (root / "scripts" / "outer.sh").write_text(
                '# helper.py in a comment is not a call\npython3 "$DIR/inner.py"\n',
                encoding="utf-8",
            )
            (root / "scripts" / "inner.py").write_text(
                '"""Run by outer.sh; helper.py in a docstring is not a call."""\n'
                'TOOL = "deep.sh"\n',
                encoding="utf-8",
            )
            for name in ("helper.py", "deep.sh", "prose.sh"):
                (root / "scripts" / name).write_text("true\n", encoding="utf-8")
            runs = (
                "bash ./scripts/outer.sh\ncat <<EOF\nbuilt by ./scripts/prose.sh\nEOF"
            )
            found = missing_files(root, {"scripts/outer.sh"}, runs)
            listed = missing_files(
                root,
                {"scripts/outer.sh", "scripts/inner.py", "scripts/deep.sh"},
                runs,
            )
        if found != ["scripts/deep.sh", "scripts/inner.py"] or listed:
            message = f"the check read its seed wrong: {found}, then {listed}"
            raise AssertionError(message)

    def test_every_sparse_checkout_lists_what_its_job_runs(self) -> None:
        """No job runs a repository file its partial checkout leaves out."""
        problems = [
            f"{path.name} {job_id}: its sparse-checkout lacks {', '.join(missing)}"
            for path in workflow_files()
            for job_id, listed, runs in sparse_jobs(read_workflow(path))
            if (missing := missing_files(REPO_ROOT, listed, runs))
        ]
        checked = sum(
            1 for path in workflow_files() for _ in sparse_jobs(read_workflow(path))
        )
        if checked == 0:
            message = "found no sparse checkout; the contract reads the workflows wrong"
            raise AssertionError(message)
        if problems:
            raise AssertionError("\n".join(problems))


if __name__ == "__main__":
    unittest.main()
