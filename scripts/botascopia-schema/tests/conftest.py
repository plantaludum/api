from __future__ import annotations

from pathlib import Path

import pytest

from botascopia_schema.expand import expand
from botascopia_schema.parser import Definition, parse

SCHEME = Path(__file__).parent / "scheme"


def parse_files(files: dict[str, str]) -> list[Definition]:
    definitions: list[Definition] = []
    for name, content in files.items():
        definitions.extend(parse(content, name))
    return definitions


def nodes_by_path(sections: list[dict]) -> dict[str, dict]:
    found: dict[str, dict] = {}

    def visit(nodes: list[dict]) -> None:
        for node in nodes:
            found[node["path"]] = node
            visit(node["children"])

    visit(sections)
    return found


@pytest.fixture(scope="session")
def scheme_files() -> dict[str, str]:
    return {path.name: path.read_text(encoding="utf-8") for path in sorted(SCHEME.glob("*.scheme"))}


@pytest.fixture(scope="session")
def sections(scheme_files: dict[str, str]) -> list[dict]:
    return expand(parse_files(scheme_files))


@pytest.fixture(scope="session")
def nodes(sections: list[dict]) -> dict[str, dict]:
    return nodes_by_path(sections)
