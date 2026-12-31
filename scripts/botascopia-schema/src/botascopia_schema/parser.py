from __future__ import annotations

import re
from dataclasses import dataclass, field

from .errors import Location, SchemeError
from .tokenizer import END, IDENT, STRING, Token, tokenize

_CHOICE_PREFIXES = ("?", "@", "*")
_NUMBER = re.compile(r"\d+")
_RANGE_IN_ONE_WORD = re.compile(r"(\d+)-(\d+)")


@dataclass(frozen=True)
class Annotation:
    name: str
    arguments: tuple[str, ...]
    location: Location


@dataclass
class Value:
    location: Location
    annotations: list[Annotation] = field(default_factory=list, kw_only=True)


@dataclass
class Text(Value):
    pass


@dataclass
class TaxonName(Value):
    pass


@dataclass
class Image(Value):
    pass


@dataclass
class Range(Value):
    minimum: int
    maximum: int
    unit: str | None


@dataclass
class Reference(Value):
    name: str


@dataclass
class Repeated(Value):
    item: Value


@dataclass
class Inline:
    """`$name`: the fields of a record, or the options of a choice, taken from the definition `name`."""

    name: str
    location: Location


@dataclass
class Field:
    key: str
    value: Value
    annotations: list[Annotation]
    location: Location


@dataclass
class Record(Value):
    fields: list[Field | Inline]


@dataclass
class Option:
    key: str
    default_weight: int | None
    opens: Value | None
    annotations: list[Annotation]
    location: Location


@dataclass
class Choice(Value):
    prefix: str | None
    options: list[Option | Inline]


@dataclass
class Definition:
    name: str
    value: Value
    annotations: list[Annotation]
    location: Location


def parse(source: str, file: str) -> list[Definition]:
    return _Parser(tokenize(source, file)).definitions()


