"""Hold the SPDX inventory and dependabot.yml to their published JSON Schemas.

The inventory's fixture, cut from one the generator wrote, and dependabot.yml
must fit, and each seeded slip must be refused at its path: a misspelled key, a
word outside an enumeration, a flag given as text, a missing member. Dependabot
reads its file on GitHub alone, so a slip there would show as pull requests that
never come. Each copy of a schema must be the bytes its URL serves, by SHA-256,
and `data/schemas/` must hold no other file.

The fixture is a copy, so android-ci.yml's build job also runs the check on the
inventory inside the APK it built. The check runs packages from PyPI, so nothing
of it may come before the job uploaded what a later job signs.
"""

from __future__ import annotations

import copy
import hashlib
import json
from typing import TYPE_CHECKING, Final

import pytest
import yaml

from r47_contracts._repo_paths import DATA_ROOT, REPO_ROOT
from r47_contracts._workflows import WORKFLOWS, jobs_of, needs_of, read_workflow
from r47_contracts.published_schemas import SCHEMAS, SCHEMAS_ROOT, main, problems

if TYPE_CHECKING:
    from collections.abc import Callable
    from pathlib import Path

_FIXTURE: Final = DATA_ROOT / "spdx_inventory_fixture.json"
_DEPENDABOT: Final = REPO_ROOT / ".github" / "dependabot.yml"
_BUILD_JOB: Final = "android-build-test-package"
_SIGN_JOB: Final = "sign-dev-prerelease"

type Document = dict
type Seed = Callable[[Document], object]


def _spdx() -> Document:
    return json.loads(_FIXTURE.read_text(encoding="utf-8"))


def _dependabot() -> Document:
    return yaml.safe_load(_DEPENDABOT.read_text(encoding="utf-8"))


def _with(document: Document, member: str) -> Document:
    """Return the inventory's first package that has `member`."""
    return next(package for package in document["packages"] if package.get(member))


SPDX_SEEDS: Final[dict[str, tuple[Seed, str]]] = {
    "a misspelled key": (
        lambda d: d["packages"][0].update(licenseDeclare="MIT"),
        "packages[0].licenseDeclare",
    ),
    "a checksum algorithm": (
        lambda d: _with(d, "checksums")["checksums"][0].update(algorithm="SHA-256"),
        ".algorithm",
    ),
    "a reference category": (
        lambda d: _with(d, "externalRefs")["externalRefs"][0].update(
            referenceCategory="PURL",
        ),
        ".referenceCategory",
    ),
    "a relationship type": (
        lambda d: d["relationships"][0].update(relationshipType="CONTAIN"),
        "relationships[0].relationshipType",
    ),
    "a flag as text": (
        lambda d: d["packages"][0].update(filesAnalyzed="false"),
        "packages[0].filesAnalyzed",
    ),
    "no creation record": (lambda d: d.pop("creationInfo"), "creationInfo"),
}
DEPENDABOT_SEEDS: Final[dict[str, tuple[Seed, str]]] = {
    "a misspelled key": (
        lambda d: d["updates"][0].update(cooldwn={"default-days": 7}),
        "cooldwn",
    ),
    "an ecosystem": (
        lambda d: d["updates"][0].update({"package-ecosystem": "github-action"}),
        "package-ecosystem",
    ),
    "no version": (lambda d: d.pop("version"), "version"),
}


def test_each_copy_is_the_bytes_its_source_serves() -> None:
    """A copy edited here, or one no entry names, fails."""
    held = {
        path.name: hashlib.sha256(path.read_bytes()).hexdigest()
        for path in SCHEMAS_ROOT.iterdir()
    }
    assert held == {schema.file: schema.sha256 for schema in SCHEMAS.values()}


@pytest.mark.parametrize(
    ("kind", "document"),
    [("spdx", _spdx()), ("dependabot", _dependabot())],
    ids=["spdx", "dependabot"],
)
def test_what_the_repo_writes_fits_its_schema(kind: str, document: Document) -> None:
    """The inventory's fixture and dependabot.yml have no problem."""
    assert not problems(kind, document)


@pytest.mark.parametrize(
    ("kind", "document", "seed", "path"),
    [
        pytest.param(kind, document, seed, path, id=f"{kind}: {name}")
        for kind, document, seeds in (
            ("spdx", _spdx(), SPDX_SEEDS),
            ("dependabot", _dependabot(), DEPENDABOT_SEEDS),
        )
        for name, (seed, path) in seeds.items()
    ],
)
def test_a_seeded_slip_is_refused(
    kind: str,
    document: Document,
    seed: Seed,
    path: str,
) -> None:
    """Each slip is refused, and a problem names where it is."""
    seeded = copy.deepcopy(document)
    seed(seeded)
    found = problems(kind, seeded)
    assert any(path in problem for problem in found), found


def test_the_command_fails_a_document_outside_its_schema(tmp_path: Path) -> None:
    """The build job reads the exit status: 0, 1 for a problem, 2 for its usage."""
    broken = _spdx()
    del broken["creationInfo"]
    seeded = tmp_path / "THIRD-PARTY.spdx.json"
    seeded.write_text(json.dumps(broken), encoding="utf-8")
    command = "published_schemas"
    assert main([command, "spdx", str(_FIXTURE)]) == 0
    assert main([command, "spdx", str(seeded)]) == 1
    assert main([command, "sbom", str(_FIXTURE)]) == 2  # noqa: PLR2004


def _steps(job: dict[str, object]) -> list[str]:
    """Return what each step of a job uses or runs, in order."""
    steps = job["steps"]
    assert isinstance(steps, list)
    return [
        f"{step.get('uses', '')} {step.get('run', '')} {step.get('with', '')}"
        for step in steps
    ]


def test_the_build_job_checks_the_apk_it_uploaded() -> None:
    """The check reads the uploaded APK, after the uploads, and signing waits on it."""
    jobs = jobs_of(read_workflow(WORKFLOWS / "android-ci.yml"))
    steps = _steps(jobs[_BUILD_JOB])
    uploads = [
        index
        for index, step in enumerate(steps)
        if "actions/upload-artifact@" in step and "ci-artifacts/dev-" in step
    ]
    packages = [
        index
        for index, step in enumerate(steps)
        if "astral-sh/setup-uv@" in step or "uv run" in step
    ]
    checks = [
        step
        for step in steps
        if "ci-artifacts/dev-unsigned/app-release-unsigned.apk" in step
        and "r47_contracts.published_schemas spdx" in step
    ]
    assert len(checks) == 1
    assert uploads
    assert packages
    assert max(uploads) < min(packages)
    assert _BUILD_JOB in needs_of(jobs[_SIGN_JOB])
