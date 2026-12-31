from __future__ import annotations

import re
from dataclasses import dataclass, field

from .errors import Location, SchemeError
from .parser import (
    Annotation,
    Choice,
    Definition,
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
    Value,
)

ROOT_DEFINITION = "plant"

# "?" before a choice says that an answer is optional: the choice keeps its frequencies.
_KINDS = {None: "WEIGHTED_CHOICE", "?": "WEIGHTED_CHOICE", "*": "MULTIPLE_CHOICE", "@": "SINGLE_CHOICE"}

# In the scheme, "ua" marks a range on an arbitrary scale, which has no unit.
_NO_UNIT = "ua"

# Annotations that only serve the Botascopia form and its views.
_IGNORED_ANNOTATIONS = {"icon", "main-image"}

_VARIABLE = re.compile(r"\$([A-Za-z][A-Za-z0-9_]*)")


@dataclass
class _Texts:
    """What the annotations of one node say.

    The annotations nearest to the node are added first and win over the annotations of the
    definitions it refers to. In one list of annotations, the last one wins: the scheme
    overrides an annotation by writing another one after it.
    """

    label: str | None = None
    help: str | None = None
    placeholder: str | None = None
    max_length: int | None = None
    markdown: bool = False
    identifies_item: bool = False
    variables: dict[str, str] = field(default_factory=dict)

    def add(self, annotations: list[Annotation]) -> None:
        for annotation in reversed(annotations):
            arguments = annotation.arguments
            if annotation.name == "fr":
                if not 1 <= len(arguments) <= 2:
                    raise SchemeError(annotation.location, "'@fr' takes a label and an optional help text")
                if self.label is None:
                    self.label = arguments[0]
                    self.help = arguments[1] if len(arguments) == 2 else None
            elif annotation.name == "var-fr":
                if not arguments or len(arguments) % 2 != 0:
                    raise SchemeError(annotation.location, "'@var-fr' takes pairs of a name and a text")
                for name, text in zip(arguments[0::2], arguments[1::2]):
                    self.variables.setdefault(name, text)
            elif annotation.name == "placeholder":
                if len(arguments) != 1:
                    raise SchemeError(annotation.location, "'@placeholder' takes one text")
                if self.placeholder is None:
                    self.placeholder = arguments[0]
            elif annotation.name == "maxchar":
                if len(arguments) != 1 or not arguments[0].isdigit():
                    raise SchemeError(annotation.location, "'@maxchar' takes one number")
                if self.max_length is None:
                    self.max_length = int(arguments[0])
            elif annotation.name == "markdown":
                self.markdown = True
            elif annotation.name == "key":
                self.identifies_item = True
            elif annotation.name not in _IGNORED_ANNOTATIONS:
                raise SchemeError(annotation.location, f"unknown annotation '@{annotation.name}'")


def expand(definitions: list[Definition]) -> list[dict]:
    """The tree of the scheme under the definition `plant`, as the nodes of the schema file."""
    return _Expander(definitions).sections()


