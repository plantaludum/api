package org.plantaludum.base.speciesdescription.domain

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isLessThan
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class DescriptionSchemaTest {

    private val schema = testSchema()

    @Test
    fun `nodes keep the order of the tree, parents before children`() {
        assertThat(schema.sections.map { it.key }).containsExactly("morphology", "ecology", "properties", "not-confuse")
        assertThat(schema.nodes).hasSize(24)
        assertThat(schema.fields).hasSize(13)
        assertThat(schema.nodes.take(5).map { it.path.value }).containsExactly(
            "morphology",
            "morphology.life-mode",
            "morphology.life-mode.milieu",
            "morphology.life-mode.dev-type",
            "morphology.life-mode.dev-type.perennial",
        )
        assertThat(schema.position(SchemaPath("morphology.life-mode.milieu"))!!)
            .isLessThan(schema.position(SchemaPath("morphology.life-mode.dev-type"))!!)
        assertThat(schema.position(SchemaPath("nowhere"))).isNull()
    }

    @Test
    fun `a field is found by its path, and a group is not a field`() {
        assertThat(schema.field(SchemaPath("morphology.life-mode.milieu"))?.kind).isEqualTo(FieldKind.WEIGHTED_CHOICE)
        assertThat(schema.field(SchemaPath("morphology.life-mode"))).isNull()
        assertThat(schema.node(SchemaPath("morphology.life-mode"))).isNotNull()
    }

    @Test
    fun `an option opens a field or a list, whose path is the path of the choice then the option`() {
        val opened = schema.field(SchemaPath("morphology.life-mode.dev-type"))!!.children.single()
        assertThat(opened.path.value).isEqualTo("morphology.life-mode.dev-type.perennial")
        assertThat(opened.openedBy).isEqualTo("perennial")

        val list = schema.node(SchemaPath("not-confuse.confusion-threat.yes")) as SchemaNode.RepeatableList
        assertThat(list.openedBy).isEqualTo("yes")
        assertThat(list.itemsPath.value).isEqualTo("not-confuse.confusion-threat.yes[]")
        assertThat(list.children.map { it.key }).containsExactly("name", "description")
    }

    @Test
    fun `the schema defines a value of a field with the shape of its kind and options of the field`() {
        assertThat(schema.defines(SchemaPath("morphology.life-mode.milieu"), chosen("terrestrial" to "1"))).isTrue()
        assertThat(schema.defines(SchemaPath("morphology.life-mode.milieu"), chosen("lunar" to "1"))).isFalse()
        assertThat(schema.defines(SchemaPath("morphology.life-mode.milieu"), FieldValue.Text("terrestrial"))).isFalse()
        assertThat(schema.defines(SchemaPath("morphology.life-mode"), FieldValue.Text("x"))).isFalse()
        assertThat(schema.defines(SchemaPath("nowhere"), FieldValue.Text("x"))).isFalse()
    }

    @Test
    fun `a first schema reports every field and option as added`() {
        assertThat(schema.differencesFrom(null)).isEqualTo(
            SchemaDifferences(fieldsAdded = 13, fieldsRemoved = 0, fieldsKindChanged = 0, optionsAdded = 14, optionsRemoved = 0),
        )
    }

    @Test
    fun `the same schema has no difference`() {
        assertThat(testSchema().differencesFrom(schema)).isEqualTo(SchemaDifferences(0, 0, 0, 0, 0))
    }

    @Test
    fun `added fields, a removed option and a changed kind are counted apart`() {
        val newer = testSchema(
            sections = testSections().map { section ->
                when (section.key) {
                    "ecology" -> group(
                        "ecology",
                        group("ecology.eive", field("ecology.eive.light", FieldDefinition.Text(null, false))),
                        field("ecology.soil", range()),
                        field("ecology.wind", range()),
                        field("ecology.rain", FieldDefinition.Text(null, false)),
                    )
                    "properties" -> group(
                        "properties",
                        field("properties.anecdote", FieldDefinition.Text(maxLength = 150, markdown = true)),
                        field("properties.human-toxicity", weighted("yes")),
                    )
                    else -> section
                }
            },
        )

        assertThat(newer.differencesFrom(schema)).isEqualTo(
            SchemaDifferences(fieldsAdded = 3, fieldsRemoved = 0, fieldsKindChanged = 1, optionsAdded = 0, optionsRemoved = 1),
        )
        assertThat(schema.differencesFrom(newer)).isEqualTo(
            SchemaDifferences(fieldsAdded = 0, fieldsRemoved = 3, fieldsKindChanged = 1, optionsAdded = 1, optionsRemoved = 0),
        )
    }

    @Test
    fun `the options of a removed field are removed options`() {
        val newer = testSchema(sections = testSections().filter { it.key != "properties" })

        assertThat(newer.differencesFrom(schema)).isEqualTo(
            SchemaDifferences(fieldsAdded = 0, fieldsRemoved = 2, fieldsKindChanged = 0, optionsAdded = 0, optionsRemoved = 2),
        )
    }
}