class _Parser:
    def __init__(self, tokens: list[Token]) -> None:
        self._tokens = tokens
        self._index = 0

    def definitions(self) -> list[Definition]:
        result = []
        while self._peek().kind != END:
            result.append(self._definition())
        return result

    def _definition(self) -> Definition:
        annotations = self._annotations()
        name = self._expect(IDENT, "the name of a definition")
        self._expect(":=", "':=' after the name of a definition")
        value = self._value()
        self._expect(";", "';' at the end of a definition")
        return Definition(name.text, value, annotations, name.location)

    def _value(self, trailing_annotations: bool = True) -> Value:
        value = self._bare_value()
        if trailing_annotations:
            value.annotations.extend(self._annotations())
        return value

    def _bare_value(self) -> Value:
        token = self._peek()
        if token.kind in _CHOICE_PREFIXES:
            self._advance()
            if self._peek().kind == "[" and not self._at_annotation():
                return self._choice(token.kind)
            # Before anything but a choice written in place, "?" and "*" say whether an answer
            # is required, which the schema file does not hold.
            if token.kind != "@" and self._peek().kind in ("(", "{", "!", IDENT):
                return self._bare_value()
            raise SchemeError(token.location, f"'{token.kind}' is not followed by a choice")
        if token.kind == "[":
            if self._at_annotation():
                raise SchemeError(token.location, "annotation where a value is expected")
            return self._choice(None)
        if token.kind == "{":
            return self._record()
        if token.kind == "(":
            return self._parenthesized()
        if token.kind == "!":
            self._advance()
            return Repeated(token.location, self._bare_value())
        if token.kind == IDENT:
            self._advance()
            if token.text == "text":
                return Text(token.location)
            if token.text == "taxon":
                return TaxonName(token.location)
            if token.text == "image":
                return Image(token.location)
            return Reference(token.location, token.text)
        raise SchemeError(token.location, f"unknown construct at {_shown(token)}")

    def _parenthesized(self) -> Value:
        opening = self._expect("(", "'('")
        bounds = self._range_bounds()
        if bounds is not None:
            self._expect(")", "')' after the bounds of a range")
            unit = self._advance().text if self._peek().kind == IDENT else None
            return Range(opening.location, bounds[0], bounds[1], unit)
        value = self._value()
        self._expect(")", "')'")
        return value

    def _range_bounds(self) -> tuple[int, int] | None:
        first = self._peek()
        if first.kind != IDENT:
            return None
        in_one_word = _RANGE_IN_ONE_WORD.fullmatch(first.text)
        if in_one_word is not None:
            self._advance()
            return int(in_one_word.group(1)), int(in_one_word.group(2))
        if _NUMBER.fullmatch(first.text) is None:
            return None
        self._advance()
        dash = self._advance()
        last = self._advance()
        if dash.text != "-" or last.kind != IDENT or _NUMBER.fullmatch(last.text) is None:
            raise SchemeError(first.location, "range that is not written '(minimum - maximum)'")
        return int(first.text), int(last.text)

    def _record(self) -> Record:
        opening = self._expect("{", "'{'")
        fields: list[Field | Inline] = []
        while self._peek().kind != "}":
            fields.append(self._field())
            if self._peek().kind != "}":
                self._expect(";", "';' between two fields")
        self._advance()
        return Record(opening.location, fields)

    def _field(self) -> Field | Inline:
        annotations = self._annotations()
        if self._peek().kind == "$":
            dollar = self._advance()
            if annotations:
                raise SchemeError(annotations[0].location, "annotation before an inlined definition")
            name = self._expect(IDENT, "the name of the definition to inline")
            return Inline(name.text, dollar.location)
        key = self._expect(IDENT, "the name of a field")
        if self._peek().kind == ":":
            self._advance()
            return Field(key.text, self._value(), annotations, key.location)
        # A field written as a bare name takes the definition of that name.
        return Field(key.text, Reference(key.location, key.text), annotations, key.location)

    def _choice(self, prefix: str | None) -> Choice:
        opening = self._expect("[", "'['")
        options: list[Option | Inline] = []
        if self._peek().kind == "|":
            self._advance()
        while True:
            options.append(self._option())
            separator = self._advance()
            if separator.kind == "]":
                return Choice(opening.location, prefix, options)
            if separator.kind != "|":
                raise SchemeError(separator.location, f"'|' or ']' expected, found {_shown(separator)}")

    def _option(self) -> Option | Inline:
        if self._peek().kind == "$":
            dollar = self._advance()
            name = self._expect(IDENT, "the name of the definition to inline")
            return Inline(name.text, dollar.location)
        key = self._expect(IDENT, "the key of an option")
        default_weight = None
        opens = None
        if self._peek().kind == ":":
            self._advance()
            after_colon = self._peek()
            if after_colon.kind == IDENT and _NUMBER.fullmatch(after_colon.text) is not None:
                self._advance()
                default_weight = int(after_colon.text)
            else:
                # The annotations that follow belong to the option, not to the value it opens.
                opens = self._value(trailing_annotations=False)
        if self._peek().kind in ("(", "{") or (self._peek().kind == "[" and not self._at_annotation()):
            if opens is not None:
                raise SchemeError(key.location, f"option '{key.text}' opens two values")
            opens = self._bare_value()
        return Option(key.text, default_weight, opens, self._annotations(), key.location)

    def _annotations(self) -> list[Annotation]:
        annotations = []
        while self._at_annotation():
            self._advance()
            self._advance()
            name = self._expect(IDENT, "the name of an annotation")
            arguments = []
            while self._peek().kind in (STRING, IDENT):
                arguments.append(self._advance().text)
            self._expect("]", "']' at the end of an annotation")
            annotations.append(Annotation(name.text, tuple(arguments), name.location))
        return annotations

    def _at_annotation(self) -> bool:
        return self._peek().kind == "[" and self._tokens[self._index + 1].kind == "@"

    def _peek(self) -> Token:
        return self._tokens[self._index]

    def _advance(self) -> Token:
        token = self._tokens[self._index]
        if token.kind == END:
            raise SchemeError(token.location, "the file ends in the middle of a definition")
        self._index += 1
        return token

    def _expect(self, kind: str, what: str) -> Token:
        token = self._peek()
        if token.kind != kind:
            raise SchemeError(token.location, f"{what} expected, found {_shown(token)}")
        return self._advance()


def _shown(token: Token) -> str:
    if token.kind == END:
        return "the end of the file"
    if token.kind == STRING:
        return "a quoted text"
    return f"'{token.text}'"
