"""Hold the emulator the instrumented tests run on to the platform the app targets.

`R47_DEFAULT_ANDROID_TEST_API_LEVEL` names the system image (`37.0`), and
`R47_DEFAULT_ANDROID_TARGET_SDK` the platform the app targets. A device test below
the target runs the app under compatibility behavior it does not ship with, so the
image's major must reach the target.

The app also installs from `R47_DEFAULT_ANDROID_MIN_SDK`, so android-ci
keeps a second row that runs the same instrumented set on an image at that level,
under its own AVD name. It runs, with the 16 KB page-size smoke, on every run that
publishes a -dev release, the only proof a release accepts for its commit pair,
and on a dispatch that asks.

Every emulator boots the hardware profile `R47_DEFAULT_ANDROID_TEST_AVD_PROFILE`
names, and every AVD cache key names it too: a cache hit skips the step that
creates the snapshot, so a profile spelled apart from the key would keep booting
the cached device.

That row, the 16 KB smoke, and the dev publish all run on `upstream-release-gate`'s
`publishes` output, so every published pair has run both rows.
"""

from __future__ import annotations

import re
import unittest
from typing import Final

from r47_contracts._repo_paths import REPO_ROOT
from r47_contracts._workflows import jobs_of, read_workflow, workflow_files

_DEFAULTS: Final = REPO_ROOT / "android" / "r47-defaults.properties"
_ANDROID_CI: Final = REPO_ROOT / ".github" / "workflows" / "android-ci.yml"
_MIN_SDK_STEP: Final = "      - name: Run the device tests at minSdk on emulator"
_MIN_SDK_DECISION: Final = "      - name: Decide whether this run tests minSdk"
_SIXTEEN_KB_STEP: Final = "      - name: Run the 16 KB page-size smoke on emulator"
_PUBLISHES: Final = "needs.upstream-release-gate.outputs.publishes"
_LEVEL: Final = re.compile(r"^(\d+)(?:\.\d+)?$")
_EMULATOR: Final = "reactivecircus/android-emulator-runner@"
_PROFILE_READ: Final = "${{ steps.defaults.outputs.android_test_avd_profile }}"
_AVD_KEY: Final = "-android-avd-"


def _property(text: str, name: str) -> str:
    """Return the value of `name=` in properties text."""
    match = re.search(rf"^{name}=(.*)$", text, re.MULTILINE)
    if match is None:
        message = f"{name} not found"
        raise AssertionError(message)
    return match.group(1).strip()


def reaches_target(test_level: str, target_sdk: str) -> bool:
    """Return whether an image level such as `37.0` reaches an integer target SDK."""
    match = _LEVEL.match(test_level)
    if match is None:
        message = f"not an API level: {test_level!r}"
        raise AssertionError(message)
    return int(match.group(1)) >= int(target_sdk)


def avd_profile_problems(
    jobs: dict[str, dict[str, object]],
) -> tuple[list[str], int, int]:
    """Return the emulator steps and AVD cache keys that do not read the profile key.

    Also returns how many emulator steps and AVD cache keys were read, so a caller
    can tell a clean tree from one the check found nothing in.
    """
    problems: list[str] = []
    emulators = keys = 0
    for name, job in jobs.items():
        steps = job.get("steps")
        for step in steps if isinstance(steps, list) else []:
            if not isinstance(step, dict):
                continue
            uses = str(step.get("uses", ""))
            given = step.get("with")
            given = given if isinstance(given, dict) else {}
            label = f"{name}: {step.get('name', uses)}"
            if uses.lower().startswith(_EMULATOR):
                emulators += 1
                profile = given.get("profile")
                if profile != _PROFILE_READ:
                    problems.append(f"{label} boots the profile {profile!r}")
            key = str(given.get("key", ""))
            if uses.startswith("actions/cache") and _AVD_KEY in key:
                keys += 1
                if _PROFILE_READ not in key:
                    problems.append(f"{label} keys the AVD without its profile")
    return problems, emulators, keys


