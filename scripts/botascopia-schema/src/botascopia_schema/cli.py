from __future__ import annotations

import argparse
import sys
from pathlib import Path

from . import schema_file
from .errors import RepositoryError, SchemeError
from .repository import DEFAULT_REPOSITORY, open_snapshot

# Relative to the directory the script runs from, which is the root of the API repository.
CACHE = Path("inputs/botascopia/model")


def main(arguments: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="botascopia-schema",
        description="Writes the description schema of the Botascopia scheme repository as one JSON file.",
    )
    parser.add_argument("--ref", required=True, help="branch, tag or commit of the scheme repository to read")
    parser.add_argument("--out", required=True, type=Path, help="path of the schema file to write")
    parser.add_argument(
        "--repo",
        default=DEFAULT_REPOSITORY,
        help=f"address of the scheme repository, or path of a local clone (default: {DEFAULT_REPOSITORY})",
    )
    options = parser.parse_args(arguments)

    try:
        snapshot = open_snapshot(options.repo, options.ref, CACHE)
        schema = schema_file.build(snapshot)
        schema_file.write(schema, options.out)
    except (SchemeError, RepositoryError, OSError) as error:
        print(f"botascopia-schema: {error}", file=sys.stderr)
        return 1

    print(f"repository {snapshot.repository}")
    print(f"ref {snapshot.ref}")
    print(f"commit {snapshot.commit}")
    print(f"committed_at {snapshot.committed_at}")
    for name, value in schema_file.count(schema).items():
        print(f"{name} {value}")
    print(f"file {options.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
