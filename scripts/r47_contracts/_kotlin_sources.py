"""Find the main Kotlin files that declare the types a contract reads."""

from __future__ import annotations

import re
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import KOTLIN_R47ZEN_ROOT

if TYPE_CHECKING:
    from pathlib import Path

_MODIFIERS: Final = (
    r"(?:(?:public|internal|private|data|sealed|enum|abstract|open|"
    r"annotation|value|inline|fun)\s+)*"
)


def kotlin_sources_declaring(
    *names: str,
    root: Path = KOTLIN_R47ZEN_ROOT,
) -> list[Path]:
    """Return the files under `root` that declare `names` at top level.

    Each name must be declared by exactly one file, at column zero, as a class,
    object, or interface: a contract names what it reads, not where it lives, so
    a moved file keeps its contract, and a duplicate or a missing declaration
    raises instead of letting a contract read the wrong file or none. Files come
    once each, in the order of the first name each declares.
    """
    sources = sorted(root.rglob("*.kt"))
    texts = {path: path.read_text(encoding="utf-8") for path in sources}
    found: list[Path] = []
    for name in names:
        pattern = re.compile(
            rf"^{_MODIFIERS}(?:class|object|interface)\s+{re.escape(name)}\b",
            re.MULTILINE,
        )
        declaring = [path for path in sources if pattern.search(texts[path])]
        if len(declaring) != 1:
            message = (
                f"{len(declaring)} Kotlin files under {root} declare {name} "
                f"at top level: {[str(path) for path in declaring]}"
            )
            raise LookupError(message)
        if declaring[0] not in found:
            found.append(declaring[0])
    return found
