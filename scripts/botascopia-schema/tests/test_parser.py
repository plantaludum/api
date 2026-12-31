from __future__ import annotations

import pytest

from botascopia_schema.errors import SchemeError
from botascopia_schema.parser import (
    Choice,
    Field,
    Image,
    Inline,
    Option,
    Range,
    Record,
    Reference,
    Repeated,
    TaxonName,
    Text,
    parse,
)


def value_of(source: str):
    (definition,) = parse(f"sample := {source};", "sample.scheme")
    return definition.value


def test_definition_with_its_annotations():
    (definition,) = parse('[@fr "Label" "Help"]\n[@icon "/x.svg"]\nsample := text;', "sample.scheme")

    assert definition.name == "sample"
    assert definition.location.line == 3
    assert [(a.name, a.arguments) for a in definition.annotations] == [
        ("fr", ("Label", "Help")),
        ("icon", ("/x.svg",)),
    ]


def test_several_definitions_in_one_file():
    definitions = parse("a := text;\nb := image;\nc := taxon;", "sample.scheme")

    assert [type(d.value) for d in definitions] == [Text, Image, TaxonName]


def test_record_with_named_bare_and_inlined_fields():
    record = value_of("{ size: text; color; $shared; last: image }")

    assert isinstance(record, Record)
    size, color, shared, last = record.fields
    assert (size.key, type(size.value)) == ("size", Text)
    assert isinstance(color, Field) and color.value == Reference(color.location, "color")
    assert shared == Inline("shared", shared.location)
    assert (last.key, type(last.value)) == ("last", Image)


def test_annotations_before_a_field():
    record = value_of('{ [@key] [@fr "Name"] name: text }')

    assert [a.name for a in record.fields[0].annotations] == ["key", "fr"]


@pytest.mark.parametrize("prefix", [None, "?", "@", "*"])
def test_choice_keeps_its_prefix(prefix):
    choice = value_of(f"{prefix or ''}[ a | b ]")

    assert isinstance(choice, Choice)
    assert choice.prefix == prefix
    assert [option.key for option in choice.options] == ["a", "b"]


def test_option_keys_with_signs():
    choice = value_of("[ 11+ | connate<50% | fusion=>50% | calyx<=length<=3calyx ]")

    assert [option.key for option in choice.options] == ["11+", "connate<50%", "fusion=>50%", "calyx<=length<=3calyx"]


def test_option_with_a_default_weight():
    choice = value_of('[ yes [@fr "oui"] | no:1 [@fr "non"] ]')

    assert [option.default_weight for option in choice.options] == [None, 1]
    assert choice.options[1].annotations[0].arguments == ("non",)


@pytest.mark.parametrize(
    ("continuation", "expected"),
    [
        ("(detail)", Reference),
        ("(!detail)", Repeated),
        ("(text)", Text),
        ("{ a: text; b }", Record),
        ("[ x | y ]", Choice),
        (": text", Text),
        ("((10 - 100)cm)", Range),
    ],
)
def test_option_that_opens_a_value(continuation, expected):
    choice = value_of(f'[ plain | opening {continuation} [@fr "label"] ]')

    plain, opening = choice.options
    assert plain.opens is None
    assert isinstance(opening.opens, expected)
    assert [a.name for a in opening.annotations] == ["fr"]
    assert opening.opens.annotations == []


def test_inlined_options():
    choice = value_of("[ $number | unknown ]")

    assert choice.options[0] == Inline("number", choice.options[0].location)
    assert isinstance(choice.options[1], Option)


@pytest.mark.parametrize(
    ("source", "bounds", "unit"),
    [
        ("( 1 - 10 )mm", (1, 10), "mm"),
        ("(0 - 1000) m", (0, 1000), "m"),
        ("(10-400)cm", (10, 400), "cm"),
        ("(1 - 10)ua", (1, 10), "ua"),
        ("(1 - 5)", (1, 5), None),
        ("?(1 - 9)ua", (1, 9), "ua"),
    ],
)
def test_range(source, bounds, unit):
    value = value_of(source)

    assert isinstance(value, Range)
    assert (value.minimum, value.maximum) == bounds
    assert value.unit == unit


def test_text_with_annotations_in_parentheses():
    value = value_of('(text [@placeholder "ex"] [@maxchar 70] [@markdown])')

    assert isinstance(value, Text)
    assert [(a.name, a.arguments) for a in value.annotations] == [
        ("placeholder", ("ex",)),
        ("maxchar", ("70",)),
        ("markdown", ()),
    ]


def test_text_with_annotations_after_it():
    record = value_of("{ title: text [@maxchar 100]; next: text }")

    assert [a.arguments for a in record.fields[0].value.annotations] == [("100",)]
    assert record.fields[1].value.annotations == []


def test_reference_with_variables_in_parentheses():
    value = value_of('(sign [@var-fr "organ" "les fleurs" "example" "Fleur rouge"])')

    assert isinstance(value, Reference)
    assert value.annotations[0].arguments == ("organ", "les fleurs", "example", "Fleur rouge")


@pytest.mark.parametrize("source", ["!leaf", "(!leaf)", "?{ a: text }", "?bool", "?(text)"])
def test_optional_marker_and_lists(source):
    value = value_of(source)

    assert not isinstance(value, Choice)


def test_list_of_a_definition():
    value = value_of("!leaf")

    assert isinstance(value, Repeated)
    assert value.item == Reference(value.item.location, "leaf")


def test_comments_are_skipped():
    source = "# a := broken\n// b := broken\na := text; # the rest of the line\n// last\n"

    assert [d.name for d in parse(source, "sample.scheme")] == ["a"]


def test_comment_signs_inside_a_text_are_kept():
    (definition,) = parse('[@fr "see https://example.org #1"]\na := text;', "sample.scheme")

    assert definition.annotations[0].arguments == ("see https://example.org #1",)


def test_text_on_several_lines_keeps_the_line_of_what_follows():
    definitions = parse('[@fr "one\ntwo\nthree"]\na := text;\nb := text;', "sample.scheme")

    assert [d.location.line for d in definitions] == [4, 5]


@pytest.mark.parametrize(
    ("source", "line", "message"),
    [
        ("a := text;\nb := { size: & };", 2, "unknown character '&'"),
        ("a := text;\n\nb := { size: ; };", 3, "unknown construct at ';'"),
        ("a := @bool;", 1, "'@' is not followed by a choice"),
        ("a := { size: text other: text };", 1, "';' between two fields expected, found 'other'"),
        ("a := [ x y ];", 1, "'|' or ']' expected, found 'y'"),
        ("a := (1 - )mm;", 1, "range that is not written '(minimum - maximum)'"),
        ('a := text;\n[@fr "never closed]\nb := text;', 2, "text without its closing quote"),
        ("a := text", 1, "';' at the end of a definition expected, found the end of the file"),
        ("a := {\n  size: text;\n", 3, "the name of a field expected, found the end of the file"),
        ("a = text;", 1, "':=' after the name of a definition expected, found '='"),
        ("a := [ x (one) (two) ];", 1, "'|' or ']' expected, found '('"),
    ],
)
def test_unreadable_scheme_names_the_file_and_the_line(source, line, message):
    with pytest.raises(SchemeError) as raised:
        parse(source, "broken.scheme")

    assert str(raised.value) == f"broken.scheme:{line}: {message}"
