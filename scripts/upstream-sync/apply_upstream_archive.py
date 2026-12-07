# A script beside upstream.sh, not a package module.
# ruff: noqa: INP001
"""Write the tree of an upstream git archive into the working tree.

`upstream.sh sync` runs this on the archive of the commit it resolved. Every
path under a top-level name this repository owns is left out. The manifest the
sync keeps records, for each file written, the SHA-256 of its content (with
`+x` when executable) or, for a link, `link:` and its target. A hydrated file
whose content is neither what the last sync wrote nor what this one writes is an
edit, and the sync refuses to overwrite it unless forced: nothing is written and
the exit status is 3. A path a build rewrites is not an edit.

While it writes, the manifest lists each file's old and new content and no
commit, so a sync that stops halfway is resumed, not refused, and its removals
still happen. Removals come first, so a path that turns from a file into a
directory, or back, is free before the write.

Exit status: 0 written; 1 an archive it refuses, or the test stop; 3 an edit
it would overwrite.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import tarfile
from pathlib import Path
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Iterator

_EDITED_STATUS = 3
_EDITED_SHOWN = 20


class SyncError(Exception):
    """A refusal, with the exit status the sync reports."""

    def __init__(self, message: str, status: int = 1) -> None:
        """Keep the message and the exit status."""
        super().__init__(message)
        self.status = status


def _top_owned(name: str, owned: set[str]) -> bool:
    """Return whether the path's first component is one this repo owns."""
    return name.split("/", maxsplit=1)[0] in owned


def wanted_members(tar: tarfile.TarFile, owned: set[str]) -> Iterator[tarfile.TarInfo]:
    """Yield each file and link of the archive outside this repo's own paths."""
    for member in tar:
        parts = member.name.split("/")
        if parts[0] in owned or member.isdir():
            continue
        if member.name.startswith("/") or ".." in parts:
            message = f"the archive names {member.name}"
            raise SyncError(message)
        if not (member.isfile() or member.issym()):
            message = (
                f"the archive holds {member.name}, "
                "neither a file, a link, nor a directory"
            )
            raise SyncError(message)
        yield member


def _member_bytes(tar: tarfile.TarFile, member: tarfile.TarInfo) -> bytes:
    """Return a file member's content."""
    extracted = tar.extractfile(member)
    if extracted is None:
        message = f"the archive holds no content for {member.name}"
        raise SyncError(message)
    return extracted.read()


def content(tar: tarfile.TarFile, member: tarfile.TarInfo) -> str:
    """Return a link's target, or a file's SHA-256 and, when executable, +x."""
    if member.issym():
        return "link:" + member.linkname
    digest = hashlib.sha256(_member_bytes(tar, member)).hexdigest()
    return digest + ("+x" if member.mode & 0o111 else "")


def on_disk(root: Path, name: str) -> str | None:
    """Return what the working tree holds at the path, as content() names it."""
    path = root / name
    if path.is_symlink():
        return "link:" + str(path.readlink())
    if path.is_file():
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        return digest + ("+x" if path.stat().st_mode & 0o100 else "")
    return None


def save(manifest_path: Path, manifest: dict[str, object]) -> None:
    """Replace the manifest in one rename."""
    temp = manifest_path.with_suffix(".tmp")
    temp.write_text(json.dumps(manifest, indent=1, sort_keys=True))
    temp.replace(manifest_path)


def _accepted(manifest_path: Path, owned: set[str]) -> dict[str, set[str]] | None:
    """Return each path the last sync recorded and its accepted contents.

    None when no earlier sync was recorded. A path this repo has owned since the
    last sync is never checked or removed.
    """
    if not manifest_path.exists():
        return None
    files = json.loads(manifest_path.read_text())["files"]
    return {
        name: set(digests)
        for name, digests in files.items()
        if not _top_owned(name, owned)
    }


def _edited(
    root: Path,
    accepted: dict[str, set[str]],
    new: dict[str, str],
    rewritten: set[str],
) -> list[str]:
    """Return the hydrated paths whose content neither sync wrote."""
    edited = []
    for name in sorted((set(accepted) | set(new)) - rewritten):
        current = on_disk(root, name)
        if (
            current is not None
            and current not in accepted.get(name, set())
            and current != new.get(name)
        ):
            edited.append(name)
    return edited


def _remove(root: Path, names: set[str]) -> int:
    """Remove each path, and each directory that leaves empty; return the count."""
    removed = 0
    for name in sorted(names):
        path = root / name
        if path.is_symlink() or path.is_file():
            path.unlink()
            removed += 1
        parent = path.parent
        while parent != root and parent.is_dir() and not any(parent.iterdir()):
            parent.rmdir()
            parent = parent.parent
    return removed


