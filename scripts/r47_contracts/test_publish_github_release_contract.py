"""Publish a release as a draft, upload its files, and only then publish it.

publish_github_release.sh is the one way the dev and production lanes publish
a GitHub release, in the order GitHub gives for an immutable release: create
it as a draft, attach every file, then publish. Each case runs the script with
a stand-in gh that records every call and compares the calls, in order, with
what that case must make: a new release is created as a draft and published
last; an existing one takes the new title, notes, and target before its
files, and a draft's files, which no reader saw, are replaced, so a rerun of a
failed upload completes it; a failed upload publishes nothing; a missing file
or a usage error calls gh not at all. Then each lane must publish through it,
the dev lane a prerelease and the production lane a release that only a re-cut
clobbers.

A new production release is also marked latest.
"""

from __future__ import annotations

import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path
from typing import Final

from r47_contracts._repo_paths import REPO_ROOT
from r47_contracts._workflows import WORKFLOWS, jobs_of, read_workflow

SCRIPT: Final = REPO_ROOT / "scripts" / "android" / "publish_github_release.sh"
REPO: Final = "owner/r47zen"
TAG: Final = "r47zen-v1.2.3"
TITLE: Final = "R47 Zen 1.2.3"
SHA: Final = "0123456789abcdef0123456789abcdef01234567"

# The stand-in gh records each call's arguments, split by the unit separator,
# then fails `release view` unless GH_DRAFT is set, when it prints it as the
# release's isDraft, and fails `release upload` when GH_UPLOAD_FAILS is set.
STAND_IN: Final = """#!/bin/bash
(IFS=$'\\037'; printf '%s\\n' "$*") >>"$GH_LOG"
case "$1 $2" in
    "release view") [ -n "${GH_DRAFT-}" ] && echo "$GH_DRAFT" ;;
    "release upload") [ -z "${GH_UPLOAD_FAILS-}" ] ;;
esac
"""


class Run:
    """One run of the script in a scratch directory with the stand-in gh."""

    def __init__(self, work: Path) -> None:
        """Write the notes, two files to publish, and the stand-in gh."""
        self.work = work
        self.log = work / "gh.log"
        self.notes = work / "notes.md"
        self.notes.write_text("notes\n", encoding="utf-8")
        self.files = [work / "app.apk", work / "evidence.zip"]
        for path in self.files:
            path.write_bytes(b"PK")
        gh = work / "bin" / "gh"
        gh.parent.mkdir()
        gh.write_text(STAND_IN, encoding="utf-8")
        gh.chmod(gh.stat().st_mode | stat.S_IXUSR)

    def argv(
        self,
        kind: str,
        *extra: str,
        files: list[Path] | None = None,
    ) -> list[str]:
        """Return a full command line for a release of `kind`."""
        return [
            "--repo",
            REPO,
            "--tag",
            TAG,
            "--title",
            TITLE,
            "--target",
            SHA,
            "--notes-file",
            str(self.notes),
            f"--{kind}",
            *extra,
            "--",
            *(str(path) for path in (self.files if files is None else files)),
        ]

    def __call__(
        self,
        argv: list[str],
        **state: str,
    ) -> tuple[int, list[list[str]], str]:
        """Run the script; return its exit status, gh's calls, and its stderr."""
        self.log.write_text("", encoding="utf-8")
        env = {
            key: value
            for key, value in os.environ.items()
            if key not in {"GH_DRAFT", "GH_UPLOAD_FAILS"}
        }
        env |= {
            "PATH": f"{self.work / 'bin'}{os.pathsep}{env['PATH']}",
            "GH_LOG": str(self.log),
            **state,
        }
        done = subprocess.run(  # noqa: S603 - the repository's own script
            ["bash", str(SCRIPT), *argv],  # noqa: S607 - bash from PATH, as CI runs it
            capture_output=True,
            text=True,
            env=env,
            check=False,
            timeout=60,
        )
        lines = self.log.read_text(encoding="utf-8").splitlines()
        return done.returncode, [line.split("\x1f") for line in lines], done.stderr


def _view() -> list[str]:
    return [
        "release",
        "view",
        TAG,
        "--repo",
        REPO,
        "--json",
        "isDraft",
        "--jq",
        ".isDraft",
    ]


def _upload(run: Run, *extra: str) -> list[str]:
    return [
        "release",
        "upload",
        TAG,
        "--repo",
        REPO,
        *extra,
        "--",
        *(str(path) for path in run.files),
    ]


def _publish(*latest: str) -> list[str]:
    return ["release", "edit", TAG, "--repo", REPO, "--draft=false", *latest]


def _meta(run: Run) -> list[str]:
    return ["--title", TITLE, "--notes-file", str(run.notes)]


