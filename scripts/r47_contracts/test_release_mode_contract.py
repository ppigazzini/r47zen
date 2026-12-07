"""Hold android-release.yml's jobs to the mode its dispatch resolves.

`scripts/android/resolve_release_mode.sh` turns the ref, `dry_run`, and
`play_track` into one mode, and every later job's condition reads it from
`resolve-release-inputs`. This runs the script for each combination of the
three, then simulates the workflow as GitHub runs it: a job whose condition
names no status function runs only when every job before it, transitively,
succeeded; a job with `always()` runs when its condition holds. Each mode must
run exactly its jobs:

* dry-run builds, signs with the run's own key, and verifies; it neither signs
  with the release key, publishes, nor uploads to Play;
* github signs with the release key and publishes; it neither runs the dry-run
  signer nor uploads;
* play does what github does, then uploads;
* a refused combination runs nothing that needs the resolve job.

Seeded workflows prove the simulation fails a condition that lets the release
key into a dry run, uploads in github mode, or drops `always()`.

The script refuses a dry run with a track, and a real release off `main`.
"""

from __future__ import annotations

import copy
import shutil
import subprocess
import unittest
from typing import Final

from r47_contracts._expressions import evaluate
from r47_contracts._repo_paths import REPO_ROOT
from r47_contracts._workflows import jobs_of, needs_of, read_workflow

_SCRIPT: Final = REPO_ROOT / "scripts" / "android" / "resolve_release_mode.sh"
_RESOLVE: Final = "resolve-release-inputs"
_MAIN: Final = "refs/heads/main"
_BRANCH: Final = "refs/heads/feature"

# (ref, dry_run, play_track) -> the mode, or None where the script refuses.
STATES: Final = {
    (_MAIN, "false", "none"): "github",
    (_MAIN, "false", "production"): "play",
    (_MAIN, "true", "none"): "dry-run",
    (_BRANCH, "true", "none"): "dry-run",
    (_BRANCH, "false", "none"): None,
    (_BRANCH, "false", "production"): None,
    (_MAIN, "true", "production"): None,
}
# The jobs each mode must not run; every other job must run.
NOT_RUN: Final = {
    "dry-run": {
        "sign-production-release",
        "publish-production-release",
        "upload-to-play",
    },
    "github": {"sign-dry-run", "upload-to-play"},
    "play": {"sign-dry-run"},
}

type Jobs = dict[str, dict[str, object]]


def resolve_mode(ref: str, dry_run: str, track: str) -> str | None:
    """Run the mode script; return what it prints, or None when it refuses."""
    bash = shutil.which("bash")
    if bash is None:
        message = "bash is not on PATH"
        raise AssertionError(message)
    # Fixed program; the arguments come from the table above.
    done = subprocess.run(  # noqa: S603
        [bash, str(_SCRIPT), ref, dry_run, track],
        capture_output=True,
        check=False,
        text=True,
    )
    if done.returncode not in {0, 1}:
        message = f"resolve_release_mode.sh exited {done.returncode}: {done.stderr}"
        raise AssertionError(message)
    return done.stdout.strip() if done.returncode == 0 else None


def _ancestors(jobs: Jobs, name: str) -> set[str]:
    """Return every job `name` needs, transitively."""
    found: set[str] = set()
    pending = list(needs_of(jobs[name]))
    while pending:
        need = pending.pop()
        if need not in found:
            found.add(need)
            pending.extend(needs_of(jobs[need]))
    return found


def simulate(jobs: Jobs, ref: str, dry_run: str, track: str) -> set[str]:
    """Return the jobs that run for one dispatch."""
    mode = resolve_mode(ref, dry_run, track)
    results: dict[str, str] = {}
    outputs = {_RESOLVE: {"mode": mode or ""}}
    base = {
        "github": {"ref": ref},
        "inputs": {"dry_run": dry_run == "true", "play_track": track},
    }
    remaining = list(jobs)
    while remaining:
        ready = [n for n in remaining if all(d in results for d in needs_of(jobs[n]))]
        if not ready:
            message = f"the needs of {remaining} form a cycle"
            raise AssertionError(message)
        for name in ready:
            remaining.remove(name)
            if name == _RESOLVE:
                results[name] = "success" if mode else "failure"
                continue
            condition = str(jobs[name].get("if", "")).strip()
            needs = {
                need: {"result": results[need], "outputs": outputs.get(need, {})}
                for need in needs_of(jobs[name])
            }
            blocked = "always()" not in condition and any(
                results[a] != "success" for a in _ancestors(jobs, name)
            )
            held = not condition or evaluate(condition, {**base, "needs": needs})
            results[name] = "success" if held and not blocked else "skipped"
    return {name for name, result in results.items() if result == "success"}


def mode_problems(jobs: Jobs) -> list[str]:
    """Return each dispatch whose jobs differ from its mode's."""
    problems = []
    for (ref, dry_run, track), mode in STATES.items():
        ran = simulate(jobs, ref, dry_run, track)
        if mode is None:
            want = {
                name
                for name in jobs
                if not ({_RESOLVE} & ({name} | _ancestors(jobs, name)))
            }
        else:
            want = set(jobs) - NOT_RUN[mode]
        if ran != want:
            verdict = mode or "refused"
            state = f"ref {ref}, dry_run {dry_run}, play_track {track} ({verdict})"
            problems.append(
                f"{state}: runs {sorted(ran - want)} that it must not, "
                f"skips {sorted(want - ran)} that it must run",
            )
    return problems


def _release_jobs() -> Jobs:
    """Return android-release.yml's jobs."""
    return jobs_of(
        read_workflow(REPO_ROOT / ".github" / "workflows" / "android-release.yml"),
    )


class ReleaseModeContractTest(unittest.TestCase):
    """Each dispatch runs exactly the jobs of the mode it resolves to."""

    def test_the_script_resolves_every_combination(self) -> None:
        """The script prints the table's mode and refuses the rest."""
        wrong = [
            f"{state}: printed {got!r}, want {mode!r}"
            for state, mode in STATES.items()
            if (got := resolve_mode(*state)) != mode
        ]
        if wrong:
            raise AssertionError("\n".join(wrong))

    def test_the_simulation_fails_a_wrong_condition(self) -> None:
        """Seeded conditions each produce a problem."""
        jobs = _release_jobs()
        seeds: dict[str, tuple[str, str]] = {
            "the release key in a dry run": ("sign-production-release", ""),
            "an upload in github mode": (
                "upload-to-play",
                "always() && needs.resolve-release-inputs.outputs.mode != 'dry-run'",
            ),
            "a publish without always()": (
                "publish-production-release",
                "needs.resolve-release-inputs.outputs.mode != 'dry-run'",
            ),
        }
        for seed, (job, condition) in seeds.items():
            seeded = copy.deepcopy(jobs)
            seeded[job]["if"] = condition
            if not mode_problems(seeded):
                message = f"the simulation passed {seed}"
                raise AssertionError(message)

    def test_each_mode_runs_exactly_its_jobs(self) -> None:
        """The tracked workflow runs each mode's jobs and no other."""
        jobs = _release_jobs()
        missing = sorted({j for js in NOT_RUN.values() for j in js} - set(jobs))
        if missing:
            message = f"the mode table names jobs the workflow lacks: {missing}"
            raise AssertionError(message)
        problems = mode_problems(jobs)
        if problems:
            raise AssertionError("\n".join(problems))


if __name__ == "__main__":
    unittest.main()
