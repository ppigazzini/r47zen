"""Hold the patterns the scripts and workflows guard a value with to one another.

A value crosses several scripts, and each tests it with a pattern of its own:
`[[ "$commit" =~ ^[0-9a-f]{40}$ ]]`. A copy that lets through more than the next
one takes fails late, in the script that refuses the value rather than the one
that should have. valgebra reads each pattern as the set of the strings it
matches and decides the relation of two such sets for every string, so this
compares what the patterns admit, not how they are spelled:

* the guards of one kind of value, `MEANINGS`, admit the same strings, but for
  those `WIDER` names with the reason, each strictly wider;
* a name the scripts compose, a dev version or a published file's, is admitted
  whole by every guard that reads it;
* the README's two Obtainium filters each select every name of their app, and
  no name is selected by both.

`undecided` fails as a refuted relation does. Seeds prove that an uppercase
commit, a narrower guard, a stale exemption, a guard of no listed kind, and two
filters that share a name each fail.

It reads the whole-value guards alone, `"$name" =~ ^...$` and `name='^...$'`, in
scripts/ and .github/. A pattern grep, sed, awk, Gradle, or Kotlin reads is not
seen, nor is one with no anchor at an end.
"""

from __future__ import annotations

import re
from typing import TYPE_CHECKING, Annotated, Final, NamedTuple

import pytest
from valgebra import Regex, Validator, intersection

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Iterator

_ANDROID: Final = REPO_ROOT / "scripts" / "android"
_TESTED: Final = re.compile(
    r'"\$\{?(?P<name>\w+)(?::-)?\}?" =~ \^(?P<pattern>(?:\\.|[^\s\\])+)\$(?=\s|$)',
)
_ASSIGNED: Final = re.compile(
    r"(?:(?P<kind>[\w-]+)\) )?(?P<name>\w+)='\^(?P<pattern>[^']*)\$'",
)


class Guard(NamedTuple):
    """One pattern a value must match whole, and where it is tested."""

    file: str
    line: int
    name: str
    pattern: str

    def __str__(self) -> str:
        """Return where the guard is and what it tests."""
        return f"{self.file}:{self.line} tests {self.name} with {self.pattern}"


class Meaning(NamedTuple):
    """A kind of value: the guard that owns its pattern, and the names it goes by."""

    owner: tuple[str, str]
    names: frozenset[str]


_READER: Final = "read_build_metadata.sh"
_EVIDENCE: Final = "collect_packaging_evidence.sh"
_ASSETS: Final = "collect_release_evidence.sh"
_NAMER: Final = "resolve_android_artifact_metadata.sh"
_DECIDER: Final = "decide_dev_build.sh"
_VERSIONS: Final = "check_release_version.sh"
_FILTERS: Final = "run_version_naming_contract.sh"

MEANINGS: Final = {
    "a full commit": Meaning(
        (_READER, "commit"),
        frozenset(
            {
                "commit",
                "upstream_commit",
                "android_commit",
                "previous_commit",
                "PIN_COMMIT",
                "ref",
            },
        ),
    ),
    "a SHA-256": Meaning(
        (_READER, "sha256"),
        frozenset(
            {
                "sha256",
                "checksum",
                "cert_sha256",
                "expected_cert_sha256",
                "previous_cert",
                "R47_DRY_RUN_CERT_SHA256",
                "pin",
                "dev_pin",
            },
        ),
    ),
    "a release version": Meaning(
        (_READER, "version-name"),
        frozenset({"version-name", "version_name", "dev_version_name", "semver_re"}),
    ),
    "a version code": Meaning(
        (_READER, "version-code"),
        frozenset({"version-code", "version_code"}),
    ),
    "an upstream release": Meaning(
        ("read_upstream_version.sh", "value"),
        frozenset({"value", "upstream_version", "UPSTREAM_VERSION"}),
    ),
    "an APK's file name": Meaning(
        (_ASSETS, "RELEASE_APK_NAME"),
        frozenset({"RELEASE_APK_NAME", "DEV_APK_NAME"}),
    ),
    "a bundle's file name": Meaning(
        (_ASSETS, "RELEASE_BUNDLE_NAME"),
        frozenset({"RELEASE_BUNDLE_NAME"}),
    ),
    "the host tool record": Meaning(
        (_EVIDENCE, "host_tools"),
        frozenset({"host_tools", "got"}),
    ),
    "a count from one": Meaning(
        (_DECIDER, "run_number"),
        frozenset(
            {
                "run_number",
                "run_attempt",
                "published_apks",
                "jobs",
                "cap",
                "R47_CONNECTED_ANDROID_INSTALL_WINDOW",
            },
        ),
    ),
}

# The guards that admit more than their kind, each with why it may.
WIDER: Final = {
    (_VERSIONS, "previous_commit"): "a release's notes may shorten the commit",
    (_EVIDENCE, "upstream_version"): "a core that is no release has none",
    ("check_next_release.sh", "version_code"): "the next tests bound its digits",
}

