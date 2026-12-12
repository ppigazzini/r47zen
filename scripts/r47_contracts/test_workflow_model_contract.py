"""Hold the workflow model and the expression evaluator the CI contracts read.

A contract that greps a workflow's text answers a question about its spelling:
a rewrite with the same behavior fails it, and a wrong edit that keeps the
words passes it. The CI contracts read `_workflows.read_workflow` instead, the
workflow as the runner loads it, and `_expressions.evaluate`, an `if:` or
output expression as the runner evaluates it. This module proves both on the
tracked workflows and on seeded ones: every `needs` names a job the workflow
defines, every `needs.<job>.result` or `needs.<job>.outputs.<name>` a job reads
names a job it needs and an output that job declares, and an expression form
the evaluator does not read fails rather than reading as true.

Every tracked workflow must load with its triggers under `on`, and the check fails when
it reads no `needs` at all. The evaluator reads `&&`, `||`, `!`, `==`, and an unset
property as the runner does, and refuses a function it does not know.
"""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from r47_contracts._expressions import evaluate
from r47_contracts._workflows import (
    jobs_of,
    model_problems,
    needs_reads,
    read_workflow,
    workflow_files,
)


def _workflow(text: str) -> dict[str, object]:
    """Load `text` as a workflow file, from a directory removed once it is read."""
    with tempfile.TemporaryDirectory() as scratch:
        path = Path(scratch) / "seeded.yml"
        path.write_text(text, encoding="utf-8")
        return read_workflow(path)


_SOUND: str = """
name: Seeded
on:
  push:
jobs:
  gate:
    runs-on: ubuntu-26.04
    outputs:
      should_run: ${{ steps.decide.outputs.should_run }}
    steps:
      - id: decide
        run: echo "should_run=true" >> "$GITHUB_OUTPUT"
  build:
    needs: gate
    if: needs.gate.outputs.should_run == 'true'
    runs-on: ubuntu-26.04
    steps:
      - run: echo build
  required:
    needs: [gate, build]
    if: always()
    runs-on: ubuntu-26.04
    steps:
      - env:
          BUILD: ${{ needs.build.result }}
        run: test "$BUILD" = success
"""


class WorkflowModelContractTest(unittest.TestCase):
    """The model reads every workflow, and refuses what the runner would."""

    def test_every_tracked_workflow_loads_with_its_triggers(self) -> None:
        """Each workflow loads, and YAML's boolean `on` key is restored."""
        files = workflow_files()
        if not files:
            message = "found no workflow to read"
            raise AssertionError(message)
        for path in files:
            workflow = read_workflow(path)
            if "on" not in workflow or True in workflow:
                message = f"{path.name}: the triggers are not under 'on'"
                raise AssertionError(message)

    def test_every_tracked_workflow_wires_its_needs_and_outputs(self) -> None:
        """No job needs, or reads, a job or an output that does not exist."""
        reads = [
            read
            for path in workflow_files()
            for job in jobs_of(read_workflow(path)).values()
            for read in needs_reads(job)
        ]
        if not any(output for _, output in reads):
            message = f"read {len(reads)} needs reads and no output, so checked none"
            raise AssertionError(message)
        problems = [
            f"{path.name}: {problem}"
            for path in workflow_files()
            for problem in model_problems(read_workflow(path), path)
        ]
        if problems:
            message = "\n".join(problems)
            raise AssertionError(message)

    def test_the_seeded_workflow_is_sound(self) -> None:
        """The seed every refusal below starts from reads clean."""
        problems = model_problems(_workflow(_SOUND))
        if problems:
            message = f"the sound seed reads {problems}"
            raise AssertionError(message)

    def test_a_dangling_need_is_refused(self) -> None:
        """A job that needs an undefined job is a problem."""
        seeded = _SOUND.replace("needs: [gate, build]", "needs: [gate, build, sign]")
        if not any("sign" in p for p in model_problems(_workflow(seeded))):
            message = "a need of an undefined job passed"
            raise AssertionError(message)

    def test_an_undeclared_output_is_refused(self) -> None:
        """Reading an output the needed job never declares is a problem."""
        seeded = _SOUND.replace(
            "needs.gate.outputs.should_run",
            "needs.gate.outputs.publishes",
        )
        if not any("publishes" in p for p in model_problems(_workflow(seeded))):
            message = "a read of an undeclared output passed"
            raise AssertionError(message)

    def test_a_result_of_a_job_not_needed_is_refused(self) -> None:
        """A job reads only the results of the jobs it needs."""
        seeded = _SOUND.replace("needs: [gate, build]", "needs: [gate]")
        if not any("build" in p for p in model_problems(_workflow(seeded))):
            message = "a read of a job not needed passed"
            raise AssertionError(message)

    def test_the_evaluator_reads_the_operators_as_the_runner(self) -> None:
        """`&&`, `||`, `!`, `==`, and a property nothing set."""
        context = {"needs": {"gate": {"outputs": {"should_run": "true"}}}}
        cases = {
            "needs.gate.outputs.should_run == 'true'": True,
            "needs.gate.outputs.should_run != 'true'": False,
            "!(needs.gate.outputs.should_run == 'true')": False,
            "always() && needs.gate.outputs.missing == ''": True,
            "needs.gate.outputs.missing || 'fallback'": "fallback",
            "false && needs.undefined.result": False,
        }
        for expression, expected in cases.items():
            got = evaluate(expression, context)
            if got != expected:
                message = f"{expression!r}: expected {expected!r}, got {got!r}"
                raise AssertionError(message)

    def test_the_evaluator_refuses_a_form_it_does_not_read(self) -> None:
        """A function it does not know fails rather than reading as true."""
        try:
            got = evaluate("contains(github.ref, 'main')", {})
        except AssertionError:
            return
        message = f"an unread form evaluated to {got!r}"
        raise AssertionError(message)


if __name__ == "__main__":
    unittest.main()
