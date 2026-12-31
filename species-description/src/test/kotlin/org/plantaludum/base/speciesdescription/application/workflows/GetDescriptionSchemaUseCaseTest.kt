package org.plantaludum.base.speciesdescription.application.workflows

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import assertk.assertions.matches
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaNotFoundError
import org.plantaludum.base.speciesdescription.application.port.`in`.DescriptionSchemaRead
import org.plantaludum.base.speciesdescription.application.port.`in`.GetDescriptionSchemaQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.SchemaNodeDtoOut
import org.plantaludum.base.speciesdescription.application.port.`in`.SchemaOptionDtoOut
import org.plantaludum.base.speciesdescription.application.service.CurrentDescriptionSchema
import org.plantaludum.base.speciesdescription.domain.TEST_COMMIT
import org.plantaludum.base.speciesdescription.domain.TEST_VERSION
import org.plantaludum.base.speciesdescription.domain.label
import org.plantaludum.base.speciesdescription.domain.testLabels
import org.plantaludum.base.speciesdescription.domain.testSchema
import org.plantaludum.common.types.LanguagePreference
import java.math.BigDecimal

class GetDescriptionSchemaUseCaseTest {

    private val store = FakeSchemaStore(
        testSchema(),
        testLabels() + listOf(
            label("morphology.life-mode.milieu", "Habitat", language = "eng"),
            label("morphology.life-mode.milieu", "terrestrial", option = "terrestrial", language = "eng"),
        ),
    )
    private val useCase = GetDescriptionSchemaUseCase(CurrentDescriptionSchema(store))

    private fun read(vararg languages: String, knownTags: List<String> = emptyList()): DescriptionSchemaRead =
        runBlocking { useCase.execute(GetDescriptionSchemaQuery(LanguagePreference.of(*languages), knownTags)) }.getOrNull()!!

    private fun schema(vararg languages: String): DescriptionSchemaDtoOut = (read(*languages) as DescriptionSchemaRead.Found).schema

    private fun DescriptionSchemaDtoOut.node(path: String): SchemaNodeDtoOut {
        fun flatten(node: SchemaNodeDtoOut): List<SchemaNodeDtoOut> = listOf(node) + node.children.flatMap(::flatten)
        return sections.flatMap(::flatten).single { it.path == path }
    }

    @Test
    fun `the schema holds its version and its sections in order`() {
        val schema = schema()

        assertThat(schema.version).isEqualTo(TEST_COMMIT)
        assertThat(schema.sourceRef).isEqualTo("production")
        assertThat(schema.committedAt).isEqualTo(TEST_VERSION.committedAt)
        assertThat(schema.sections.map { it.key }).containsExactly("morphology", "ecology", "properties", "not-confuse")
        assertThat(schema.node("morphology.life-mode").children.map { it.path })
            .containsExactly("morphology.life-mode.milieu", "morphology.life-mode.dev-type")
    }

    @Test
    fun `a group holds its label and none of the properties of a field`() {
        assertThat(schema("fra").node("morphology.life-mode").copy(children = emptyList())).isEqualTo(
            SchemaNodeDtoOut(path = "morphology.life-mode", key = "life-mode", type = "GROUP", label = "Mode de vie", help = null, openedBy = null, children = emptyList()),
        )
    }

    @Test
    fun `a choice field holds its kind and its options in order with their texts`() {
        val field = schema("fra").node("morphology.life-mode.dev-type")

        assertThat(field.type).isEqualTo("FIELD")
        assertThat(field.kind).isEqualTo("WEIGHTED_CHOICE")
        assertThat(field.label).isEqualTo("Type de développement")
        assertThat(field.identifiesItem).isEqualTo(false)
        assertThat(field.options).isEqualTo(
            listOf(
                SchemaOptionDtoOut("annual", "annuelle", null, null),
                SchemaOptionDtoOut("biennial", "bisannuelle", null, null),
                SchemaOptionDtoOut("perennial", "vivace", "vit plus de deux ans", null),
            ),
        )
        assertThat(schema("fra").node("properties.human-toxicity").options!!.map { it.defaultWeight }).containsExactly(null, BigDecimal("1"))
        assertThat(schema("fra").node("morphology.vegetative.buds[].shape").kind).isEqualTo("MULTIPLE_CHOICE")
    }

    @Test
    fun `an option opens a field or a list, which says so`() {
        val schema = schema("fra")

        val opened = schema.node("morphology.life-mode.dev-type").children.single()
        assertThat(opened.path).isEqualTo("morphology.life-mode.dev-type.perennial")
        assertThat(opened.openedBy).isEqualTo("perennial")
        assertThat(opened.kind).isEqualTo("SINGLE_CHOICE")

        val list = schema.node("not-confuse.confusion-threat").children.single()
        assertThat(list.type).isEqualTo("LIST")
        assertThat(list.openedBy).isEqualTo("yes")
        assertThat(list.label).isNull()
        assertThat(list.itemLabel).isEqualTo("Confusion possible avec")
        assertThat(list.children.map { it.key }).containsExactly("name", "description")
    }

