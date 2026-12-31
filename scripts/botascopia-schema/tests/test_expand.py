from __future__ import annotations

import pytest

from botascopia_schema.errors import SchemeError
from botascopia_schema.expand import expand

from conftest import nodes_by_path, parse_files


def outline(sections: list[dict]) -> list[str]:
    lines = []

    def visit(nodes: list[dict]) -> None:
        for node in nodes:
            opened = f" <{node['openedBy']}>" if node["openedBy"] else ""
            lines.append(f"{node['path']} {node.get('kind', node['type'])}{opened} | {node['label']}")
            visit(node["children"])

    visit(sections)
    return lines


def test_tree_of_the_test_scheme(sections):
    assert outline(sections) == [
        "aspect GROUP | Aspect",
        "aspect.color WEIGHTED_CHOICE | Couleur des tiges",
        "aspect.color.other TEXT <other> | None",
        "aspect.height RANGE | Hauteur",
        "aspect.index RANGE | Indice",
        "aspect.photo PHOTO | Photo",
        "aspect.hairy WEIGHTED_CHOICE | Poils",
        "aspect.hairy.yes GROUP <yes> | None",
        "aspect.hairy.yes.length WEIGHTED_CHOICE | Longueur des poils",
        "aspect.hairy.yes.density WEIGHTED_CHOICE | None",
        "aspect.leaves LIST | Feuilles",
        "aspect.leaves[].position WEIGHTED_CHOICE | Position",
        "aspect.leaves[].size RANGE | Taille des feuilles",
        "aspect.leaves[].color WEIGHTED_CHOICE | Couleur des feuilles",
        "aspect.leaves[].color.other TEXT <other> | None",
        "aspect.buds WEIGHTED_CHOICE | Bourgeons",
        "aspect.buds.some LIST <some> | None",
        "aspect.buds.some[].name TAXON_NAME | Nom",
        "aspect.buds.some[].size RANGE | Taille des bourgeons",
        "aspect.flowering MULTIPLE_CHOICE | Floraison",
        "aspect.shape WEIGHTED_CHOICE | Forme",
        "aspect.shape.lobed WEIGHTED_CHOICE <lobed> | None",
        "culture SINGLE_CHOICE | Culture",
        "culture.yes GROUP <yes> | Conditions de culture",
        "culture.yes.watered WEIGHTED_CHOICE | Arrosée",
        "culture.yes.remark TEXT | Remarque",
        "culture.yes.title TEXT | Titre",
        "notes GROUP | Notes",
        "notes.risk WEIGHTED_CHOICE | Risque",
        "notes.risk.no TEXT <no> | Pourquoi aucun risque",
    ]


def test_sections_keep_the_order_of_the_plant_definition(sections):
    assert [(node["key"], node["type"]) for node in sections] == [
        ("aspect", "GROUP"),
        ("culture", "FIELD"),
        ("notes", "GROUP"),
    ]


def test_one_key_has_a_label_for_each_position(nodes):
    assert nodes["aspect.color"]["label"] == "Couleur des tiges"
    assert nodes["aspect.leaves[].color"]["label"] == "Couleur des feuilles"


def test_one_option_key_has_a_label_for_each_field(nodes):
    assert nodes["culture"]["options"][0] == {"key": "yes", "label": "oui", "help": None, "defaultWeight": None}
    assert nodes["aspect.hairy"]["options"][0]["label"] == "poilue"


def test_variable_of_the_nearest_node_wins(nodes):
    assert nodes["aspect.leaves[].size"]["label"] == "Taille des feuilles"
    assert nodes["aspect.leaves[].size"]["help"] == "Mesurez plusieurs feuilles."


def test_variable_set_on_an_option_holds_for_the_node_it_opens(nodes):
    assert nodes["aspect.buds.some[].size"]["label"] == "Taille des bourgeons"


def test_variable_in_an_input_hint(nodes):
    assert nodes["culture.yes.remark"]["placeholder"] == "ex : arrosée le soir"


