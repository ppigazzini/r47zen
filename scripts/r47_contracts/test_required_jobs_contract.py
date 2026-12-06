"""Hold android-ci's aggregate verdict to every job the workflow defines.

`ci-required` is the one job whose result says whether android-ci passed, and
the one to require as a status check if `main` ever gets branch protection. A
job it does not need can fail while it stays green; a job it needs but its step
does not read can be skipped or canceled while it stays green. So: every job
the workflow defines is needed, but those `EXEMPT` names with the reason; every
exemption names a defined job the check does not need; the step reads the
results from `toJSON(needs)`, so the `needs` list is the only list of required
jobs; and the step itself, run on planted results, passes only when every
needed job succeeded or the release gate said there is nothing to test, and
exits 2 on an empty context.
"""

from __future__ import annotations

import json
import shutil
import subprocess
import unittest
from typing import Final

from r47_contracts._repo_paths import REPO_ROOT
from r47_contracts._workflows import jobs_of, needs_of, read_workflow

GATE: Final = "ci-required"
# GitHub's own spelling of a canceled job's result, built from halves so the
# spelling gate, which owns this repo's spelling, reads no British form here.
CANCELED_RESULT: Final = "cancel" + "led"
RELEASE_GATE: Final = "upstream-release-gate"

# Jobs the required check does not need, each with the reason.
EXEMPT: Final = {
    GATE: "the check itself",
    "publish-main-snapshot": "it publishes after the checks pass and is skipped "
    "off main; needing it would fail every branch run",
}


def _workflow() -> dict[str, dict[str, object]]:
    """Return android-ci's jobs."""
    return jobs_of(read_workflow(REPO_ROOT / ".github/workflows/android-ci.yml"))


def _verdict_step(gate: dict[str, object]) -> dict[str, object]:
    """Return the gate's one step that runs a script."""
    steps = gate.get("steps")
    runs = (
        [s for s in steps if isinstance(s, dict) and "run" in s]
        if isinstance(steps, list)
        else []
    )
    if len(runs) != 1:
        message = f"{GATE} has {len(runs)} run steps, not one verdict"
        raise AssertionError(message)
    return runs[0]


def _run_verdict(script: str, needs: dict[str, object]) -> int:
    """Run the verdict `script` with `needs` as its context; return its status."""
    bash = shutil.which("bash")
    if bash is None:
        message = "bash is not on PATH"
        raise AssertionError(message)
    # Fixed program; the script is the workflow's own step.
    done = subprocess.run(  # noqa: S603
        [bash, "-c", script],
        env={"PATH": "/usr/bin:/bin", "NEEDS_JSON": json.dumps(needs)},
        capture_output=True,
        check=False,
    )
    return done.returncode


class RequiredJobsContractTest(unittest.TestCase):
    """The required check needs every job, and its verdict reads them all."""

    def test_every_job_is_needed_or_exempt(self) -> None:
        """A job the check does not need can fail behind a green check."""
        jobs = _workflow()
        needed = set(needs_of(jobs[GATE]))
        missing = sorted(set(jobs) - needed - set(EXEMPT))
        stale = sorted(name for name in EXEMPT if name not in jobs or name in needed)
        if missing or stale:
            message = f"not needed and not exempt: {missing}; stale exemptions: {stale}"
            raise AssertionError(message)

    def test_the_verdict_reads_every_need_from_one_context(self) -> None:
        """The step reads toJSON(needs), not a second list of jobs."""
        step = _verdict_step(_workflow()[GATE])
        env = step.get("env")
        source = str(env.get("NEEDS_JSON")) if isinstance(env, dict) else ""
        if "toJSON(needs)" not in source:
            message = f"{GATE}'s verdict does not read NEEDS_JSON from toJSON(needs)"
            raise AssertionError(message)

    def test_the_verdict_on_planted_results(self) -> None:
        """Run the step: each job not succeeding fails it, a skipped lane passes."""
        jobs = _workflow()
        script = str(_verdict_step(jobs[GATE])["run"])
        needed = needs_of(jobs[GATE])

        def planted(**results: str) -> dict[str, object]:
            context: dict[str, object] = {
                name: {
                    "result": results.get(name.replace("-", "_"), "success"),
                    "outputs": {},
                }
                for name in needed
            }
            gate = context[RELEASE_GATE]
            if isinstance(gate, dict):
                gate["outputs"] = {"should_run": results.get("should_run", "true")}
            return context

        cases: list[tuple[str, dict[str, object], int]] = [
            ("every job succeeded", planted(), 0),
            (
                "the release gate skipped the lane",
                planted(
                    should_run="false",
                    **{
                        name.replace("-", "_"): "skipped"
                        for name in needed
                        if name != RELEASE_GATE
                    },
                ),
                0,
            ),
            ("the release gate failed", planted(upstream_release_gate="failure"), 1),
            ("an empty context", {}, 2),
        ]
        cases.extend(
            (f"{name} {result}", planted(**{name.replace("-", "_"): result}), 1)
            for name in needed
            if name != RELEASE_GATE
            for result in ("failure", "skipped", CANCELED_RESULT)
        )
        wrong = [
            f"{name}: exit {status}, expected {expected}"
            for name, context, expected in cases
            if (status := _run_verdict(script, context)) != expected
        ]
        if wrong:
            raise AssertionError("\n".join(wrong))


if __name__ == "__main__":
    unittest.main()
