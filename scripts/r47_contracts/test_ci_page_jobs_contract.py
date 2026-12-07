"""Hold the CI page's job tables and graphs to the jobs the workflows define.

The CI page gives each workflow a section headed by its file name,
``### `name.yml` ``, and in it one table whose first column names a job. Each table
names exactly the jobs of its workflow, both ways, and every workflow has a section.
Each mermaid graph on the page draws one workflow's needs: every job of the workflow
it draws is a node, every node whose label reads as a job name is one, and a path
joins two jobs exactly when one needs the other, directly or through others. A node
whose label is not a job name, such as the trigger or the release a job publishes,
is drawn for the reader and checked for nothing. Seeded copies of the page prove
each refusal first.
"""

from __future__ import annotations

import itertools
import re
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT
from r47_contracts._workflows import jobs_of, needs_of, read_workflow, workflow_files

if TYPE_CHECKING:
    from collections.abc import Iterable

PAGE: Final = REPO_ROOT / "android" / "docs" / "dev" / "ci-and-release-workflow.md"

_SECTION: Final = re.compile(r"^#{2,4} `([A-Za-z0-9_.-]+\.yml)`$")
_HEADING: Final = re.compile(r"^#{1,6} ")
_ROW_JOB: Final = re.compile(r"^\| `([A-Za-z0-9_-]+)` \|")
_NODE: Final = re.compile(r"([A-Za-z0-9_]+)\[([^\]<]*)")
_EDGE: Final = re.compile(r"\s*-->(?:\|[^|]*\|)?\s*")
_JOB_LABEL: Final = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")

Needs = dict[str, dict[str, list[str]]]


def workflow_needs() -> Needs:
    """Return each workflow file's jobs, each with the jobs it needs."""
    return {
        path.name: {
            name: needs_of(job) for name, job in jobs_of(read_workflow(path)).items()
        }
        for path in workflow_files()
    }


def table_jobs(lines: list[str]) -> dict[str, list[str]]:
    """Return the jobs each workflow section's table names, in order."""
    tables: dict[str, list[str]] = {}
    current: str | None = None
    for line in lines:
        section = _SECTION.match(line)
        if section:
            current = section.group(1)
            tables.setdefault(current, [])
        elif _HEADING.match(line):
            current = None
        elif current is not None:
            row = _ROW_JOB.match(line)
            if row:
                tables[current].append(row.group(1))
    return tables


def table_problems(lines: list[str], needs: Needs) -> list[str]:
    """Name each workflow or job the page's tables leave out or invent."""
    tables = table_jobs(lines)
    problems = [f"no section for {name}" for name in sorted(set(needs) - set(tables))]
    problems += [
        f"a section for {name}, which no workflow is"
        for name in sorted(set(tables) - set(needs))
    ]
    for name in sorted(set(needs) & set(tables)):
        named = tables[name]
        problems += [
            f"{name}: no row for job {job}" for job in needs[name] if job not in named
        ]
        problems += [
            f"{name}: a row for {job}, which it does not define"
            for job in named
            if job not in needs[name]
        ]
        problems += [
            f"{name}: two rows for {job}"
            for job in sorted({j for j in named if named.count(j) > 1})
        ]
    return problems


def mermaid_graphs(lines: list[str]) -> list[list[str]]:
    """Return the lines of each mermaid block on the page."""
    graphs: list[list[str]] = []
    block: list[str] | None = None
    for line in lines:
        if line.strip() == "```mermaid":
            block = []
        elif block is not None and line.strip() == "```":
            graphs.append(block)
            block = None
        elif block is not None:
            block.append(line)
    return graphs


def parse_graph(block: Iterable[str]) -> tuple[dict[str, str], set[tuple[str, str]]]:
    """Return a graph's node labels by id and its edges between ids."""
    labels: dict[str, str] = {}
    edges: set[tuple[str, str]] = set()
    for line in block:
        for node, label in _NODE.findall(line):
            labels[node] = label.strip()
        ends = [
            re.sub(r"\[.*$", "", part).strip() for part in _EDGE.split(line.strip())
        ]
        if len(ends) > 1:
            edges.update(itertools.pairwise(ends))
    return labels, edges