def test_variable_that_no_node_sets_is_left_as_written():
    sections = expand(parse_files({"plant.scheme": 'plant := { [@fr "Taille des $things"] size: text };'}))

    assert sections[0]["label"] == "Taille des $things"


def test_annotation_of_the_field_wins_over_the_definition(nodes):
    assert nodes["aspect"]["label"] == "Aspect"
    assert nodes["culture.yes"]["label"] == "Conditions de culture"


def test_last_annotation_of_a_list_wins():
    sections = expand(
        parse_files(
            {
                "plant.scheme": """
                plant := {
                  [@var-fr "things" "tiges"]
                  [@fr "Présence de $things"]
                  [@var-fr "things" "latex"]
                  latex: [ yes (detail) [@fr "premier"] [@fr "second" "aide"] | no ];
                };
                [@fr "Couleur des $things"]
                detail := text;
                """
            }
        )
    )
    nodes = nodes_by_path(sections)

    assert nodes["latex"]["label"] == "Présence de latex"
    assert nodes["latex"]["options"][0] == {"key": "yes", "label": "second", "help": "aide", "defaultWeight": None}
    assert nodes["latex.yes"]["label"] == "Couleur des latex"


def test_texts_are_trimmed():
    sections = expand(parse_files({"plant.scheme": 'plant := { [@fr " Size " " Help "] size: [ a [@fr " A "] ] };'}))

    assert (sections[0]["label"], sections[0]["help"]) == ("Size", "Help")
    assert sections[0]["options"][0]["label"] == "A"


def test_choice_field(nodes):
    color = nodes["aspect.color"]

    assert color["kind"] == "WEIGHTED_CHOICE"
    assert color["options"] == [
        {"key": "green", "label": "vert", "help": None, "defaultWeight": None},
        {"key": "brown", "label": "brun", "help": None, "defaultWeight": 1},
        {"key": "other", "label": "autre", "help": None, "defaultWeight": None},
    ]
    assert [child["path"] for child in color["children"]] == ["aspect.color.other"]


def test_choice_prefixes(nodes):
    assert nodes["aspect.hairy"]["kind"] == "WEIGHTED_CHOICE"
    assert nodes["aspect.buds"]["kind"] == "WEIGHTED_CHOICE"
    assert nodes["aspect.flowering"]["kind"] == "MULTIPLE_CHOICE"
    assert nodes["culture"]["kind"] == "SINGLE_CHOICE"
    assert nodes["culture.yes.watered"]["kind"] == "WEIGHTED_CHOICE"


def test_option_without_label_takes_the_label_of_the_node_it_opens():
    sections = expand(
        parse_files({"plant.scheme": 'plant := { count: [ 1 | 2 (detail) ] };\n[@fr "Détail"] detail := text;'})
    )

    assert [option["label"] for option in sections[0]["options"]] == [None, "Détail"]


def test_node_opened_by_an_option(nodes):
    assert nodes["notes.risk.no"] == {
        "key": "no",
        "path": "notes.risk.no",
        "type": "FIELD",
        "openedBy": "no",
        "label": "Pourquoi aucun risque",
        "help": None,
        "identifiesItem": False,
        "kind": "TEXT",
        "maxLength": None,
        "markdown": True,
        "placeholder": None,
        "children": [],
    }
    assert nodes["aspect.hairy.yes"]["type"] == "GROUP"
    assert [child["key"] for child in nodes["aspect.hairy.yes"]["children"]] == ["length", "density"]
    assert nodes["aspect.shape.lobed"]["openedBy"] == "lobed"
    assert [option["key"] for option in nodes["aspect.shape.lobed"]["options"]] == ["shallow", "deep"]


def test_range_units_and_limits(nodes):
    height = nodes["aspect.height"]
    index = nodes["aspect.index"]

    assert (height["unit"], height["min"], height["max"]) == ("cm", 10, 400)
    assert (index["unit"], index["min"], index["max"]) == (None, 1, 9)
    assert nodes["aspect.leaves[].size"]["unit"] == "mm"


