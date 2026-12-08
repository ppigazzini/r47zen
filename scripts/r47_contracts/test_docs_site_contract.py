"""Hold the developer docs site to the dev README's sections and reading order.

android/mkdocs.yml builds android/docs/dev into the site the Pages workflow
publishes at /r47zen/docs/. The README's "Read In Order" list comes in sections,
a `### <title>` heading over the pages each holds. The nav must list the README
first, as Home, then each section under the README's title for it, with the same
pages in the same order. The llms.txt sections must be "Start here", holding the
README, then the same sections with the same pages, each page described as the
README describes it, whitespace aside. So the sections and the reading order are
written once, in the README, and a page or a section added, moved, or renamed
there and not in the site fails here. The repository's README must link the site
and both llms files. zensical itself fails a page the nav leaves out; this does
not repeat that, nor check a page's title in the nav. Seeded inputs prove each
check fails first.
"""

from __future__ import annotations

import re
from typing import Any, Final

import yaml

from r47_contracts._repo_paths import REPO_ROOT

CONFIG: Final = REPO_ROOT / "android" / "mkdocs.yml"
INDEX: Final = REPO_ROOT / "android" / "docs" / "dev" / "README.md"
ROOT_README: Final = REPO_ROOT / "README.md"
START: Final = "Start here"

_HEADING: Final = re.compile(r"^### (.+?)[ \t]*$", re.MULTILINE)
_ITEM: Final = re.compile(
    r"^- \[[^\]]+\]\(([^)#]+)\):\s*(.*?)(?=^- |\Z)", re.MULTILINE | re.DOTALL
)

# A section's title and its pages, each with its description.
type Section = tuple[str, list[tuple[str, str]]]


class _ConfigLoader(yaml.SafeLoader):
    """A safe loader that reads a `!!python/...` tag as its text, not as code."""


_ConfigLoader.add_multi_constructor(
    "tag:yaml.org,2002:python/",
    lambda _loader, suffix, _node: f"!!python/{suffix}",
)


def load_config(text: str) -> dict[str, Any]:
    """Return the site config, its Python tags as plain strings."""
    loaded = yaml.load(text, Loader=_ConfigLoader)  # noqa: S506 - a safe loader
    if not isinstance(loaded, dict):
        message = "android/mkdocs.yml is not a mapping"
        raise TypeError(message)
    return loaded


def _words(text: str) -> str:
    return " ".join(text.split())


def reading_order(index: str) -> list[Section]:
    """Return each section of "Read In Order" with its pages, in order.

    Pages before the first heading come back as a section titled "", which
    site_problems reports.
    """
    body = index.partition("## Read In Order\n")[2].split("\n## ", 1)[0]
    parts = _HEADING.split(body)
    found: list[Section] = []
    for title, text in [("", parts[0]), *zip(parts[1::2], parts[2::2], strict=True)]:
        pages = [(page, _words(about)) for page, about in _ITEM.findall(text)]
        if title or pages:
            found.append((title, pages))
    return found


def nav_entries(config: dict[str, Any]) -> list[object]:
    """Return each top-level nav entry: a page as its file, a section as a pair.

    A section comes back as (title, [file, ...]), so a section flattened into
    pages, or a page moved into another section, reads differently.
    """
    found: list[object] = []
    for entry in config.get("nav") or []:
        for title, value in entry.items() if isinstance(entry, dict) else [("", entry)]:
            if isinstance(value, list):
                pages = [
                    str(page)
                    for item in value
                    for page in (item.values() if isinstance(item, dict) else [item])
                ]
                found.append((str(title), pages))
            else:
                found.append(str(value))
    return found


def llms_sections(config: dict[str, Any]) -> list[Section]:
    """Return each llmstxt section with its (page, description) lines, in order."""
    for plugin in config.get("plugins") or []:
        if isinstance(plugin, dict) and "llmstxt" in plugin:
            return [
                (
                    str(title),
                    [
                        (str(page), _words(str(text)))
                        for entry in entries or []
                        for page, text in entry.items()
                    ],
                )
                for title, entries in (plugin["llmstxt"].get("sections") or {}).items()
            ]
    return []