class PublishGithubReleaseContractTest(unittest.TestCase):
    """The script calls gh in GitHub's order, and the lanes call the script."""

    def setUp(self) -> None:
        """Give each test its own scratch directory."""
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.run_script = Run(Path(scratch.name))

    def check(
        self,
        name: str,
        result: tuple[int, list[list[str]], str],
        status: int,
        calls: list[list[str]],
    ) -> None:
        """Fail with the case's name unless it exited `status` after `calls`."""
        got_status, got_calls, stderr = result
        if got_status != status or got_calls != calls:
            message = (
                f"{name}: exit {got_status}, expected {status}\n"
                f"calls: {got_calls}\nexpected: {calls}\nstderr: {stderr}"
            )
            raise AssertionError(message)

    def test_a_new_release_is_a_draft_until_its_files_are_uploaded(self) -> None:
        """A new release is created as a draft, uploaded to, then published."""
        run = self.run_script
        create = ["release", "create", TAG, "--repo", REPO, "--draft", "--target", SHA]
        self.check(
            "new prerelease",
            run(run.argv("prerelease")),
            0,
            [
                _view(),
                [*create, *_meta(run), "--prerelease"],
                _upload(run),
                _publish("--latest=false"),
            ],
        )
        self.check(
            "new release",
            run(run.argv("release", "--clobber")),
            0,
            [
                _view(),
                [*create, *_meta(run), "--prerelease=false"],
                _upload(run, "--clobber"),
                _publish("--latest"),
            ],
        )

    def test_an_existing_release_takes_the_new_target_before_its_files(self) -> None:
        """An existing release is edited first; a draft's files are replaced."""
        run = self.run_script
        edit = ["release", "edit", TAG, "--repo", REPO, "--target", SHA]
        for name, draft, extra, clobbers in (
            ("published re-cut", "false", ["--clobber"], True),
            ("published, no clobber", "false", [], False),
            ("draft a failed run left", "true", [], True),
        ):
            self.check(
                name,
                run(run.argv("release", *extra), GH_DRAFT=draft),
                0,
                [
                    _view(),
                    [*edit, *_meta(run), "--prerelease=false"],
                    _upload(run, *(["--clobber"] if clobbers else [])),
                    _publish("--latest"),
                ],
            )

    def test_a_failed_upload_publishes_nothing(self) -> None:
        """When the upload fails the draft stays a draft, and the run fails."""
        run = self.run_script
        self.check(
            "failed upload",
            run(run.argv("release"), GH_UPLOAD_FAILS="1"),
            1,
            [
                _view(),
                [
                    "release",
                    "create",
                    TAG,
                    "--repo",
                    REPO,
                    "--draft",
                    "--target",
                    SHA,
                    *_meta(run),
                    "--prerelease=false",
                ],
                _upload(run),
            ],
        )

    def test_a_missing_file_or_a_usage_error_calls_no_gh(self) -> None:
        """A missing file exits 1, and a usage error 2, before gh is called."""
        run = self.run_script
        missing = run.work / "absent.apk"
        self.check(
            "missing file",
            run(run.argv("prerelease", files=[*run.files, missing])),
            1,
            [],
        )
        full = run.argv("release")
        kind = full.index("--release")
        for name, argv in (
            ("no kind", full[:kind] + full[kind + 1 :]),
            ("no file", full[: full.index("--") + 1]),
            ("no value", ["--repo"]),
            ("unknown flag", ["--draft", *full]),
            ("no tag", full[2:]),
        ):
            self.check(name, run(argv), 2, [])

    def test_each_lane_publishes_through_the_script(self) -> None:
        """The dev lane publishes a prerelease; production clobbers on a re-cut only."""
        problems = []
        for workflow, job_id, kind in (
            ("android-ci.yml", "publish-main-snapshot", "prerelease"),
            ("android-release.yml", "publish-production-release", "release"),
        ):
            steps = jobs_of(read_workflow(WORKFLOWS / workflow))[job_id].get("steps")
            publishing = [
                step
                for step in (steps if isinstance(steps, list) else [])
                if isinstance(step, dict)
                and "publish_github_release.sh" in str(step.get("run", ""))
            ]
            if len(publishing) != 1:
                problems.append(f"{job_id}: {len(publishing)} steps run the script")
                continue
            text = str(publishing[0]["run"])
            env = publishing[0].get("env")
            overwrite = env.get("ALLOW_OVERWRITE") if isinstance(env, dict) else None
            other = "release" if kind == "prerelease" else "prerelease"
            if f" --{kind} " not in text or f" --{other} " in text:
                problems.append(f"{job_id}: does not publish a {kind} alone")
            if kind == "prerelease" and " --clobber " not in text:
                problems.append(
                    f"{job_id}: a rebuild of the pair cannot replace its files",
                )
            if kind == "release" and (
                overwrite != "${{ inputs.allow_overwrite }}"
                or 'if [[ "$ALLOW_OVERWRITE" == true ]]; then\n  clobber=(--clobber)'
                not in text
                or text.count("--clobber") != 1
            ):
                problems.append(
                    f"{job_id}: clobbers other than on an allow_overwrite re-cut",
                )
        if problems:
            raise AssertionError("\n".join(problems))


if __name__ == "__main__":
    unittest.main()