class DeviceTestApiContractTest(unittest.TestCase):
    """The emulator's major API level reaches the target SDK."""

    def test_the_check_refuses_a_level_below_the_target(self) -> None:
        """Seeded: 36 under a target of 37 fails, 37.0 and 37.1 pass."""
        if reaches_target("36", "37") or not reaches_target("37.0", "37"):
            message = "reaches_target misjudged a seeded level"
            raise AssertionError(message)
        if not reaches_target("37.1", "37"):
            message = "reaches_target refused a minor of the target"
            raise AssertionError(message)

    def test_the_emulator_reaches_the_target_sdk(self) -> None:
        """The pinned image's major is at least the target SDK."""
        text = _DEFAULTS.read_text(encoding="utf-8")
        level = _property(text, "R47_DEFAULT_ANDROID_TEST_API_LEVEL")
        target = _property(text, "R47_DEFAULT_ANDROID_TARGET_SDK")
        if not reaches_target(level, target):
            message = f"the emulator runs API {level}, below the target SDK {target}"
            raise AssertionError(message)

    def test_every_emulator_and_avd_key_reads_one_profile(self) -> None:
        """Each emulator step and AVD cache key reads the defaults' profile."""
        runner = "ReactiveCircus/android-emulator-runner@a421e43"
        seeds = {
            "a literal profile": {"uses": runner, "with": {"profile": "pixel_7"}},
            "no profile": {"uses": runner, "with": {}},
            "a key without it": {
                "uses": "actions/cache/restore@55cc834",
                "with": {"key": "Linux-android-avd-37.0-default-x86_64-pixel_7-v3"},
            },
        }
        for seed, step in seeds.items():
            if not avd_profile_problems({"seed": {"steps": [step]}})[0]:
                message = f"the profile check passed {seed}"
                raise AssertionError(message)
        jobs = {
            f"{path.name}:{name}": job
            for path in workflow_files()
            for name, job in jobs_of(read_workflow(path)).items()
        }
        problems, emulators, keys = avd_profile_problems(jobs)
        if not emulators or not keys:
            message = (
                f"read {emulators} emulator steps and {keys} AVD cache keys; "
                "the check is stale"
            )
            raise AssertionError(message)
        if problems:
            raise AssertionError("\n".join(problems))

    def test_a_row_runs_the_device_tests_at_min_sdk(self) -> None:
        """android-ci runs the instrumented set on a minSdk image, gated and named."""
        text = _ANDROID_CI.read_text(encoding="utf-8")
        if _MIN_SDK_STEP not in text:
            message = "android-ci has no device-test row at minSdk"
            raise AssertionError(message)
        step = text.split(_MIN_SDK_STEP, 1)[1].split("\n      - name:", 1)[0]
        for needed in (
            "if: steps.min-sdk.outputs.run == 'true'",
            "api-level: ${{ steps.defaults.outputs.android_min_sdk }}",
            "avd-name: test-min-sdk",
            "run_connected_android_tests.sh",
        ):
            if needed not in step:
                message = f"the minSdk row lacks {needed!r}"
                raise AssertionError(message)

    def test_every_publishing_run_runs_the_min_sdk_and_16_kb_rows(self) -> None:
        """The rows run on each run whose pair a release can ship."""
        text = _ANDROID_CI.read_text(encoding="utf-8")
        for name, step in (
            ("the minSdk decision", _MIN_SDK_DECISION),
            ("the 16 KB smoke", _SIXTEEN_KB_STEP),
        ):
            if step not in text:
                message = f"android-ci has no step for {name}"
                raise AssertionError(message)
            body = text.split(step, 1)[1].split("\n      - name:", 1)[0]
            if _PUBLISHES not in body:
                message = f"{name} does not read {_PUBLISHES}"
                raise AssertionError(message)
        publish = text.split("\n  publish-main-snapshot:\n", 1)[1]
        publish = publish.split("\n    needs:", 1)[0]
        if f"if: {_PUBLISHES} == 'true'" not in publish:
            message = f"publish-main-snapshot does not run on {_PUBLISHES}"
            raise AssertionError(message)


if __name__ == "__main__":
    unittest.main()
