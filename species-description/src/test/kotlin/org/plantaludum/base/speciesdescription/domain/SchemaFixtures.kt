package org.plantaludum.base.speciesdescription.domain

import java.math.BigDecimal
import java.time.Instant

internal const val TEST_COMMIT = "580e655ddcb1a9e04f72f5ff9d860448e25a4803"

internal val TEST_VERSION = SchemaVersion(
    repository = "https://example.org/botascopia/model.git",
    ref = "production",
    commit = TEST_COMMIT,
    committedAt = Instant.parse("2026-12-02T15:17:12Z"),
)

private fun String.lastKey(): String = substringAfterLast('.')

internal fun group(path: String, vararg children: SchemaNode, openedBy: String? = null): SchemaNode =
    SchemaNode.Group(SchemaPath(path), path.lastKey(), openedBy, children.toList())

internal fun list(path: String, vararg children: SchemaNode, openedBy: String? = null): SchemaNode =
    SchemaNode.RepeatableList(SchemaPath(path), path.lastKey(), openedBy, children.toList())

internal fun field(
    path: String,
    definition: FieldDefinition,
    vararg children: SchemaNode,
    openedBy: String? = null,
    identifiesItem: Boolean = false,
): SchemaNode.Field = SchemaNode.Field(SchemaPath(path), path.lastKey(), openedBy, children.toList(), definition, identifiesItem)

internal fun weighted(vararg keys: String) = choice(FieldDefinition.Choice.Mode.WEIGHTED, *keys)
internal fun multiple(vararg keys: String) = choice(FieldDefinition.Choice.Mode.MULTIPLE, *keys)
internal fun single(vararg keys: String) = choice(FieldDefinition.Choice.Mode.SINGLE, *keys)

private fun choice(mode: FieldDefinition.Choice.Mode, vararg keys: String) =
    FieldDefinition.Choice(mode, keys.map { FieldOption(it, null) })

internal fun range(unit: String? = null, min: String? = null, max: String? = null) =
    FieldDefinition.Range(unit, min?.let(::BigDecimal), max?.let(::BigDecimal))

/**
 * A small schema with every construct: groups, two lists, an option that opens a field, an option
 * that opens a list, and one field of each kind. `src/test/resources/botascopia/schema.json` is
 * the same schema as a schema file.
 */
internal fun testSections(): List<SchemaNode> = listOf(
    group(
        "morphology",
        group(
            "morphology.life-mode",
            field("morphology.life-mode.milieu", weighted("terrestrial", "aquatic", "epiphyte")),
            field(
                "morphology.life-mode.dev-type",
                weighted("annual", "biennial", "perennial"),
                field("morphology.life-mode.dev-type.perennial", single("short", "long"), openedBy = "perennial"),
            ),
        ),
        group(
            "morphology.outlook",
            field("morphology.outlook.maximal-height", range(unit = "cm")),
            group("morphology.outlook.illustration", field("morphology.outlook.illustration.photo", FieldDefinition.Photo)),
        ),
        group(
            "morphology.vegetative",
            list(
                "morphology.vegetative.buds",
                field("morphology.vegetative.buds[].bud-length", range(unit = "mm")),
                field("morphology.vegetative.buds[].shape", multiple("round", "pointed")),
            ),
        ),
    ),
    group("ecology", group("ecology.eive", field("ecology.eive.light", range(min = "1", max = "10")))),
    group(
        "properties",
        field("properties.anecdote", FieldDefinition.Text(maxLength = 150, markdown = true)),
        field(
            "properties.human-toxicity",
            FieldDefinition.Choice(
                FieldDefinition.Choice.Mode.WEIGHTED,
                listOf(FieldOption("yes", null), FieldOption("no", BigDecimal("1"))),
            ),
        ),
    ),
    group(
        "not-confuse",
        field(
            "not-confuse.confusion-threat",
            weighted("yes", "no"),
            list(
                "not-confuse.confusion-threat.yes",
                field("not-confuse.confusion-threat.yes[].name", FieldDefinition.TaxonName, identifiesItem = true),
                field("not-confuse.confusion-threat.yes[].description", FieldDefinition.Text(maxLength = null, markdown = false)),
                openedBy = "yes",
            ),
        ),
    ),
)

