"""Hold a document to the JSON Schema its format publishes.

`data/schemas/` holds each schema byte for byte as its URL serves it, so a run
needs no network and a schema that moves upstream changes nothing here until a
commit takes it. To take a newer one, download it from the URL, at a tag or a
commit, and record its SHA-256; test_published_schemas_contract.py holds the two
together. valgebra-jsonschema compiles it, and raises on a keyword it does not
read rather than admit what the keyword would refuse.

A schema knows the format, not the facts: a misspelled key, a value outside an
enumeration, a missing member. spdx_inventory.py holds what the inventory says.
It runs where an artifact is signed, on the standard library alone; this runs
packages from PyPI, so android-ci.yml runs it only after the unsigned APK is
uploaded.

Usage: python -m r47_contracts.published_schemas <spdx|dependabot> <file>
"""

from __future__ import annotations

import sys
from pathlib import Path
from typing import Final, NamedTuple

import yaml
from valgebra import ValidationError
from valgebra_jsonschema import compile_schema

from r47_contracts._contract_data import load_contract_document
from r47_contracts._repo_paths import DATA_ROOT

SCHEMAS_ROOT: Final = DATA_ROOT / "schemas"
_ARGUMENT_COUNT: Final = 3


class PublishedSchema(NamedTuple):
    """A copy of a published schema, where it came from, and its license."""

    file: str
    url: str
    sha256: str
    license: str


SCHEMAS: Final = {
    "spdx": PublishedSchema(
        "spdx-2.3.json",
        "https://raw.githubusercontent.com/spdx/spdx-spec/v2.3/schemas/spdx-schema.json",
        "239208b7ac287b3cf5d9a9af23f9d69863971102a5e1587a27a398b43490b89b",
        "CC-BY-3.0",
    ),
    "dependabot": PublishedSchema(
        "dependabot-2.0.json",
        "https://raw.githubusercontent.com/SchemaStore/schemastore/95eb9b7b31bb14d7000fbf75bdba10e170e0eda2/src/schemas/json/dependabot-2.0.json",
        "9cd4cb330a84c55f9793ef68afc11d360ee27ca305aefbfe4c587db8c150cbc3",
        "Apache-2.0",
    ),
}


def problems(kind: str, document: object) -> list[str]:
    """Return each place `document` is outside the schema of `kind`."""
    schema = compile_schema(
        load_contract_document(SCHEMAS_ROOT / SCHEMAS[kind].file),
    )
    try:
        schema.validate(document)
    except ValidationError as error:
        return [str(failure["message"]) for failure in error.errors]
    return []


def main(argv: list[str]) -> int:
    """Hold the file argv[2] to the schema argv[1] names."""
    if len(argv) != _ARGUMENT_COUNT or argv[1] not in SCHEMAS:
        sys.stderr.write(__doc__ or "")
        return 2
    # JSON is read as the YAML it also is.
    document = yaml.safe_load(Path(argv[2]).read_text(encoding="utf-8"))
    found = problems(argv[1], document)
    for problem in found:
        sys.stderr.write(f"{argv[2]}: {problem}\n")
    if found:
        return 1
    sys.stdout.write(f"{argv[2]} fits {SCHEMAS[argv[1]].file}.\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
