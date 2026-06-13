#!/usr/bin/env python3
"""
Normalises the Plantaludum OpenAPI spec so OpenAPI Generator produces valid Kotlin.

The Plantaludum API exposes a clean, first-party OpenAPI 3.1 document, so unlike a
third-party spec it needs very little massaging. We keep two defensive passes that
are cheap and prevent the generator from emitting code that does not compile:

  1. Query/header parameters that declare neither `schema` nor `content` make the
     generator emit `UNKNOWN_PARAMETER_NAME` and fail. We default them to a string.
  2. A `$ref` to a schema that is not defined leaves an unresolved import. We add a
     free-form object stub so the reference resolves.

Both are safety nets: on a well-formed spec they are no-ops. Repairs are written to
the output path; the input snapshot is left untouched.

Usage:  fix_specs.py <input.json> <output.json>
"""
import json
import re
import sys


def fix_parameters(op):
    for p in op.get("parameters", []):
        if "$ref" in p:
            continue
        if "schema" not in p and "content" not in p:
            # Default to a free-form string parameter so the call still compiles.
            p["schema"] = {"type": "string"}


def add_missing_ref_stubs(spec):
    schemas = spec.setdefault("components", {}).setdefault("schemas", {})
    referenced = set(
        re.findall(r"#/components/schemas/([A-Za-z0-9_.\-]+)", json.dumps(spec))
    )
    for name in sorted(referenced - set(schemas)):
        # Free-form object stub so the reference resolves and generates a usable type.
        schemas[name] = {"type": "object", "additionalProperties": True}


def main():
    if len(sys.argv) != 3:
        sys.exit("usage: fix_specs.py <input.json> <output.json>")
    src, dst = sys.argv[1], sys.argv[2]
    spec = json.load(open(src))

    for item in spec.get("paths", {}).values():
        for op in item.values():
            if isinstance(op, dict):
                fix_parameters(op)

    add_missing_ref_stubs(spec)

    json.dump(spec, open(dst, "w"), ensure_ascii=False, indent=1)
    print(f">> Normalised {src} -> {dst}")


if __name__ == "__main__":
    main()
