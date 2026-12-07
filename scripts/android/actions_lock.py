# A script check_actions_lock_identity.sh runs, not a package module.
# ruff: noqa: INP001
"""Read .github/workflows/actions.lock, the lockfile gh actions-lock writes.

moves OLD NEW MESSAGES
    Print each move of a locked action to another repository that no message
    names. check_actions_lock_identity.sh runs it on the OLD and NEW lockfiles
    and the commit MESSAGES that may name a move, and says why a move matters.
    Compared by name, a new repo_id is a move; compared by repo_id, a new
    owner_id is one. A line "Action-Identity-Moved: owner/repo" in MESSAGES
    names a move. An action the old lockfile did not have is new, not moved.

coverage ROOT LOCKFILE
    Print each way LOCKFILE fails to cover the remote actions the workflows
    under ROOT run, offline, as gh-actions-lock's --verify-local does without
    the extension: every remote `uses:` of a workflow, and of each local
    composite action it calls, directly or through another, has an entry under
    that workflow; every workflow is in the lockfile and the lockfile names no
    other. An entry names the repository, so owner/repo/path@sha counts as
    owner/repo@sha. run_actions_lock_coverage_contract.sh runs it.

Exit status: 0 read, whatever it printed; 1 a lockfile from which moves reads
no owner_id and repo_id, which would compare nothing and pass every move.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from typing import TYPE_CHECKING, Final

if TYPE_CHECKING:
    from collections.abc import Iterator

_ENTRY: Final = re.compile(r"^    '([^'@]+)@[^']+':$")
_FIELD: Final = re.compile(r"^        (owner_id|repo_id): (\d+)$")
_NAMED: Final = re.compile(r"(?m)^Action-Identity-Moved: (\S+)\s*$")
_WORKFLOW: Final = re.compile(r"^    '([^']+)':")
_WORKFLOW_REF: Final = re.compile(r"^        - '([^']+)'")
_USES: Final = re.compile(r"^\s*(?:-\s+)?uses:\s*([^\s#]+)")

type Identity = tuple[str, str, str]


def section_lines(text: str, section: str) -> Iterator[str]:
    """Yield the indented lines under a top-level key of the lockfile."""
    current = None
    for line in text.splitlines():
        if not line.startswith(" "):
            current = line.rstrip(":")
        elif current == section:
            yield line


def identities(path: Path) -> set[Identity]:
    """Return {(owner/repo, owner_id, repo_id)} from a lockfile's dependencies."""
    found: set[Identity] = set()
    name: str | None = None
    ids: dict[str, str] = {}
    for line in section_lines(path.read_text(encoding="utf-8"), "dependencies"):
        head = _ENTRY.match(line)
        if head:
            name, ids = "/".join(head.group(1).lower().split("/")[:2]), {}
            continue
        value = _FIELD.match(line)
        if value and name:
            ids[value.group(1)] = value.group(2)
            if len(ids) == 2:  # noqa: PLR2004 - owner_id and repo_id
                found.add((name, ids["owner_id"], ids["repo_id"]))
    return found


def moves(old: set[Identity], new: set[Identity]) -> dict[str, str]:
    """Return each moved repository and how it moved."""
    found: dict[str, str] = {}
    for name, owner, repo in new - old:
        was = {(o, r) for n, o, r in old if n == name}
        if was and (owner, repo) not in was:
            found[name] = f"{name}: repo_id {sorted(r for _, r in was)} -> {repo}"
        for n, o, _ in (i for i in old if i[2] == repo and i[1] != owner):
            found.setdefault(
                name,
                f"{name}: repo_id {repo} moved from owner_id {o} ({n}) to {owner}",
            )
    return found


def unnamed_moves(args: argparse.Namespace) -> int:
    """Compare OLD and NEW, print the unnamed moves, and return the status."""
    old, new = identities(args.old), identities(args.new)
    if not old or not new:
        sys.stderr.write(
            "read no owner_id and repo_id from a lockfile's dependencies\n",
        )
        return 1
    named = {
        match.group(1).lower()
        for match in _NAMED.finditer(args.messages.read_text(encoding="utf-8"))
    }
    found = moves(old, new)
    for name in sorted(set(found) - named):
        sys.stdout.write(f"{found[name]}\n")
    return 0


def locked_workflows(text: str) -> dict[str, set[str]]:
    """Return each workflow the lockfile lists and the refs it records for it."""
    locked: dict[str, set[str]] = {}
    current = None
    for line in section_lines(text, "workflows"):
        key = _WORKFLOW.match(line)
        if key:
            current = key.group(1)
            locked[current] = set()
            continue
        ref = _WORKFLOW_REF.match(line)
        if ref and current:
            locked[current].add(ref.group(1).lower())
    return locked


def remote_refs(root: Path, path: Path, seen: set[Path]) -> set[str]:
    """Return the owner/repo@sha refs a workflow or action runs, through ./ actions."""
    refs: set[str] = set()
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.lstrip().startswith("#"):
            continue
        match = _USES.match(line)
        if not match:
            continue
        ref = match.group(1).strip("'\"")
        if ref.startswith("./.github/actions/"):
            action = root / ref[2:] / "action.yml"
            if action not in seen:
                seen.add(action)
                refs |= remote_refs(root, action, seen)
        elif not ref.startswith(("./", "docker://")):
            name, _, sha = ref.partition("@")
            refs.add("/".join(name.split("/")[:2]).lower() + "@" + sha)
    return refs


def coverage(args: argparse.Namespace) -> int:
    """Print each gap between the lockfile and what the workflows run."""
    root: Path = args.root
    locked = locked_workflows(args.lockfile.read_text(encoding="utf-8"))
    workflows = {
        str(path.relative_to(root)): path
        for path in sorted((root / ".github" / "workflows").glob("*.yml"))
    }
    for name in sorted(set(locked) - set(workflows)):
        sys.stdout.write(f"{name} is in the lockfile but not on disk\n")
    for name, path in workflows.items():
        if name not in locked:
            sys.stdout.write(
                f"{name} is not in the lockfile: "
                "run gh actions-lock --ignore-local-actions\n",
            )
            continue
        for ref in sorted(remote_refs(root, path, set()) - locked[name]):
            sys.stdout.write(
                f"{name} runs {ref}, which the lockfile does not record for it\n",
            )
    return 0


def main(argv: list[str] | None = None) -> int:
    """Run the subcommand the arguments name and return its status."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    moved = commands.add_parser("moves", help="print the unnamed moves")
    moved.add_argument("old", type=Path, help="the lockfile before the change")
    moved.add_argument("new", type=Path, help="the lockfile after it")
    moved.add_argument("messages", type=Path, help="the messages that may name a move")
    moved.set_defaults(run=unnamed_moves)
    covered = commands.add_parser("coverage", help="print what the lockfile misses")
    covered.add_argument("root", type=Path, help="the repository root")
    covered.add_argument("lockfile", type=Path, help="the lockfile to check")
    covered.set_defaults(run=coverage)
    args = parser.parse_args(argv)
    return args.run(args)


if __name__ == "__main__":
    sys.exit(main())
