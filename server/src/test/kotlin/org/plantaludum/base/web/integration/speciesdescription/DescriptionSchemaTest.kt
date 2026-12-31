package org.plantaludum.base.web.integration.speciesdescription

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import assertk.assertions.matches
import io.restassured.response.Response
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.assertVariesByLanguage

/** `GET /api/v1/description-schema`. */
class DescriptionSchemaTest : DescriptionWebTest() {

    private val user by lazy { tokenFor("token-description-schema", subject = "description-schema-0001", roles = listOf("USER")) }
    private val noRole by lazy { tokenFor("token-description-schema-no-role", subject = "description-schema-0002", roles = emptyList()) }

    private val path = "/api/v1/description-schema"
    private val milieu = "morphology.life-mode.milieu"

    private fun schema(acceptLanguage: String? = null): Response = get(path, user, acceptLanguage).then().statusCode(200).extract().response()

    private fun conditional(tags: String, acceptLanguage: String? = null): Response =
        get(path, user, mapOf("If-None-Match" to tags) + (acceptLanguage?.let { mapOf("Accept-Language" to it) } ?: emptyMap()))

    private fun Response.tag(): String = getHeader("ETag")

    @Test
    fun `while no schema is loaded the schema answers 404 DESCRIPTION_SCHEMA_NOT_FOUND`() {
        val response = get(path, user).then().statusCode(404).extract()

        assertThat(response.jsonPath().getString("code")).isEqualTo("DESCRIPTION_SCHEMA_NOT_FOUND")
    }

    @Test
    fun `the schema holds its version and its tree in the order of the scheme`() {
        loadSchema()

        val response = schema()

        assertThat(response.jsonPath().getString("version")).isEqualTo(commit)
        assertThat(response.jsonPath().getString("sourceRef")).isEqualTo("production")
        assertThat(response.jsonPath().getString("committedAt")).isEqualTo("2026-12-02T15:17:12Z")
        assertThat(response.jsonPath().getList<String>("sections.key")).containsExactly("morphology", "ecology", "properties", "not-confuse")
        assertThat(response.nodes().size).isEqualTo(24)
        assertThat(response.node("morphology.life-mode")["type"]).isEqualTo("GROUP")
        assertThat(response.node("morphology.life-mode")["label"]).isEqualTo("Mode de vie")
    }

    @Test
    fun `a choice field holds its kind and its options with their French labels`() {
        loadSchema()

        val field = schema().node("morphology.life-mode.dev-type")

        assertThat(field["type"]).isEqualTo("FIELD")
        assertThat(field["kind"]).isEqualTo("WEIGHTED_CHOICE")
        assertThat(field["label"]).isEqualTo("Type de développement")
        assertThat(field["options"]).isEqualTo(
            listOf(
                mapOf("key" to "annual", "label" to "annuelle", "help" to null, "defaultWeight" to null),
                mapOf("key" to "biennial", "label" to "bisannuelle", "help" to null, "defaultWeight" to null),
                mapOf("key" to "perennial", "label" to "vivace", "help" to "vit plus de deux ans", "defaultWeight" to null),
            ),
        )
        @Suppress("UNCHECKED_CAST")
        val opened = (field["children"] as List<Map<String, Any?>>).single()
        assertThat(opened["path"]).isEqualTo("morphology.life-mode.dev-type.perennial")
        assertThat(opened["openedBy"]).isEqualTo("perennial")
        assertThat(opened["kind"]).isEqualTo("SINGLE_CHOICE")
    }

    @Test
    fun `fields hold their unit, their limits, their texts and the mark of the field that identifies an item`() {
        loadSchema()

        val response = schema()

        assertThat(response.node("morphology.outlook.maximal-height")["kind"]).isEqualTo("RANGE")
        assertThat(response.node("morphology.outlook.maximal-height")["unit"]).isEqualTo("cm")
        assertThat(response.node("ecology.eive.light")["unit"]).isNull()
        assertThat(response.node("ecology.eive.light")["min"]).isEqualTo(1)
        assertThat(response.node("ecology.eive.light")["max"]).isEqualTo(10)
        assertThat(response.node("properties.anecdote")["kind"]).isEqualTo("TEXT")
        assertThat(response.node("properties.anecdote")["maxLength"]).isEqualTo(150)
        assertThat(response.node("properties.anecdote")["markdown"]).isEqualTo(true)
        assertThat(response.node("properties.anecdote")["placeholder"]).isEqualTo("Ranunculus signifie « petite grenouille »")
        assertThat(response.node(milieu)["help"]).isEqualTo("Où vit la plante")
        assertThat(response.node("properties.human-toxicity")["options"]).isEqualTo(
            listOf(
                mapOf("key" to "yes", "label" to "oui", "help" to null, "defaultWeight" to null),
                mapOf("key" to "no", "label" to "non", "help" to null, "defaultWeight" to 1),
            ),
        )

        val list = response.node("not-confuse.confusion-threat.yes")
        assertThat(list["type"]).isEqualTo("LIST")
        assertThat(list["openedBy"]).isEqualTo("yes")
        assertThat(list["itemLabel"]).isEqualTo("Confusion possible avec")
        assertThat(response.node("not-confuse.confusion-threat.yes[].name")["kind"]).isEqualTo("TAXON_NAME")
        assertThat(response.node("not-confuse.confusion-threat.yes[].name")["identifiesItem"]).isEqualTo(true)
        assertThat(response.node("not-confuse.confusion-threat.yes[].description")["identifiesItem"]).isEqualTo(false)
        assertThat(response.node("morphology.vegetative.buds")["itemHelp"]).isEqualTo("Un type de bourgeon")
        assertThat(response.node("morphology.outlook.illustration.photo")["kind"]).isEqualTo("PHOTO")
    }