def _write(
    root: Path,
    archive: Path,
    owned: set[str],
    new: dict[str, str],
    fail_after: int | None,
) -> tuple[int, int]:
    """Write each member that differs from the tree; return written, unchanged.

    A written file takes the process umask, as a checkout would give it.
    """
    mask = os.umask(0)
    os.umask(mask)
    written = unchanged = 0
    with tarfile.open(archive) as tar:
        for member in wanted_members(tar, owned):
            if on_disk(root, member.name) == new[member.name]:
                unchanged += 1
                continue
            if fail_after is not None and written >= fail_after:
                message = "stopped by R47_SYNC_TEST_FAIL_AFTER_WRITES"
                raise SyncError(message)
            path = root / member.name
            path.parent.mkdir(parents=True, exist_ok=True)
            if path.is_symlink() or path.exists():
                if path.is_dir() and not path.is_symlink():
                    message = (
                        f"{member.name} is a directory where the commit has a file"
                    )
                    raise SyncError(message)
                path.unlink()
            if member.issym():
                path.symlink_to(member.linkname)
            else:
                temp = path.with_name(f".{path.name}.r47-sync")
                temp.write_bytes(_member_bytes(tar, member))
                temp.chmod((0o777 if member.mode & 0o111 else 0o666) & ~mask)
                temp.replace(path)
            written += 1
    return written, unchanged


def apply(args: argparse.Namespace) -> None:
    """Sync the working tree to the archive, or raise SyncError."""
    root, archive, manifest_path = (
        Path(args.root),
        Path(args.archive),
        Path(args.manifest),
    )
    owned = {path.rstrip("/") for path in args.owned}
    rewritten = set(args.rewritten)
    fail_after = int(args.fail_after_writes) if args.fail_after_writes else None

    with tarfile.open(archive) as tar:
        new = {
            member.name: content(tar, member) for member in wanted_members(tar, owned)
        }

    accepted = _accepted(manifest_path, owned)
    if accepted is None:
        sys.stdout.write(
            "NOTE: no record of an earlier sync: files upstream has since "
            "removed stay, and edits to hydrated files are not checked this time.\n",
        )
        accepted = {}
    else:
        edited = _edited(root, accepted, new, rewritten)
        if edited and not args.force:
            for name in edited[:_EDITED_SHOWN]:
                sys.stderr.write(f"  edited: {name}\n")
            message = (
                f"{len(edited)} hydrated file(s) differ from what the last sync "
                "wrote; move the edits out of the hydrated tree, or pass --force "
                "to overwrite them. A file a build rewrites belongs in "
                "UPSTREAM_BUILD_REWRITTEN_PATHS."
            )
            raise SyncError(message, _EDITED_STATUS)
        if edited:
            sys.stdout.write(
                f"NOTE: --force overwrites {len(edited)} edited hydrated file(s).\n",
            )

    pending = {
        name: sorted(
            accepted.get(name, set()) | ({new[name]} if name in new else set()),
        )
        for name in set(accepted) | set(new)
    }
    save(manifest_path, {"commit": None, "files": pending})
    sys.stdout.flush()

    removed = _remove(root, set(pending) - set(new))
    written, unchanged = _write(root, archive, owned, new, fail_after)

    save(
        manifest_path,
        {
            "commit": args.commit,
            "files": {name: [digest] for name, digest in new.items()},
        },
    )
    sys.stdout.write(
        f"--- {written} file(s) written, {unchanged} unchanged, "
        f"{removed} removed ---\n",
    )


def main(argv: list[str] | None = None) -> int:
    """Parse the arguments, sync, and return the exit status."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", required=True, help="the working tree to write")
    parser.add_argument(
        "--archive",
        required=True,
        help="the commit's git archive, a tar",
    )
    parser.add_argument(
        "--manifest",
        required=True,
        help="where the sync records what it wrote",
    )
    parser.add_argument("--commit", required=True, help="the commit the archive holds")
    parser.add_argument(
        "--force",
        action="store_true",
        help="overwrite edited hydrated files",
    )
    parser.add_argument(
        "--fail-after-writes",
        default="",
        help="for the sync contract: stop after this many writes",
    )
    parser.add_argument(
        "--rewritten",
        action="append",
        default=[],
        help="a path a build rewrites, never counted as an edit; repeatable",
    )
    parser.add_argument("owned", nargs="*", help="the top-level paths this repo owns")
    try:
        apply(parser.parse_args(argv))
    except SyncError as error:
        sys.stdout.flush()
        sys.stderr.write(f"ERROR: {error}\n")
        return error.status
    return 0


if __name__ == "__main__":
    sys.exit(main())
