#!/usr/bin/env python3
"""
Light post-processing of the generated Kotlin sources.

OpenAPI Generator annotates free-form / additional-properties values with
`@Contextual`. When those values resolve to serializable Kotlin types
(`kotlin.*` collections, `kotlinx.serialization.json.JsonElement`), the annotation
is redundant and actively breaks runtime serialization — kotlinx then looks for a
contextual serializer that was never registered. We strip `@Contextual` only where
it decorates a `kotlin.*` / `kotlinx.*` type; annotations on `java.*` types (if any)
are genuine and left untouched.

We also relax the generated JSON config with `coerceInputValues = true` so that an
unexpected enum value (e.g. a new role) falls back to a property default instead of
throwing. Unlike the GBIF SDK we do NOT force model fields to be nullable: the
Plantaludum API is a first-party, trusted contract, so `required` fields stay
non-null as declared in the spec.

Usage:  postprocess.py <dir> [<dir> ...]
"""
import pathlib
import re
import sys

# `@Contextual` immediately in front of a serializable type, e.g.
# `List<@Contextual kotlin.collections.Map<...>>` or `: @Contextual kotlin.Any`.
INLINE = re.compile(r"@Contextual\s+(?=kotlin\.|kotlinx\.)")

# Property-level: `@Contextual [@SerialName(...)] val/var name: kotlin.*`
PROPERTY = re.compile(
    r"@Contextual"
    r"(?P<between>\s*(?:@SerialName\([^)]*\)\s*)?(?:val|var)\s+`?[A-Za-z0-9_]+`?\s*:\s*)"
    r"(?P<type>kotlin\.|kotlinx\.)"
)


def clean(text: str) -> str:
    text = PROPERTY.sub(r"\g<between>\g<type>", text)
    text = INLINE.sub("", text)
    return text


# Anchor on the generator's `ignoreUnknownKeys = true` line (indentation-agnostic)
# and add `coerceInputValues = true` right after it. Lives in
# `infrastructure/ApiClient.kt` (multiplatform) or `infrastructure/Serializer.kt`.
IGNORE_UNKNOWN = re.compile(
    r"^(?P<indent>[ \t]*)ignoreUnknownKeys = true[ \t]*$", re.MULTILINE
)


def relax_serializer(text: str) -> str:
    if "coerceInputValues" in text or not IGNORE_UNKNOWN.search(text):
        return text
    return IGNORE_UNKNOWN.sub(
        lambda m: f"{m.group(0)}\n{m.group('indent')}coerceInputValues = true",
        text,
        count=1,
    )


def main():
    if len(sys.argv) < 2:
        sys.exit("usage: postprocess.py <dir> [<dir> ...]")
    roots = sys.argv[1:]
    changed = 0
    for root in roots:
        for path in pathlib.Path(root).rglob("*.kt"):
            original = path.read_text()
            updated = clean(original)
            if path.name in ("ApiClient.kt", "Serializer.kt"):
                updated = relax_serializer(updated)
            if updated != original:
                path.write_text(updated)
                changed += 1
    print(f">> Post-processed {changed} Kotlin file(s)")


if __name__ == "__main__":
    main()
