from __future__ import annotations

import json
import os
import tempfile
from pathlib import Path

from .expand import expand
from .parser import Definition, parse
from .repository import Snapshot

# Raised when the shape of the file changes, so that a reader refuses a file it cannot read.
FORMAT_VERSION = 1

LANGUAGE = "fra"


def build(snapshot: Snapshot) -> dict:
    definitions: list[Definition] = []
    for name, content in snapshot.scheme_files():
        definitions.extend(parse(content, name))
    return {
        "formatVersion": FORMAT_VERSION,
        "source": {
            "repository": snapshot.repository,
            "ref": snapshot.ref,
            "commit": snapshot.commit,
            "committedAt": snapshot.committed_at,
        },
        "language": LANGUAGE,
        "sections": expand(definitions),
    }


def write(schema: dict, out: Path) -> None:
    """Writes the file in one step, so that a failure never leaves a partial file at `out`."""
    out.parent.mkdir(parents=True, exist_ok=True)
    handle, temporary = tempfile.mkstemp(dir=out.parent, prefix=f".{out.name}.", suffix=".tmp")
    try:
        with os.fdopen(handle, "w", encoding="utf-8") as file:
            json.dump(schema, file, ensure_ascii=False, indent=2)
            file.write("\n")
        # mkstemp creates a file that only its owner can read.
        os.chmod(temporary, 0o644)
        os.replace(temporary, out)
    except BaseException:
        Path(temporary).unlink(missing_ok=True)
        raise


def count(schema: dict) -> dict[str, int]:
    counters = {"nodes": 0, "fields": 0, "options": 0}

    def visit(nodes: list[dict]) -> None:
        for node in nodes:
            counters["nodes"] += 1
            if node["type"] == "FIELD":
                counters["fields"] += 1
                counters["options"] += len(node.get("options", []))
            visit(node["children"])

    visit(schema["sections"])
    return counters