def test_text_limits(nodes):
    remark = nodes["culture.yes.remark"]
    title = nodes["culture.yes.title"]

    assert (remark["maxLength"], remark["markdown"], remark["help"]) == (70, True, "Une phrase.")
    assert (title["maxLength"], title["markdown"], title["placeholder"]) == (40, False, None)


def test_list_and_the_fields_that_identify_its_items(nodes):
    leaves = nodes["aspect.leaves"]

    assert (leaves["type"], leaves["label"], leaves["itemLabel"]) == ("LIST", "Feuilles", "Feuille")
    assert [child["path"] for child in leaves["children"]] == [
        "aspect.leaves[].position",
        "aspect.leaves[].size",
        "aspect.leaves[].color",
    ]
    assert [child["identifiesItem"] for child in leaves["children"]] == [True, False, False]


def test_list_opened_by_an_option(nodes):
    buds = nodes["aspect.buds.some"]

    assert (buds["type"], buds["openedBy"], buds["label"], buds["itemLabel"]) == ("LIST", "some", None, "Bourgeon")
    assert nodes["aspect.buds.some[].name"]["kind"] == "TAXON_NAME"
    assert nodes["aspect.buds.some[].name"]["identifiesItem"] is True


def test_photo_field(nodes):
    assert nodes["aspect.photo"]["kind"] == "PHOTO"


def expand_one(source: str) -> list[dict]:
    return expand(parse_files({"plant.scheme": source}))


@pytest.mark.parametrize(
    ("source", "line", "message"),
    [
        ("plant := {\n  size: text;\n  missing;\n};", 3, "unknown definition 'missing'"),
        ("plant := {\n  size: [ a (missing) ];\n};", 2, "unknown definition 'missing'"),
        ("plant := {\n  $missing;\n};", 2, "unknown definition 'missing'"),
        ("plant := { a: text };\nplant := { b: text };", 2, "definition 'plant' already defined at plant.scheme:1"),
        ('plant := {\n  [@en "Size"]\n  size: text;\n};', 2, "unknown annotation '@en'"),
        ("plant := {\n  size: text;\n  size: image;\n};", 3, "field 'size' already defined at plant.scheme:2"),
        ("plant := {\n  size: [ a | b |\n a ];\n};", 3, "option 'a' already defined at plant.scheme:2"),
        ("plant := {\n  leaves: !text;\n};", 2, "the items of the list 'leaves' are not a record"),
        ("plant := {\n  [@key]\n  part: { a: text };\n};", 3, "'@key' marks 'part', which is not a field"),
        ("plant := {\n  a;\n};\na := b;\nb := a;", 5, "definition 'a' refers to itself"),
        ("plant := {\n  $block;\n};\nblock := { $block };", 4, "definition 'block' inlines itself"),
        ("plant := {\n  size: [ $block ];\n};\nblock := { a: text };", 2, "'$block' in a choice is not a choice"),
        ("plant := {\n  $block;\n};\nblock := [ a ];", 2, "'$block' in a record is not a record"),
        ('plant := {\n  [@maxchar "many"]\n  size: text;\n};', 2, "'@maxchar' takes one number"),
        ("plant := text;", 1, "definition 'plant' is not a record"),
        ("other := text;", 1, "the scheme has no definition 'plant'"),
    ],
)
def test_scheme_that_cannot_be_expanded_names_the_file_and_the_line(source, line, message):
    with pytest.raises(SchemeError) as raised:
        expand_one(source)

    assert str(raised.value) == f"plant.scheme:{line}: {message}"


def test_definition_that_contains_itself_is_refused():
    with pytest.raises(SchemeError) as raised:
        expand_one("plant := {\n  part;\n};\npart := {\n  part;\n};")

    assert "never ends" in str(raised.value)
    assert str(raised.value).startswith("plant.scheme:")


def test_unknown_definition_in_another_file_names_that_file():
    with pytest.raises(SchemeError) as raised:
        expand(parse_files({"plant.scheme": "plant := { part };", "part.scheme": "\n\npart := { missing };"}))

    assert str(raised.value) == "part.scheme:3: unknown definition 'missing'"