internal fun testSchema(version: SchemaVersion = TEST_VERSION, sections: List<SchemaNode> = testSections()) =
    DescriptionSchema(version, sections)

internal fun label(path: String, text: String, option: String? = null, kind: LabelKind = LabelKind.LABEL, language: String = "fra") =
    SchemaLabel(LabelPosition(SchemaPath(path), option), kind, language, text)

/** The French texts of [testSections], as the schema file holds them. */
internal fun testLabels(): List<SchemaLabel> = listOf(
    label("morphology", "Morphologie"),
    label("morphology.life-mode", "Mode de vie"),
    label("morphology.life-mode.milieu", "Milieu de vie"),
    label("morphology.life-mode.milieu", "Où vit la plante", kind = LabelKind.HELP),
    label("morphology.life-mode.milieu", "terrestre", option = "terrestrial"),
    label("morphology.life-mode.milieu", "aquatique", option = "aquatic"),
    label("morphology.life-mode.milieu", "épiphyte", option = "epiphyte"),
    label("morphology.life-mode.dev-type", "Type de développement"),
    label("morphology.life-mode.dev-type", "annuelle", option = "annual"),
    label("morphology.life-mode.dev-type", "bisannuelle", option = "biennial"),
    label("morphology.life-mode.dev-type", "vivace", option = "perennial"),
    label("morphology.life-mode.dev-type", "vit plus de deux ans", option = "perennial", kind = LabelKind.HELP),
    label("morphology.life-mode.dev-type.perennial", "Durée de vie"),
    label("morphology.life-mode.dev-type.perennial", "courte", option = "short"),
    label("morphology.life-mode.dev-type.perennial", "longue", option = "long"),
    label("morphology.outlook", "Aspect général"),
    label("morphology.outlook.maximal-height", "Hauteur maximale"),
    label("morphology.outlook.illustration", "Illustration"),
    label("morphology.outlook.illustration.photo", "Photo"),
    label("morphology.vegetative", "Appareil végétatif"),
    label("morphology.vegetative.buds", "Bourgeons"),
    label("morphology.vegetative.buds[]", "Bourgeon"),
    label("morphology.vegetative.buds[]", "Un type de bourgeon", kind = LabelKind.HELP),
    label("morphology.vegetative.buds[].bud-length", "Longueur du bourgeon"),
    label("morphology.vegetative.buds[].shape", "Forme"),
    label("morphology.vegetative.buds[].shape", "ronde", option = "round"),
    label("morphology.vegetative.buds[].shape", "pointue", option = "pointed"),
    label("ecology", "Écologie"),
    label("ecology.eive", "Valeurs indicatrices"),
    label("ecology.eive.light", "EIVE-Lumière"),
    label("properties", "Propriétés"),
    label("properties.anecdote", "Anecdote"),
    label("properties.anecdote", "Ranunculus signifie « petite grenouille »", kind = LabelKind.PLACEHOLDER),
    label("properties.human-toxicity", "Toxicité pour l'humain"),
    label("properties.human-toxicity", "oui", option = "yes"),
    label("properties.human-toxicity", "non", option = "no"),
    label("not-confuse", "Ne pas confondre"),
    label("not-confuse.confusion-threat", "Risque de confusion"),
    label("not-confuse.confusion-threat", "confusion possible avec une (ou plusieurs) autre(s) espèce(s)", option = "yes"),
    label("not-confuse.confusion-threat", "aucune confusion", option = "no"),
    label("not-confuse.confusion-threat.yes[]", "Confusion possible avec"),
    label("not-confuse.confusion-threat.yes[].name", "Nom scientifique"),
    label("not-confuse.confusion-threat.yes[].name", "Vérifiez bien l'orthographe", kind = LabelKind.HELP),
    label("not-confuse.confusion-threat.yes[].name", "Bellis perennis", kind = LabelKind.PLACEHOLDER),
    label("not-confuse.confusion-threat.yes[].description", "Description"),
)

internal fun chosen(vararg options: Pair<String, String>) =
    FieldValue.Choice(options.map { (key, weight) -> ChosenOption(key, BigDecimal(weight)) })

internal fun rangeValue(min: String, max: String = min) = FieldValue.Range(BigDecimal(min), BigDecimal(max))
