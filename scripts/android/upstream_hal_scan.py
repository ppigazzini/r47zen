# A script run_upstream_hal_contract.sh runs, not a package module.
# ruff: noqa: INP001
"""Read the C sources run_upstream_hal_contract.sh holds the Android HAL to.

sleepers ROOT
    Print "file function" for each function under ROOT, outside a DMCP-only
    block, that sleeps: one that calls sys_sleep, or a function of its own file
    that does, to a fixed point.

hash ROOT
    For each "path name" line on stdin, print "path name hash" for the file
    under ROOT. The name * stands for the whole file; a function that upstream
    defines more than once hashes all its definitions; a name that is no longer
    there hashes as "missing". Comments and spacing are left out.

core-calls GLUE CORE
    Print each function the core under CORE defines that the glue file GLUE
    calls.
"""

from __future__ import annotations

import argparse
import hashlib
import re
import sys
from pathlib import Path
from typing import Final

_HEAD: Final = re.compile(r"\s*(?:static\s+)?[\w*]+\s+[*]*(\w+)\s*\(.*\)\s*\{")
_CALL: Final = re.compile(r"\b(\w+)\s*\(")
_LITERAL: Final = r"\"(?:\\.|[^\"\\\n])*\"|'(?:\\.|[^'\\\n])*'"
_COMMENT_OR_LITERAL: Final = re.compile(_LITERAL + r"|/\*.*?\*/|//[^\n]*", re.DOTALL)
_BRACE_OR_LITERAL: Final = re.compile(_LITERAL + r"|[{}]")
_STRIP: Final = re.compile(r"/\*.*?\*/|//[^\n]*|" + _LITERAL, re.DOTALL)
_KEYWORDS: Final = {
    "if",
    "for",
    "while",
    "switch",
    "return",
    "sizeof",
    "defined",
    "__typeof__",
}
_INDENT: Final = " " * 4


def _calls_by_function(path: Path) -> dict[str, set[str]]:
    """Return what each function of a file calls, DMCP-only blocks left out."""
    depth_dmcp: list[bool] = []
    function = "?"
    calls: dict[str, set[str]] = {}
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        stripped = line.strip()
        if stripped.startswith("#if"):
            depth_dmcp.append("defined(DMCP_BUILD)" in stripped and "!" not in stripped)
        elif stripped.startswith("#else") and depth_dmcp:
            depth_dmcp[-1] = False
        elif stripped.startswith("#endif") and depth_dmcp:
            depth_dmcp.pop()
        match = _HEAD.match(line)
        if match and not line.startswith(_INDENT):
            function = match.group(1)
            calls.setdefault(function, set())
            continue
        if stripped.startswith("//") or any(depth_dmcp):
            continue
        calls.setdefault(function, set()).update(_CALL.findall(stripped))
    return calls


def sleepers(root: Path) -> list[str]:
    """Return "file function" for each function under root that sleeps."""
    callers: set[str] = set()
    for path in sorted(root.rglob("*.c")):
        calls = _calls_by_function(path)
        sleeping = {name for name, called in calls.items() if "sys_sleep" in called}
        grown = True
        while grown:
            grown = False
            for name, called in calls.items():
                if name not in sleeping and called & sleeping:
                    sleeping.add(name)
                    grown = True
        callers.update(f"{path.name} {name}" for name in sleeping)
    return sorted(callers)


def _without_comments(text: str) -> str:
    """Return the text with each comment a space and each literal kept."""
    return _COMMENT_OR_LITERAL.sub(
        lambda m: " " if m.group(0)[0] == "/" else m.group(0),
        text,
    )


def _body_from(text: str, start: int, at: int) -> str:
    """Return the text from start through the brace that closes the one before at.

    Braces in a literal do not count. A branch of #if can leave them unbalanced,
    and then the text runs to the end of the file, which still changes when the
    code does.
    """
    depth = 1
    for token in _BRACE_OR_LITERAL.finditer(text, at):
        depth += {"{": 1, "}": -1}.get(token.group(0), 0)
        if depth == 0:
            return text[start : token.end()]
    return text[start:]


def _definitions(text: str, name: str) -> list[str]:
    """Return each definition of a function, head and body."""
    head = re.compile(
        r"^[ \t]*[\w \t*]*\b" + re.escape(name) + r"\s*\([^;{}]*\)\s*\{",
        re.MULTILINE,
    )
    found = [
        _body_from(text, match.start(), match.end()) for match in head.finditer(text)
    ]
    if found:
        return found
    # Heads that #if branches choose between, over one body: from the first head
    # through the body after them.
    bare = re.compile(
        r"^[ \t]*[\w \t*]*\b" + re.escape(name) + r"\s*\([^;{}]*\)[ \t]*$",
        re.MULTILINE,
    )
    first = bare.search(text)
    if first is None:
        return []
    brace = text.find("{", first.end())
    return [] if brace < 0 else [_body_from(text, first.start(), brace + 1)]


def text_hash(root: Path, relative: str, name: str) -> str:
    """Return the hash of a file, or of a function's definitions, in it."""
    path = root / relative
    if not path.is_file():
        return "missing"
    text = _without_comments(path.read_text(encoding="utf-8", errors="replace"))
    parts = [text] if name == "*" else _definitions(text, name)
    if not parts:
        return "missing"
    normalized = "".join(" ".join(parts).split())
    return hashlib.sha256(normalized.encode()).hexdigest()[:16]


def core_calls(glue_path: Path, core_root: Path) -> list[str]:
    """Return each function the core defines that the glue file calls."""
    glue = _STRIP.sub(" ", glue_path.read_text(encoding="utf-8"))
    own = set(re.findall(r"^[\w \t*]*\b(\w+)\s*\([^;{}]*\)\s*\{", glue, re.MULTILINE))
    called = set(re.findall(r"\b([A-Za-z_]\w*)\s*\(", glue)) - own - _KEYWORDS
    core = "".join(
        _STRIP.sub(" ", path.read_text(encoding="utf-8", errors="replace")) + "\n"
        for path in sorted(core_root.rglob("*.c"))
    )
    return [
        name
        for name in sorted(called)
        if re.search(
            r"^[ \t]*[\w \t*]*\b" + re.escape(name) + r"\s*\([^;{}]*\)\s*(\{|$)",
            core,
            re.MULTILINE,
        )
    ]


def main(argv: list[str] | None = None) -> int:
    """Run the subcommand the arguments name."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("sleepers", help="list the functions that sleep").add_argument(
        "root",
        type=Path,
    )
    commands.add_parser(
        "hash",
        help="hash the listed files and functions",
    ).add_argument(
        "root",
        type=Path,
    )
    calls = commands.add_parser(
        "core-calls",
        help="list the core functions the glue calls",
    )
    calls.add_argument("glue", type=Path)
    calls.add_argument("core", type=Path)
    args = parser.parse_args(argv)
    if args.command == "sleepers":
        lines = sleepers(args.root)
    elif args.command == "hash":
        lines = []
        for line in sys.stdin.read().splitlines():
            relative, name = line.split()
            lines.append(f"{relative} {name} {text_hash(args.root, relative, name)}")
    else:
        lines = core_calls(args.glue, args.core)
    for line in lines:
        sys.stdout.write(f"{line}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