# The guards of a value no other script tests: a tool's version, a bound, a word.
ALONE: Final = frozenset(
    {
        "name",
        "url",
        "text",
        "version",
        "dev-version-name",
        "previous_re",
        "release_apk_regex",
        "dev_apk_regex",
        "llvm_major",
        "now",
        "keep_min",
        "keep_days",
        "backup_version",
        "backup_floor",
        "before",
        "temperature",
    },
)


def guards_in(text: str, file: str) -> Iterator[Guard]:
    """Yield each whole-value guard of a script's text, outside its comments."""
    for number, line in enumerate(text.splitlines(), start=1):
        if line.lstrip().startswith("#"):
            continue
        for match in (*_TESTED.finditer(line), *_ASSIGNED.finditer(line)):
            found = match.groupdict()
            yield Guard(
                file,
                number,
                found.get("kind") or found["name"],
                found["pattern"].replace("\\ ", " "),
            )


def _tree() -> list[Guard]:
    """Return every whole-value guard of the scripts, workflows, and actions."""
    files = [
        *(REPO_ROOT / "scripts").rglob("*.sh"),
        *(REPO_ROOT / ".github").rglob("*.yml"),
    ]
    return [
        guard
        for path in sorted(files)
        for guard in guards_in(path.read_text(encoding="utf-8"), path.name)
    ]


def _matching(pattern: str) -> Validator[object]:
    """Return the set of the strings `pattern` matches whole."""
    return Validator(Annotated[str, Regex(pattern)])


def _within(inner: str, outer: str) -> bool:
    """Return whether every string `inner` matches is proven to match `outer`."""
    return _matching(inner).relation_to(_matching(outer)) == "subset"


def _pattern(guards: list[Guard], file: str, name: str) -> str:
    """Return the one pattern `file` tests `name` with."""
    found = {g.pattern for g in guards if (g.file, g.name) == (file, name)}
    assert len(found) == 1, f"{file} tests {name} with {sorted(found)}, not one pattern"
    return found.pop()


def disagreements(guards: list[Guard]) -> list[str]:
    """Return each guard that does not admit what its kind of value is."""
    found = []
    for meaning, (owner, names) in MEANINGS.items():
        kind = _pattern(guards, *owner)
        for guard in (g for g in guards if g.name in names):
            takes_all = _within(kind, guard.pattern)
            takes_no_more = _within(guard.pattern, kind)
            wider = (guard.file, guard.name) in WIDER
            if not takes_all:
                found.append(f"{guard}: it refuses some of what {meaning} is, {kind}")
            elif wider and takes_no_more:
                found.append(f"{guard}: WIDER names it, and it is no wider than {kind}")
            elif not wider and not takes_no_more:
                found.append(f"{guard}: it takes more than {meaning}, {kind}")
    return found


def _composed(script: str, spelled: str, parts: dict[str, str]) -> str:
    """Return the pattern of what `script` composes in the line `spelled` matches.

    The line's one group is the composed text, whose `${name}` each stand for the
    pattern `parts` gives; what stands between them is matched as it is.
    """
    match = re.search(spelled, (_ANDROID / script).read_text(encoding="utf-8"))
    assert match is not None, f"{script} has no line {spelled}"
    pieces = re.split(r"\$\{(\w+)\}", match.group(1))
    return "".join(
        f"(?:{parts[piece]})" if index % 2 else re.escape(piece)
        for index, piece in enumerate(pieces)
    )


def _dev_version(guards: list[Guard]) -> str:
    """Return the pattern of the dev versions decide_dev_build.sh prints."""
    source = (_ANDROID / _DECIDER).read_text(encoding="utf-8")
    printed = (
        "printf 'dev_version=%s-%s.%s\\n' "
        '"$dev_version_name" "$run_number" "$run_attempt"'
    )
    assert printed in source, f"{_DECIDER} prints dev_version in another form"
    name, number, attempt = (
        _pattern(guards, _DECIDER, part)
        for part in ("dev_version_name", "run_number", "run_attempt")
    )
    return f"(?:{name})-(?:{number})\\.(?:{attempt})"


def _file_name(version: str, extension: str) -> str:
    """Return the pattern of the file names the namer gives a version's artifact."""
    commit = "[0-9a-f]{8}"
    assert "printf '%.8s\\n'" in (_ANDROID / _NAMER).read_text(encoding="utf-8")
    stem = _composed(
        _NAMER,
        r'versioned_stem="([^"]+)"',
        {
            "version": version,
            "upstream_short_commit": commit,
            "android_short_commit": commit,
        },
    )
    return f"{stem}\\.{extension}"


def _seeded(guards: list[Guard], file: str, name: str, pattern: str) -> list[Guard]:
    """Return the guards with one file's test of `name` given another pattern."""
    seeded = [
        guard._replace(pattern=pattern) if (guard.file, guard.name) == (file, name)
        else guard
        for guard in guards
    ]  # fmt: skip
    assert seeded != guards, f"no guard {file} {name} to seed"
    return seeded


GUARDS: Final = _tree()