    @Test
    fun `a list holds the texts of one item and the nodes of one item`() {
        val list = schema("fra").node("morphology.vegetative.buds")

        assertThat(list.type).isEqualTo("LIST")
        assertThat(list.label).isEqualTo("Bourgeons")
        assertThat(list.itemLabel).isEqualTo("Bourgeon")
        assertThat(list.itemHelp).isEqualTo("Un type de bourgeon")
        assertThat(list.kind).isNull()
        assertThat(list.children.map { it.path }).containsExactly("morphology.vegetative.buds[].bud-length", "morphology.vegetative.buds[].shape")
    }

    @Test
    fun `a range holds its unit and its limits`() {
        val schema = schema("fra")

        assertThat(schema.node("morphology.outlook.maximal-height").kind).isEqualTo("RANGE")
        assertThat(schema.node("morphology.outlook.maximal-height").unit).isEqualTo("cm")
        assertThat(schema.node("morphology.outlook.maximal-height").min).isNull()
        assertThat(schema.node("ecology.eive.light").unit).isNull()
        assertThat(schema.node("ecology.eive.light").min).isEqualTo(BigDecimal("1"))
        assertThat(schema.node("ecology.eive.light").max).isEqualTo(BigDecimal("10"))
    }

    @Test
    fun `a text holds its length limit, its markup and its input hint`() {
        val anecdote = schema("fra").node("properties.anecdote")

        assertThat(anecdote.kind).isEqualTo("TEXT")
        assertThat(anecdote.maxLength).isEqualTo(150)
        assertThat(anecdote.markdown).isEqualTo(true)
        assertThat(anecdote.placeholder).isEqualTo("Ranunculus signifie « petite grenouille »")
        assertThat(anecdote.options).isNull()
    }

    @Test
    fun `the field that identifies an item is marked, with its help text and its input hint`() {
        val name = schema("fra").node("not-confuse.confusion-threat.yes[].name")

        assertThat(name.kind).isEqualTo("TAXON_NAME")
        assertThat(name.identifiesItem).isEqualTo(true)
        assertThat(name.help).isEqualTo("Vérifiez bien l'orthographe")
        assertThat(name.placeholder).isEqualTo("Bellis perennis")
        assertThat(schema("fra").node("not-confuse.confusion-threat.yes[].description").identifiesItem).isEqualTo(false)
    }

    @Test
    fun `a photo field is part of the schema`() {
        assertThat(schema("fra").node("morphology.outlook.illustration.photo").kind).isEqualTo("PHOTO")
    }

    @Test
    fun `texts are in the first requested language that has them, else in French`() {
        val english = schema("eng").node("morphology.life-mode.milieu")
        assertThat(english.label).isEqualTo("Habitat")
        assertThat(english.help).isEqualTo("Où vit la plante")
        assertThat(english.options!!.map { it.label }).containsExactly("terrestrial", "aquatique", "épiphyte")

        assertThat(schema("deu", "fra").node("morphology.life-mode.milieu").label).isEqualTo("Milieu de vie")
        assertThat(schema("deu").node("morphology.life-mode").label).isEqualTo("Mode de vie")
    }

    @Test
    fun `the entity tag is the same while nothing changes and differs by language`() {
        val tag = read("fra").entityTag

        assertThat(tag).matches(Regex("[0-9a-f]{32}"))
        assertThat(read("fra").entityTag).isEqualTo(tag)
        assertThat(read("deu").entityTag).isNotEqualTo(tag)
        assertThat(read("deu", "fra").entityTag).isNotEqualTo(read("fra", "deu").entityTag)
    }

    @Test
    fun `a reader that holds the current tag gets no schema`() {
        val tag = read("fra").entityTag

        assertThat(read("fra", knownTags = listOf(tag))).isEqualTo(DescriptionSchemaRead.NotModified(tag))
        assertThat(read("fra", knownTags = listOf("0".repeat(32), tag))).isEqualTo(DescriptionSchemaRead.NotModified(tag))
        assertThat(read("fra", knownTags = listOf("*"))).isEqualTo(DescriptionSchemaRead.NotModified(tag))
    }

    @Test
    fun `a tag of another language or of an earlier schema gets the schema`() {
        val french = read("fra").entityTag

        assertThat(read("deu", knownTags = listOf(french))).isInstanceOf(DescriptionSchemaRead.Found::class)

        runBlocking { store.replaceCurrent(testSchema(TEST_VERSION.copy(commit = "d".repeat(40))), testLabels()) }
        val after = read("fra", knownTags = listOf(french))

        assertThat(after).isInstanceOf(DescriptionSchemaRead.Found::class)
        assertThat(after.entityTag).isNotEqualTo(french)
        assertThat((after as DescriptionSchemaRead.Found).schema.version).isEqualTo("d".repeat(40))
    }

    @Test
    fun `while no schema is loaded the schema is not found`() {
        val error = runBlocking { GetDescriptionSchemaUseCase(CurrentDescriptionSchema(FakeSchemaStore())).execute(GetDescriptionSchemaQuery()) }.leftOrNull()

        assertThat(error!!).isInstanceOf(DescriptionSchemaNotFoundError::class)
        assertThat(error.code).isEqualTo("DESCRIPTION_SCHEMA_NOT_FOUND")
    }
}
