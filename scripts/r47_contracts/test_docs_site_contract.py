"""Hold the developer docs site to the dev README's reading order.

android/mkdocs.yml builds android/docs/dev into the site the Pages workflow
publishes at /r47zen/docs/. Its nav must list the README first, as Home, then
each page of the README's "Read In Order" list in that order, and its llms.txt
section the same pages in the same order, each page but the README with the
README's description of it, whitespace aside. So the reading order is written
once, in the README, and a page added or moved there and not in the site fails
here. The repository's README must link the site and both llms files. zensical
itself fails a page the nav leaves out; this does not repeat that. Seeded inputs
prove each check fails first.
"""

from __future__ import annotations

import re
from typing import Any, Final

import yaml

from r47_contracts._repo_paths import REPO_ROOT

CONFIG: Final = REPO_ROOT / "android" / "mkdocs.yml"
INDEX: Final = REPO_ROOT / "android" / "docs" / "dev" / "README.md"
ROOT_README: Final = REPO_ROOT / "README.md"

_ITEM: Final = re.compile(
    r"^- \[[^\]]+\]\(([^)#]+)\):\s*(.*?)(?=^- |\Z)", re.MULTILINE | re.DOTALL
)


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


def reading_order(index: str) -> list[tuple[str, str]]:
    """Return each page of "Read In Order" with its description, in order."""
    section = index.partition("## Read In Order\n")[2].split("\n## ", 1)[0]
    return [(page, " ".join(text.split())) for page, text in _ITEM.findall(section)]


def nav_pages(config: dict[str, Any]) -> list[str]:
    """Return the page each nav entry names, in order."""
    return [
        page
        for entry in config.get("nav") or []
        for page in (entry.values() if isinstance(entry, dict) else [entry])
    ]


def llms_lines(config: dict[str, Any]) -> list[tuple[str, str]]:
    """Return each (page, description) the llmstxt sections list, in order."""
    plugins = config.get("plugins") or []
    found: list[tuple[str, str]] = []
    for plugin in plugins:
        if isinstance(plugin, dict) and "llmstxt" in plugin:
            for entries in (plugin["llmstxt"].get("sections") or {}).values():
                for entry in entries:
                    found.extend(
                        (page, " ".join(text.split())) for page, text in entry.items()
                    )
    return found


def site_problems(config: dict[str, Any], index: str, root_readme: str) -> list[str]:
    """Name each way the site's nav, llms.txt, or README links drift."""
    order = reading_order(index)
    if not order:
        return ["the dev README has no Read In Order list to hold the site to"]
    pages = ["README.md", *(page for page, _ in order)]
    problems = []
    nav = nav_pages(config)
    if nav != pages:
        problems.append(f"the nav lists {nav}, the README's order is {pages}")
    lines = llms_lines(config)
    if [page for page, _ in lines] != pages:
        problems.append(f"llms.txt lists {[p for p, _ in lines]}, the order is {pages}")
    described = dict(order)
    problems.extend(
        f"llms.txt describes {page} as {text!r}, the README as {described[page]!r}"
        for page, text in lines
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
  - One: one.md
  - Two: two.md
markdown_extensions:
  - pymdownx.superfences:
      custom_fences:
        - format: !!python/name:pymdownx.superfences.fence_code_format
plugins:
  - search
  - llmstxt:
      sections:
        Read in order:
          - README.md: The index.
          - one.md: the first page.
          - two.md: the second
              page.
"""
_SEED_INDEX: Final = """# Docs

## Read In Order

- [one.md](one.md): the first
  page.
- [two.md](two.md): the second page.

## By Task
"""
_SEED_README: Final = (
    "[site](https://example.org/docs/) [m](https://example.org/docs/llms.txt) "
    "[f](https://example.org/docs/llms-full.txt)\n"
)


def test_the_seed_passes() -> None:
    """The seed each drift below edits is clean, so each edit alone fails."""
    assert site_problems(load_config(_SEED_CONFIG), _SEED_INDEX, _SEED_README) == []


def test_each_seeded_drift_fails() -> None:
    """A moved nav page, an llms page or description off the README, a lost link."""
    config_seeds = {
        "nav in another order": (
            "  - One: one.md\n  - Two: two.md\n",
            "  - Two: two.md\n  - One: one.md\n",
        ),
        "a page llms.txt leaves out": (
            "          - two.md: the second\n              page.\n",
            "",
        ),
        "a description off the README's": ("the first page.", "page one."),
    }
    for what, (old, new) in config_seeds.items():
        assert _SEED_CONFIG.count(old) == 1, what
        config = load_config(_SEED_CONFIG.replace(old, new))
        assert site_problems(config, _SEED_INDEX, _SEED_README), what
    index = _SEED_INDEX.replace("- [two.md](two.md): the second page.\n", "")
    assert site_problems(load_config(_SEED_CONFIG), index, _SEED_README), (
        "a page the README dropped"
    )
    readme = _SEED_README.replace("llms-full.txt", "llms-all.txt")
    assert site_problems(load_config(_SEED_CONFIG), _SEED_INDEX, readme), "a lost link"
