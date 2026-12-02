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


# A required enum-valued model property, e.g.
# `@SerialName(value = "type") @Required val type: QuizDtoOut.Type,`
REQUIRED_NESTED_ENUM = re.compile(
    r"(?P<prefix>@SerialName\(value = \"[^\"]+\"\)\s+)@Required\s+"
    r"(?P<decl>val\s+`?[A-Za-z0-9_]+`?\s*:\s*"
    # The enum is nested in the model (`QuizDtoOut.Type`); `kotlin.String`,
    # `kotlin.collections.List`, etc. are not enums and must not match.
    r"(?P<owner>(?!kotlin\.|kotlinx\.|java\.|io\.)[A-Za-z0-9_]+)\.(?P<enum>[A-Za-z0-9_]+))"
    r"(?P<comma>\s*,)"
)


def default_unknown_enum_properties(text: str) -> str:
    """Give required enum properties the generated unknown-value fallback default.

    `coerceInputValues` only substitutes a default for an **optional** property; a required
    enum without a default still throws on an unknown wire value. The generator
    (`enumUnknownDefaultCase=true`) adds `UNKNOWN_DEFAULT_OPEN_API` to every enum, so this
    pass makes response properties optional with that fallback. `@Required` is dropped at the
    same time: the kotlinx annotation forces the key to be present and would defeat the
    coercion (a default alone is not enough). Request `DtoIn` models are left strict: sending
    an unknown value is a client bug, not something to coerce.
    """
    if "UNKNOWN_DEFAULT_OPEN_API" not in text:
        return text

    def repl(match: re.Match) -> str:
        return (
            f"{match.group('prefix')}{match.group('decl')} = "
            f"{match.group('owner')}.{match.group('enum')}.UNKNOWN_DEFAULT_OPEN_API"
            f"{match.group('comma')}"
        )

    return REQUIRED_NESTED_ENUM.sub(repl, text)


def relax_serializer(text: str) -> str:
    if "coerceInputValues" in text or not IGNORE_UNKNOWN.search(text):
        return text
    return IGNORE_UNKNOWN.sub(
        lambda m: f"{m.group(0)}\n{m.group('indent')}coerceInputValues = true",
        text,
        count=1,
    )


# Matches a generated function header and captures its parameter list. The
# kotlin/multiplatform templates produce single-line `(...)` parameter lists.
FUN_HEADER = re.compile(
    r"(?:open |override |suspend |private |internal |public )*fun\s+`?\w+`?\s*\((?P<params>[^)]*)\)",
    re.MULTILINE,
)


def _split_params(params: str):
    """Split a parameter list on top-level commas (ignoring commas inside <…>)."""
    out, depth, current = [], 0, []
    for ch in params:
        if ch == "<":
            depth += 1
        elif ch == ">":
            depth -= 1
        if ch == "," and depth == 0:
            out.append("".join(current))
            current = []
        else:
            current.append(ch)
    if "".join(current).strip():
        out.append("".join(current))
    return out


def strip_unnecessary_safe_calls(text: str) -> str:
    """Drop `param?.` safe calls on required (non-null) parameters.

    The kotlin/multiplatform templates emit `name?.apply { … }` when adding a query
    parameter, even when `name` is a required, non-null value. The Kotlin compiler
    then warns "Unnecessary safe call on a non-null receiver". We rewrite `name?.`
    to `name.` only for parameters whose declared type is non-nullable, scoped to
    each function body so that genuinely optional (nullable) parameters keep their
    safe call.
    """
    headers = list(FUN_HEADER.finditer(text))
    if not headers:
        return text
    pieces, cursor = [], 0
    for i, header in enumerate(headers):
        body_start = header.end()
        body_end = headers[i + 1].start() if i + 1 < len(headers) else len(text)
        pieces.append(text[cursor:body_start])
        body = text[body_start:body_end]
        for param in _split_params(header.group("params")):
            decl = re.match(r"\s*`?(\w+)`?\s*:\s*(.+)", param.strip())
            if not decl:
                continue
            name, ptype = decl.group(1), decl.group(2).strip().rstrip(",")
            # Drop any default value (`= …`) so nullability is read off the type alone;
            # otherwise `kotlin.String? = null` looks non-null (ends with "null").
            ptype = ptype.split("=", 1)[0].strip()
            if not ptype.endswith("?"):  # non-null receiver -> the `?.` is redundant
                body = re.sub(rf"\b{re.escape(name)}\?\.", f"{name}.", body)
        pieces.append(body)
        cursor = body_end
    pieces.append(text[cursor:])
    return "".join(pieces)


def main():
    if len(sys.argv) < 2:
        sys.exit("usage: postprocess.py <dir> [<dir> ...]")
    roots = sys.argv[1:]
    changed = 0
    for root in roots:
        for path in pathlib.Path(root).rglob("*.kt"):
            original = path.read_text()
            updated = clean(original)
            updated = strip_unnecessary_safe_calls(updated)
            # Response models only: `*DtoOut`/`AuthenticatedUser`, never a `*DtoIn` request body.
            if path.parent.name == "model" and not path.name.endswith("DtoIn.kt"):
                updated = default_unknown_enum_properties(updated)
            if path.name in ("ApiClient.kt", "Serializer.kt"):
                updated = relax_serializer(updated)
            if updated != original:
                path.write_text(updated)
                changed += 1
    print(f">> Post-processed {changed} Kotlin file(s)")


if __name__ == "__main__":
    main()