def _reach(edges: set[tuple[str, str]]) -> set[tuple[str, str]]:
    """Return every pair a path joins, the transitive closure of the edges."""
    closure = set(edges)
    while True:
        more = {(a, d) for a, b in closure for c, d in closure if b == c} - closure
        if not more:
            return closure
        closure |= more


def graph_problems(block: list[str], needs: Needs) -> list[str]:
    """Name each way a graph departs from the needs of the workflow it draws."""
    labels, edges = parse_graph(block)
    drawn = {node: label for node, label in labels.items() if _JOB_LABEL.match(label)}
    if not drawn:
        return ["a graph that draws no job"]
    name = max(needs, key=lambda n: len(set(drawn.values()) & set(needs[n])))
    jobs = needs[name]
    problems = [
        f"{name} graph: node {label}, which is no job of it"
        for label in sorted(set(drawn.values()) - set(jobs))
    ]
    problems += [
        f"{name} graph: no node for job {job}"
        for job in jobs
        if job not in drawn.values()
    ]
    by_label = {label: node for node, label in drawn.items()}
    reached = {
        (labels[a], labels[b]) for a, b in _reach(edges) if a in drawn and b in drawn
    }
    needed = _reach({(need, job) for job, wants in jobs.items() for need in wants})
    problems += [
        f"{name} graph: no path from {a} to {b}, which needs it"
        for a, b in sorted(needed - reached)
        if a in by_label and b in by_label
    ]
    problems += [
        f"{name} graph: a path from {a} to {b}, which does not need it"
        for a, b in sorted(reached - needed)
    ]
    return problems


def page_problems(text: str, needs: Needs) -> list[str]:
    """Every problem with the page's tables and graphs."""
    lines = text.split("\n")
    problems = table_problems(lines, needs)
    graphs = mermaid_graphs(lines)
    if not graphs:
        problems.append("no mermaid graph on the page")
    for block in graphs:
        problems += graph_problems(block, needs)
    return problems


def test_page_matches_the_workflows() -> None:
    """The tracked page names every job once, and draws the needs as they are."""
    assert page_problems(PAGE.read_text(encoding="utf-8"), workflow_needs()) == []


_SEED_NEEDS: Final[Needs] = {
    "a.yml": {"first": [], "second": ["first"], "third": ["second"]},
    "b.yml": {"only": []},
}
_SEED_PAGE: Final = """# Seed

```mermaid
flowchart TD
  T[workflow trigger]
  F[first<br/>a note]
  S[second]
  H[third]
  T --> F -->|label| S --> H
```

### `a.yml`

| job | what it does |
|---|---|
| `first` | one |
| `second` | two |
| `third` | three |

### `b.yml`

| job | what it does |
|---|---|
| `only` | one |
"""


def test_the_seed_page_passes() -> None:
    """The seed every refusal below edits is clean, so each edit alone fails."""
    assert page_problems(_SEED_PAGE, _SEED_NEEDS) == []


def test_each_seeded_drift_is_refused() -> None:
    """A row, a section, a node, or an edge out of step with the needs fails."""
    seeds = {
        "a job with no row": ("| `third` | three |\n", ""),
        "a row for no job": (
            "| `only` | one |\n",
            "| `only` | one |\n| `ghost` | two |\n",
        ),
        "a row twice": ("| `only` | one |\n", "| `only` | one |\n| `only` | again |\n"),
        "a workflow with no section": ("### `b.yml`", "### Other"),
        "a section for no workflow": ("### `b.yml`", "### `c.yml`"),
        "a missing edge": ("S --> H", "S"),
        "a path no need explains": ("S --> H", "H --> S"),
        "a node for no job": ("  H[third]", "  H[third]\n  G[ghost]"),
        "a job with no node": ("  H[third]\n", ""),
    }
    for what, (old, new) in seeds.items():
        assert _SEED_PAGE.count(old) == 1, what
        assert page_problems(_SEED_PAGE.replace(old, new), _SEED_NEEDS), what