    @Test
    fun `the schema carries an ETag, and a request that holds it answers 304 without a body`() {
        loadSchema()
        val tag = schema().tag()

        assertThat(tag).matches(Regex("\"[0-9a-f]{32}\""))
        assertThat(schema().tag()).isEqualTo(tag)
        listOf(tag, "W/$tag", "\"other\", $tag", "*").forEach { held ->
            val response = conditional(held).then().statusCode(304).extract().response()

            assertThat(response.body().asString(), name = "If-None-Match $held").isEmpty()
            assertThat(response.tag()).isEqualTo(tag)
            response.assertVariesByLanguage()
        }
        conditional("\"other\"").then().statusCode(200)
    }

    @Test
    fun `the ETag depends on the requested languages`() {
        loadSchema()
        val french = schema("fr").tag()

        assertThat(schema("de").tag()).isNotEqualTo(french)
        conditional(french, "fr").then().statusCode(304)
        conditional(french, "de").then().statusCode(200)
    }

    @Test
    fun `a load gives the new schema and a new ETag to a request that holds the old one`() {
        loadSchema()
        val before = schema().tag()

        loadSchemaWithoutProperties()
        val response = conditional(before).then().statusCode(200).extract().response()

        assertThat(response.tag()).isNotEqualTo(before)
        assertThat(response.jsonPath().getString("version")).isEqualTo(newerCommit)
        assertThat(response.jsonPath().getList<String>("sections.key")).containsExactly("morphology", "ecology", "not-confuse")
        conditional(response.tag()).then().statusCode(304)
    }

    @Test
    fun `a changed, added or removed text gives a new ETag and is served`() {
        loadSchema()
        val loaded = schema().tag()

        jdbc.update("update description_label set text = 'Milieu' where path = ? and option_key = '' and kind = 'LABEL' and language = 'fra'", milieu)
        val changed = conditional(loaded).then().statusCode(200).extract().response()
        assertThat(changed.tag()).isNotEqualTo(loaded)
        assertThat(changed.node(milieu)["label"]).isEqualTo("Milieu")

        addText(milieu, "eng", "Habitat")
        val added = conditional(changed.tag()).then().statusCode(200).extract().response()
        assertThat(added.tag()).isNotEqualTo(changed.tag())
        assertThat(added.node(milieu)["label"]).isEqualTo("Habitat")

        jdbc.update("delete from description_label where path = ? and language = 'eng'", milieu)
        val removed = conditional(added.tag()).then().statusCode(200).extract().response()
        assertThat(removed.tag()).isNotEqualTo(added.tag())
        assertThat(removed.node(milieu)["label"]).isEqualTo("Milieu")
    }

    @Test
    fun `texts are in the first requested language that has them, else in French`() {
        loadSchema()
        addText(milieu, "eng", "Habitat")
        addText(milieu, "eng", "terrestrial", optionKey = "terrestrial")

        val english = schema("en-GB").node(milieu)
        assertThat(english["label"]).isEqualTo("Habitat")
        assertThat(english["help"]).isEqualTo("Où vit la plante")
        @Suppress("UNCHECKED_CAST")
        assertThat((english["options"] as List<Map<String, Any?>>).map { it["label"] }).containsExactly("terrestrial", "aquatique", "épiphyte")
        assertThat(schema("fr").node(milieu)["label"]).isEqualTo("Milieu de vie")
        assertThat(schema("de").node("morphology")["label"]).isEqualTo("Morphologie")
        assertThat(schema("!!!").node("morphology")["label"]).isEqualTo("Morphologie")
    }

    @Test
    fun `the schema varies by language`() {
        loadSchema()

        schema().assertVariesByLanguage()
    }

    @Test
    fun `the schema is public and the same for every caller, and an invalid token answers 401`() {
        loadSchema()

        val anonymous = get(path).then().statusCode(200).extract()

        assertThat(anonymous.asString().contains("morphology.life-mode.dev-type")).isEqualTo(true)
        assertThat(get(path, user).then().statusCode(200).extract().asString()).isEqualTo(anonymous.asString())
        assertThat(get(path, noRole).then().statusCode(200).extract().header("ETag")).isEqualTo(anonymous.header("ETag"))
        get(path, "token-description-schema-unknown").then().statusCode(401)
    }
}