class _Expander:
    def __init__(self, definitions: list[Definition]) -> None:
        self._definitions: dict[str, Definition] = {}
        for definition in definitions:
            earlier = self._definitions.get(definition.name)
            if earlier is not None:
                raise SchemeError(
                    definition.location,
                    f"definition '{definition.name}' already defined at {earlier.location}",
                )
            self._definitions[definition.name] = definition
        self._being_expanded: list[str] = []

    def sections(self) -> list[dict]:
        root = self._definitions.get(ROOT_DEFINITION)
        if root is None:
            location = next(iter(self._definitions.values())).location if self._definitions else Location("", 0)
            raise SchemeError(location, f"the scheme has no definition '{ROOT_DEFINITION}'")
        texts = _Texts()
        value = self._resolve(root.value, texts)
        texts.add(root.annotations)
        if not isinstance(value, Record):
            raise SchemeError(root.location, f"definition '{ROOT_DEFINITION}' is not a record")
        return self._children_of_record(value, "", texts.variables)

    def _resolve(self, value: Value, texts: _Texts) -> Value:
        """Follows references down to a value that is not one, collecting the annotations on the way."""
        texts.add(value.annotations)
        seen: list[str] = []
        while isinstance(value, Reference):
            definition = self._definition(value.name, value.location)
            if definition.name in seen:
                raise SchemeError(value.location, f"definition '{definition.name}' refers to itself")
            seen.append(definition.name)
            texts.add(definition.annotations)
            value = definition.value
            texts.add(value.annotations)
        return value

    def _definition(self, name: str, location: Location) -> Definition:
        definition = self._definitions.get(name)
        if definition is None:
            raise SchemeError(location, f"unknown definition '{name}'")
        return definition

    def _node(
        self,
        key: str,
        path: str,
        value: Value,
        site_annotations: list[Annotation],
        inherited_variables: dict[str, str],
        opened_by: str | None,
        location: Location,
    ) -> dict:
        texts = _Texts()
        texts.add(site_annotations)
        value = self._resolve(value, texts)
        variables = {**inherited_variables, **texts.variables}
        node: dict = {
            "key": key,
            "path": path,
            "type": "FIELD",
            "openedBy": opened_by,
            "label": _with_variables(texts.label, variables),
            "help": _with_variables(texts.help, variables),
        }

        if isinstance(value, Repeated):
            item_texts = _Texts()
            item = self._resolve(value.item, item_texts)
            if not isinstance(item, Record):
                raise SchemeError(value.location, f"the items of the list '{path}' are not a record")
            item_variables = {**variables, **item_texts.variables}
            node["type"] = "LIST"
            node["itemLabel"] = _with_variables(item_texts.label, item_variables)
            node["itemHelp"] = _with_variables(item_texts.help, item_variables)
            self._refuse_item_key(texts, path, location)
            node["children"] = self._guarded(
                path, location, lambda: self._children_of_record(item, f"{path}[]", item_variables)
            )
            return node

        if isinstance(value, Record):
            node["type"] = "GROUP"
            self._refuse_item_key(texts, path, location)
            node["children"] = self._guarded(
                path, location, lambda: self._children_of_record(value, path, variables)
            )
            return node

        node["identifiesItem"] = texts.identifies_item
        if isinstance(value, Choice):
            node["kind"] = _KINDS[value.prefix]
            options = [(option, _texts_of(option.annotations)) for option in self._options(value)]
            node["children"] = self._guarded(
                path,
                location,
                lambda: [
                    self._node(
                        option.key,
                        f"{path}.{option.key}",
                        option.opens,
                        [],
                        # The variables set on an option hold for the node it opens.
                        {**variables, **option_texts.variables},
                        option.key,
                        option.location,
                    )
                    for option, option_texts in options
                    if option.opens is not None
                ],
            )
            opened = {child["key"]: child for child in node["children"]}
            node["options"] = [
                _option_node(option, option_texts, variables, opened.get(option.key))
                for option, option_texts in options
            ]
        elif isinstance(value, Range):
            node["kind"] = "RANGE"
            node["unit"] = None if value.unit == _NO_UNIT else value.unit
            node["min"] = value.minimum
            node["max"] = value.maximum
            node["children"] = []
        elif isinstance(value, Text):
            node["kind"] = "TEXT"
            node["maxLength"] = texts.max_length
            node["markdown"] = texts.markdown
            node["placeholder"] = _with_variables(texts.placeholder, variables)
            node["children"] = []
        elif isinstance(value, TaxonName):
            node["kind"] = "TAXON_NAME"
            node["placeholder"] = _with_variables(texts.placeholder, variables)
            node["children"] = []
        elif isinstance(value, Image):
            node["kind"] = "PHOTO"
            node["children"] = []
        else:
            raise SchemeError(value.location, f"unknown value for '{path}'")
        return node

    def _guarded(self, path: str, location: Location, children):
        """Stops a scheme whose definitions contain themselves, which has no finite tree."""
        if len(self._being_expanded) > 200:
            raise SchemeError(location, f"the tree under '{self._being_expanded[0]}' never ends")
        self._being_expanded.append(path)
        try:
            return children()
        finally:
            self._being_expanded.pop()

    def _children_of_record(self, record: Record, parent_path: str, variables: dict[str, str]) -> list[dict]:
        children = []
        keys: dict[str, Location] = {}
        for record_field in self._fields(record, []):
            if record_field.key in keys:
                raise SchemeError(
                    record_field.location,
                    f"field '{record_field.key}' already defined at {keys[record_field.key]}",
                )
            keys[record_field.key] = record_field.location
            path = f"{parent_path}.{record_field.key}" if parent_path else record_field.key
            children.append(
                self._node(
                    record_field.key,
                    path,
                    record_field.value,
                    record_field.annotations,
                    variables,
                    None,
                    record_field.location,
                )
            )
        return children

    def _fields(self, record: Record, inlined: list[str]) -> list[Field]:
        fields: list[Field] = []
        for entry in record.fields:
            if isinstance(entry, Inline):
                target = self._inlined(entry, inlined)
                if not isinstance(target, Record):
                    raise SchemeError(entry.location, f"'${entry.name}' in a record is not a record")
                fields.extend(self._fields(target, [*inlined, entry.name]))
            else:
                fields.append(entry)
        return fields

    def _options(self, choice: Choice, inlined: list[str] | None = None) -> list[Option]:
        inlined = inlined or []
        options: list[Option] = []
        for entry in choice.options:
            if isinstance(entry, Inline):
                target = self._inlined(entry, inlined)
                if not isinstance(target, Choice):
                    raise SchemeError(entry.location, f"'${entry.name}' in a choice is not a choice")
                options.extend(self._options(target, [*inlined, entry.name]))
            else:
                options.append(entry)
        if not inlined:
            keys: dict[str, Location] = {}
            for option in options:
                if option.key in keys:
                    raise SchemeError(
                        option.location, f"option '{option.key}' already defined at {keys[option.key]}"
                    )
                keys[option.key] = option.location
        return options

    def _inlined(self, entry: Inline, inlined: list[str]) -> Value:
        if entry.name in inlined:
            raise SchemeError(entry.location, f"definition '{entry.name}' inlines itself")
        # Only the fields or the options are taken: the annotations of the inlined definition
        # describe that definition, not the place that borrows from it.
        return self._resolve(self._definition(entry.name, entry.location).value, _Texts())

    @staticmethod
    def _refuse_item_key(texts: _Texts, path: str, location: Location) -> None:
        if texts.identifies_item:
            raise SchemeError(location, f"'@key' marks '{path}', which is not a field")


def _texts_of(annotations: list[Annotation]) -> _Texts:
    texts = _Texts()
    texts.add(annotations)
    return texts


def _option_node(option: Option, texts: _Texts, variables: dict[str, str], opened: dict | None) -> dict:
    label = _with_variables(texts.label, variables)
    help_text = _with_variables(texts.help, variables)
    if label is None and opened is not None:
        # Botascopia names an option without a label after the node it opens.
        label, help_text = opened["label"], opened["help"]
    return {
        "key": option.key,
        "label": label,
        "help": help_text,
        "defaultWeight": option.default_weight,
    }


def _with_variables(text: str | None, variables: dict[str, str]) -> str | None:
    if text is None:
        return None
    return _VARIABLE.sub(lambda match: variables.get(match.group(1), match.group()), text).strip()