def site_problems(config: dict[str, Any], index: str, root_readme: str) -> list[str]:
    """Name each way the site's nav, llms.txt, or README links drift."""
    order = reading_order(index)
    if not order:
        return ["the dev README has no Read In Order list to hold the site to"]
    problems = [
        f"the dev README lists {[page for page, _ in pages]} under no ### heading"
        for title, pages in order
        if not title
    ]
    problems.extend(
        f"the dev README's section {title!r} lists no page"
        for title, pages in order
        if title and not pages
    )
    sections = [(title, [page for page, _ in pages]) for title, pages in order if title]
    nav = nav_entries(config)
    if nav != ["README.md", *sections]:
        problems.append(f"the nav reads {nav}, the README {['README.md', *sections]}")
    lines = llms_sections(config)
    llms = [(title, [page for page, _ in pages]) for title, pages in lines]
    expected = [(START, ["README.md"]), *sections]
    if llms != expected:
        problems.append(f"llms.txt reads {llms}, the README {expected}")
    described = {page: text for _, pages in order for page, text in pages}
    problems.extend(
        f"llms.txt describes {page} as {text!r}, the README as {described[page]!r}"
        for _, pages in lines
        for page, text in pages
        if page in described and text != described[page]
    )
    site = str(config.get("site_url", ""))
    problems.extend(
        f"the README does not link {site + name}"
        for name in ("", "llms.txt", "llms-full.txt")
        if f"({site}{name})" not in root_readme
    )
    return problems


def test_the_site_follows_the_reading_order() -> None:
    """The live config, index, and README agree."""
    problems = site_problems(
        load_config(CONFIG.read_text(encoding="utf-8")),
        INDEX.read_text(encoding="utf-8"),
        ROOT_README.read_text(encoding="utf-8"),
    )
    assert problems == []


_SEED_CONFIG: Final = """site_url: https://example.org/docs/
nav:
  - Home: README.md
  - First:
      - One: one.md
      - Two: two.md
  - Second:
      - Three: three.md
markdown_extensions:
  - pymdownx.superfences:
      custom_fences:
        - format: !!python/name:pymdownx.superfences.fence_code_format
plugins:
  - search
  - llmstxt:
      sections:
        Start here:
          - README.md: The index.
        First:
          - one.md: the first page.
          - two.md: the second
              page.
        Second:
          - three.md: the third page.
"""
_SEED_INDEX: Final = """# Docs

## Read In Order

The sections are the nav's.

### First

- [one.md](one.md): the first
  page.
- [two.md](two.md): the second page.

### Second

- [three.md](three.md): the third page.

## By Task
"""
_SEED_README: Final = (
    "[site](https://example.org/docs/) [m](https://example.org/docs/llms.txt) "
    "[f](https://example.org/docs/llms-full.txt)\n"
)


def test_the_seed_passes() -> None:
    """The seed each drift below edits is clean, so each edit alone fails."""
    assert site_problems(load_config(_SEED_CONFIG), _SEED_INDEX, _SEED_README) == []


def test_each_seeded_config_drift_fails() -> None:
    """A nav or an llms.txt off the README's sections, pages, or descriptions."""
    seeds = {
        "a nav in another order": (
            "      - One: one.md\n      - Two: two.md\n",
            "      - Two: two.md\n      - One: one.md\n",
        ),
        "a nav page under another section": (
            "      - Two: two.md\n  - Second:\n",
            "  - Second:\n      - Two: two.md\n",
        ),
        "a nav section under another title": ("  - Second:\n", "  - Later:\n"),
        "a nav section flattened": (
            "  - First:\n      - One: one.md\n      - Two: two.md\n",
            "  - One: one.md\n  - Two: two.md\n",
        ),
        "a page llms.txt leaves out": (
            "          - two.md: the second\n              page.\n",
            "",
        ),
        "an llms.txt section under another title": (
            "        Second:\n",
            "        Later:\n",
        ),
        "an llms.txt with no Start here": (
            "        Start here:\n          - README.md: The index.\n",
            "",
        ),
        "a description off the README's": ("the first page.", "page one."),
    }
    for what, (old, new) in seeds.items():
        assert _SEED_CONFIG.count(old) == 1, what
        config = load_config(_SEED_CONFIG.replace(old, new))
        assert site_problems(config, _SEED_INDEX, _SEED_README), what


def test_each_seeded_index_or_readme_drift_fails() -> None:
    """A README page or section the site lacks, an unsectioned page, a lost link."""
    config = load_config(_SEED_CONFIG)
    seeds = {
        "a page the README dropped": ("- [two.md](two.md): the second page.\n", ""),
        "a section the README renamed": ("### Second\n", "### Later\n"),
        "a page under no heading": (
            "The sections are the nav's.\n",
            "The sections are the nav's.\n\n- [zero.md](zero.md): a stray page.\n",
        ),
        "a section with no page": (
            "### Second\n",
            "### Empty\n\n### Second\n",
        ),
    }
    for what, (old, new) in seeds.items():
        assert _SEED_INDEX.count(old) == 1, what
        index = _SEED_INDEX.replace(old, new)
        assert site_problems(config, index, _SEED_README), what
    readme = _SEED_README.replace("llms-full.txt", "llms-all.txt")
    assert site_problems(config, _SEED_INDEX, readme), "a lost link"