def test_every_guard_is_of_a_listed_kind() -> None:
    """A guard of a name nothing lists would be compared with nothing."""
    listed = ALONE.union(*(meaning.names for meaning in MEANINGS.values()))
    unlisted = [str(guard) for guard in GUARDS if guard.name not in listed]
    assert not unlisted, "add each name to MEANINGS, or to ALONE"
    assert not listed - {guard.name for guard in GUARDS}, "a listed name no guard tests"


def test_the_guards_of_one_kind_admit_the_same_values() -> None:
    """What one script lets through as a commit, the next takes as one."""
    assert not disagreements(GUARDS)


@pytest.mark.parametrize(
    ("file", "name", "pattern", "said"),
    [
        ("upstream.sh", "upstream_commit", "[0-9a-fA-F]{40}", "takes more than"),
        ("resolve-upstream-core.yml", "PIN_COMMIT", "[0-9a-f]{7,40}", "takes more"),
        (
            "sign_android_artifacts.sh",
            "expected_cert_sha256",
            "[0-9A-F]{64}",
            "refuses",
        ),
        (_VERSIONS, "previous_commit", "[a-f0-9]{40}", "is no wider than"),
    ],
)
def test_a_guard_that_disagrees_is_found(
    file: str,
    name: str,
    pattern: str,
    said: str,
) -> None:
    """Each seeded guard is reported, by its file, and no other is."""
    (found,) = disagreements(_seeded(GUARDS, file, name, pattern))
    assert found.startswith(f"{file}:")
    assert said in found


def test_another_spelling_of_the_same_values_passes() -> None:
    """The relation is of the strings, so the order in a class is no difference."""
    same = _seeded(GUARDS, "upstream.sh", "upstream_commit", "[a-f0-9]{39}[0-9a-f]")
    assert not disagreements(same)


@pytest.mark.parametrize(
    ("file", "name"),
    [(_READER, "dev-version-name"), (_NAMER, "version"), (_VERSIONS, "previous_re")],
)
def test_every_dev_version_is_taken_where_it_is_read(file: str, name: str) -> None:
    """Every version decide_dev_build.sh can print passes its readers' guards."""
    assert _within(_dev_version(GUARDS), _pattern(GUARDS, file, name))


@pytest.mark.parametrize(
    ("file", "name"),
    [(_NAMER, "version"), (_VERSIONS, "previous_re")],
)
def test_every_release_version_is_taken_where_it_is_read(file: str, name: str) -> None:
    """Every major.minor.patch passes the namer and the next release's check."""
    release = _pattern(GUARDS, _READER, "version-name")
    assert _within(release, _pattern(GUARDS, file, name))


@pytest.mark.parametrize("name", ["upstream_version", "host_tools"])
def test_the_metadata_reader_takes_what_the_evidence_writes(name: str) -> None:
    """The evidence's own guards let nothing through that kind `text` refuses."""
    text = _pattern(GUARDS, _READER, "text")
    assert _within(_pattern(GUARDS, _EVIDENCE, name), text)


@pytest.mark.parametrize("dev", [True, False], ids=["dev", "release"])
def test_every_published_name_is_taken_where_it_is_read(*, dev: bool) -> None:
    """Every file name the namer can give passes the guards that read it."""
    version = _dev_version(GUARDS) if dev else _pattern(GUARDS, _READER, "version-name")
    apk, bundle = _file_name(version, "apk"), _file_name(version, "aab")
    kept = _pattern(GUARDS, _READER, "name")
    assert _within(apk, _pattern(GUARDS, _ASSETS, "RELEASE_APK_NAME"))
    assert _within(bundle, _pattern(GUARDS, _ASSETS, "RELEASE_BUNDLE_NAME"))
    assert _within(apk, kept)
    assert _within(bundle, kept)
    filtered = "dev_apk_regex" if dev else "release_apk_regex"
    assert _within(apk, _pattern(GUARDS, _FILTERS, filtered))


def _share_a_name(guards: list[Guard]) -> bool:
    """Return whether a file name may pass both of the README's filters."""
    release, dev = (
        _matching(_pattern(guards, _FILTERS, name))
        for name in ("release_apk_regex", "dev_apk_regex")
    )
    return not intersection(release, dev).is_empty()


def test_no_name_passes_both_obtainium_filters() -> None:
    """The release filter never offers the dev app, nor the dev filter the release."""
    assert not _share_a_name(GUARDS)
    loose = r"r47zen_[0-9.-]+_[0-9a-f]{8}_[0-9a-f]{8}\.apk"
    assert _share_a_name(_seeded(GUARDS, _FILTERS, "release_apk_regex", loose))


def test_the_reader_finds_guards_and_skips_comments() -> None:
    """Both forms are read, a kind names its pattern, and a comment is no guard."""
    text = r"""[[ "${a:-}" =~ ^x\ y$ || ! "$b" =~ ^[0-9]+$ ]]
    commit) pattern='^z$' ;;
# [[ "$c" =~ ^w$ ]]
[[ "$d" =~ ^open ]]"""
    assert [(g.line, g.name, g.pattern) for g in guards_in(text, "seed.sh")] == [
        (1, "a", "x y"),
        (1, "b", "[0-9]+"),
        (2, "commit", "z"),
    ]
