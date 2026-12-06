"""Read the GitHub Actions workflows as the runner loads them."""

from __future__ import annotations

import re
from typing import TYPE_CHECKING, Final

import yaml

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Iterator
    from pathlib import Path

WORKFLOWS: Final = REPO_ROOT / ".github" / "workflows"

# A job reading another's result or output, in the dot form or the index form a
# name with a hyphen also allows.
_NEEDS_READ: Final = re.compile(
    r"needs(?:\.([A-Za-z0-9_-]+)|\[\s*'([A-Za-z0-9_-]+)'\s*\])"
    r"\.(?:result|outputs\.([A-Za-z0-9_]+))",
)


def workflow_files() -> list[Path]:
    """Return every workflow file the repository tracks."""
    return sorted(WORKFLOWS.glob("*.yml"))


def read_workflow(path: Path) -> dict[str, object]:
    """Load one workflow file as the runner reads it.

    YAML 1.1 reads the `on` key as the boolean true; it is restored to `on`,
    so a contract reads the triggers by the name the file spells.
    """
    loaded = yaml.safe_load(path.read_text(encoding="utf-8"))
    if not isinstance(loaded, dict):
        message = f"{path} is not a mapping"
        raise TypeError(message)
    workflow: dict[str, object] = {str(key): value for key, value in loaded.items()}
    if True in loaded:
        workflow["on"] = loaded[True]
        workflow.pop("True", None)
    return workflow


def jobs_of(workflow: dict[str, object]) -> dict[str, dict[str, object]]:
    """Return the workflow's jobs by id."""
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict):
        return {}
    return {str(key): value for key, value in jobs.items() if isinstance(value, dict)}


def needs_of(job: dict[str, object]) -> list[str]:
    """Return the ids of the jobs `job` needs, in either spelling."""
    needs = job.get("needs")
    if isinstance(needs, str):
        return [needs]
    if isinstance(needs, list):
        return [str(need) for need in needs]
    return []


def outputs_of(job: dict[str, object]) -> set[str]:
    """Return the outputs `job` declares, or its local reusable workflow's."""
    called = job.get("uses")
    if isinstance(called, str) and called.startswith("./"):
        callee = read_workflow(REPO_ROOT / called.removeprefix("./"))
        trigger = callee.get("on")
        call = trigger.get("workflow_call") if isinstance(trigger, dict) else None
        declared = call.get("outputs") if isinstance(call, dict) else None
    else:
        declared = job.get("outputs")
    return {str(name) for name in declared} if isinstance(declared, dict) else set()


def _strings(value: object) -> Iterator[str]:
    """Yield every string under `value`, keys included."""
    if isinstance(value, str):
        yield value
    elif isinstance(value, dict):
        for key, item in value.items():
            yield str(key)
            yield from _strings(item)
    elif isinstance(value, list):
        for item in value:
            yield from _strings(item)


def needs_reads(job: dict[str, object]) -> list[tuple[str, str | None]]:
    """Return each `(job, output)` that `job` reads from `needs`.

    The output is None for a read of the result.
    """
    texts = _strings({key: item for key, item in job.items() if key != "needs"})
    return [
        (match.group(1) or match.group(2), match.group(3))
        for text in texts
        for match in _NEEDS_READ.finditer(text)
    ]


def model_problems(
    workflow: dict[str, object],
    path: Path | None = None,
) -> list[str]:
    """Return one line per need or read the workflow's jobs cannot satisfy.

    A job may need only jobs the workflow defines, may read the result or an
    output only of a job it needs, and may read only an output that job
    declares. `path` names the file in each line.
    """
    jobs = jobs_of(workflow)
    where = f"{path.name}: " if path is not None else ""
    problems: list[str] = []
    for job_id, job in jobs.items():
        needs = needs_of(job)
        problems.extend(
            f"{where}{job_id} needs {need}, which the workflow does not define"
            for need in needs
            if need not in jobs
        )
        for read, output in needs_reads(job):
            if read not in needs:
                problems.append(
                    f"{where}{job_id} reads needs.{read}, which it does not need",
                )
            elif read in jobs and output and output not in outputs_of(jobs[read]):
                problems.append(
                    f"{where}{job_id} reads needs.{read}.outputs.{output}, "
                    f"which {read} does not declare",
                )
    return sorted(set(problems))
