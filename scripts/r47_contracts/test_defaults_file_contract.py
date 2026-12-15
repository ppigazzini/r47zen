"""Hold android/r47-defaults.properties to what every reader reads alike.

Three kinds of reader parse the file: Gradle through java.util.Properties,
build_android.sh by sourcing it as shell, and the scripts line by line, most of
them through `r47_default`, a few with a `sed` or `grep` of their own.
They agree only on plain lines: Properties unescapes a backslash and keeps the
last of a repeated key, the shell runs `$(...)` and stops a value at a space,
and `r47_default` refuses a repeated key. So each line is a comment, a blank,
or `KEY=value` with a value of letters, digits, and `._:/@+,-`; each key is set
once; and the keys are held both ways to the code: a key no tracked script,
workflow, or Gradle file names is dead, and a key the code names that the file
lacks reads as nothing. CI reads the file through one projection:
`scripts/android/project_defaults.sh` prints every key as a step output, so
each workflow job's `defaults` step runs it and copies no key by hand, and
every `steps.defaults.outputs` read in a job names an output it prints. Each
rule first refuses a seeded case.
"""

from __future__ import annotations

import re
import shutil
import subprocess
import unittest
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT
from r47_contracts._workflows import jobs_of, read_workflow

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping

_DEFAULTS: Final = "android/r47-defaults.properties"
_LINE: Final = re.compile(r"(?:#.*|[A-Z][A-Z0-9_]*=[A-Za-z0-9._:/@+,-]+)?")
_KEY: Final = re.compile(r"^([A-Z][A-Z0-9_]*)=", re.MULTILINE)
_NAMED: Final = re.compile(r"\bR47_DEFAULT_[A-Z0-9_]*[A-Z0-9]\b")
_READ: Final = re.compile(r"steps\.defaults\.outputs\.([a-z0-9_]+)")
_PREFIX: Final = "R47_DEFAULT_"
_DERIVED: Final = frozenset({"xlsxio_prefix"})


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


def projected(keys: Iterable[str]) -> set[str]:
    """Return the output names the projection prints for `keys`."""
    return {key.removeprefix(_PREFIX).lower() for key in keys} | _DERIVED


def projection_problems(
    jobs: Mapping[str, Mapping[str, object]],
    outputs: set[str],
) -> list[str]:
    """Return each job whose defaults step or reads break the one projection."""
    problems = []
    for name, job in sorted(jobs.items()):
        steps = job.get("steps")
        steps = (
            [s for s in steps if isinstance(s, dict)] if isinstance(steps, list) else []
        )
        own = [s for s in steps if s.get("id") == "defaults"]
        reads = set(_READ.findall(str(job)))
        if reads and len(own) != 1:
            problems.append(
                f"{name} reads steps.defaults.outputs with {len(own)} defaults steps",
            )
            continue
        run = str(own[0].get("run", "")) if own else ""
        if own and "project_defaults.sh" not in run:
            problems.append(f"{name}'s defaults step does not run project_defaults.sh")
        if _NAMED.search(run):
            problems.append(f"{name}'s defaults step copies a key by hand")
        written = outputs | set(re.findall(r'echo "([a-z0-9_]+)=', run))
        problems.extend(
            f"{name} reads steps.defaults.outputs.{read}, which nothing writes"
            for read in sorted(reads - written)
        )
    return problems


def _workflow_jobs() -> dict[str, dict[str, object]]:
    """Return every job of every tracked workflow, keyed workflow:job."""
    return {
        f"{path.name}:{name}": job
        for path in sorted((REPO_ROOT / ".github" / "workflows").glob("*.yml"))
        for name, job in jobs_of(read_workflow(path)).items()
    }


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
    jobs = str(_workflow_jobs())
    # An output a defaults step writes itself, as jobs=$(nproc), is not a key.
    own = set(re.findall(r'echo "([a-z0-9_]+)=', jobs)) | _DERIVED
    reads = {_PREFIX + read.upper() for read in set(_READ.findall(jobs)) - own}
    return set(found.stdout.split()) | reads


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

    def test_ci_reads_the_defaults_through_one_projection(self) -> None:
        """Every defaults step runs the projection; every read names its output."""
        outputs = projected(["R47_DEFAULT_ANDROID_NDK_VERSION"])
        hand = {"id": "defaults", "run": 'echo "v=$R47_DEFAULT_ANDROID_NDK_VERSION"'}
        seeds = {
            "an old name": {
                "steps": [{"id": "defaults", "run": "project_defaults.sh"}],
                "env": "${{ steps.defaults.outputs.ndk_version }}",
            },
            "a hand copy": {"steps": [hand]},
            "no writer": {"env": "${{ steps.defaults.outputs.android_ndk_version }}"},
        }
        for seed, job in seeds.items():
            if not projection_problems({seed: job}, outputs):
                message = f"the projection check passed {seed}"
                raise AssertionError(message)
        keys = _KEY.findall((REPO_ROOT / _DEFAULTS).read_text(encoding="utf-8"))
        jobs = _workflow_jobs()
        if not any(_READ.search(str(job)) for job in jobs.values()):
            message = "no workflow reads steps.defaults.outputs, so checked none"
            raise AssertionError(message)
        _require(projection_problems(jobs, projected(keys)), "the workflows")


if __name__ == "__main__":
    unittest.main()
