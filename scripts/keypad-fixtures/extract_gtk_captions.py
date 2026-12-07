# A script run_main_key_parity_contract.sh runs, not a package module.
# ruff: noqa: INP001
"""Copy upstream's main-key caption code out of gtkGui.c, unchanged.

run_main_key_parity_contract.sh compiles it against gtk_caption_standin.h, which records
what it sets, so main_key_parity.c can hold the keypad scene to what upstream's
GTK simulator would show. The caption functions and the three mode views that
call them are copied whole, from the signature to the brace that closes it, so
a change upstream makes to one is in the next run. The file also declares each
widget the views name, and, from the views' own calls, the widgets of each key
in each view, in kbd_std order. A place a view gives no caption call of its own,
such as EXIT's f label in AIM, takes the normal view's widget there: the
simulator reaches every view from the normal one, so that widget keeps the
normal view's text, and the view decides whether it shows it. A function the
file no longer defines, or a view that does not caption every main key, fails
the run, naming it.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from typing import Final

# The caption functions, and the label check they call before they set a
# letter, with the helpers it calls.
FUNCTIONS: Final = (
    "print_label_bytes",
    "is_valid_utf8",
    "check_label_consistency",
    "debugLabelConsistency",
    "labelCaptionNormal",
    "labelCaptionAimFa",
    "labelCaptionAim",
    "labelCaptionTam",
    "calcModeNormalGuiNow",
    "calcModeAimGuiNow",
    "calcModeTamGuiNow",
)

MAIN_KEYS: Final = 37

# Each view's caption calls, and where each argument goes in a key's row of
# primary, f, g, and letter widgets. AIM sets a key's f label in a call of its
# own, before the call that steps to the next key.
_VIEWS: Final = (
    ("NORMAL", "calcModeNormalGuiNow"),
    ("AIM", "calcModeAimGuiNow"),
    ("TAM", "calcModeTamGuiNow"),
)
_CALL: Final = re.compile(r"\b(labelCaption\w+)\((keys\+\+|keys), ([^;]*)\);")
_SLOTS: Final = {
    "labelCaptionNormal": (0, 1, 2, 3),
    "labelCaptionAimFa": (1,),
    "labelCaptionAim": (0, 2, 3),
    "labelCaptionTam": (0,),
}
_WIDGET: Final = re.compile(r"\b(?:btn|lbl)\w+")

# What a C string, character, or comment holds is not code: a brace in one
# does not open or close a block.
_SKIPPED: Final = re.compile(
    r'"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//[^\n]*|/\*.*?\*/', re.DOTALL
)


class ExtractionError(RuntimeError):
    """A caption function is missing from gtkGui.c or never closes."""


def _definition_start(source: str, name: str) -> int:
    pattern = re.compile(
        r"^[ \t]*(?:static[ \t]+)?[A-Za-z_][\w \t*]*\b" + name + r"\([^;{)]*\)[ \t]*\{",
        re.MULTILINE,
    )
    matches = list(pattern.finditer(source))
    if len(matches) != 1:
        message = f"gtkGui.c defines {name} {len(matches)} times, not once"
        raise ExtractionError(message)
    return matches[0].start()


def _definition_end(source: str, start: int, name: str) -> int:
    depth = 0
    index = source.index("{", start)
    while index < len(source):
        skipped = _SKIPPED.match(source, index)
        if skipped:
            index = skipped.end()
            continue
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return index + 1
        index += 1
    message = f"{name} never closes its body"
    raise ExtractionError(message)


def _definition(source: str, name: str) -> str:
    start = _definition_start(source, name)
    return source[start : _definition_end(source, start, name)].strip() + "\n"


def _key_rows(view: str, body: str) -> list[list[str]]:
    rows: list[list[str]] = []
    row = ["NULL"] * 4
    for function, step, arguments in _CALL.findall(body):
        widgets = [argument.strip() for argument in arguments.split(",")]
        for slot, widget in zip(_SLOTS[function], widgets, strict=True):
            row[slot] = widget
        if step == "keys++":
            rows.append(row)
            row = ["NULL"] * 4
    if len(rows) != MAIN_KEYS:
        message = f"{view} captions {len(rows)} keys, not {MAIN_KEYS}"
        raise ExtractionError(message)
    return rows


def extract(source: str) -> str:
    """Return the widgets, the copied code, and each view's key table."""
    definitions = {name: _definition(source, name) for name in FUNCTIONS}
    views = [(view, definitions[name]) for view, name in _VIEWS]
    widgets = sorted({w for _, body in views for w in _WIDGET.findall(body)})
    rows = {view: _key_rows(view, body) for view, body in views}
    normal = rows[_VIEWS[0][0]]
    for view_rows in rows.values():
        for key, row in enumerate(view_rows):
            row[:] = [
                normal[key][slot] if widget == "NULL" else widget
                for slot, widget in enumerate(row)
            ]
    declared = "".join(
        f'static caption_widget_t widget_{w} = {{"{w}"}};\n'
        f"static GtkWidget *const {w} = &widget_{w};\n"
        for w in widgets
    )
    listed = "".join(f"    &widget_{w},\n" for w in widgets)
    registry = f"static caption_widget_t *const WIDGETS[{len(widgets)}] = {{\n"
    tables = "".join(
        f"static GtkWidget *const {view}_KEYS[{MAIN_KEYS}][4] = {{\n"
        + "".join(f"    {{{', '.join(row)}}},\n" for row in rows[view])
        + "};\n"
        for view, _ in views
    )
    return (
        declared
        + f"{registry}{listed}}};\n\n"
        + "\n".join(definitions.values())
        + "\n"
        + tables
    )


def main(argv: list[str]) -> int:
    """Write the copied code and its tables to the output file."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("gtk_gui", type=Path, help="upstream's src/c47-gtk/gtkGui.c")
    parser.add_argument("output", type=Path, help="the C file to write")
    args = parser.parse_args(argv)
    gtk_gui: Path = args.gtk_gui
    output: Path = args.output
    try:
        body = extract(gtk_gui.read_text(encoding="utf-8"))
    except ExtractionError as error:
        sys.stderr.write(f"ERROR: {error}\n")
        return 1
    output.write_text(
        f"// Copied from {gtk_gui.name} by extract_gtk_captions.py; not edited.\n"
        "// main_key_parity.c includes it after gtk_caption_standin.h.\n\n" + body,
        encoding="utf-8",
    )
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
