package org.plantaludum.base.web.integration.speciesdescription

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.restassured.response.Response
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.assertVariesByLanguage

/** `GET /api/v1/taxons/{id}/description`. */
class TaxonDescriptionTest : DescriptionWebTest() {

    private val user by lazy { tokenFor("token-description", subject = "description-0001", roles = listOf("USER")) }
    private val noRole by lazy { tokenFor("token-description-no-role", subject = "description-0002", roles = emptyList()) }

    private val milieu = "morphology.life-mode.milieu"
    private val devType = "morphology.life-mode.dev-type"
    private val buds = "morphology.vegetative.buds"

    private fun description(id: String = species, query: String = "", acceptLanguage: String? = null): Response =
        get("/api/v1/taxons/$id/description$query", user, acceptLanguage).then().statusCode(200).extract().response()

    private fun Response.valuePaths(): List<Any?> = nodes().filter { it["value"] != null }.map { it["path"] }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.value(): Map<String, Any?> = this["value"] as Map<String, Any?>

    @Test
    fun `the description is a tree in the order of the schema, with its version and its counters`() {
        loadSchema()
        importDescriptions()

        val response = description()

        assertThat(response.jsonPath().getString("taxonId")).isEqualTo(species)
        assertThat(response.jsonPath().getString("schemaVersion")).isEqualTo(commit)
        assertThat(response.jsonPath().getInt("filledCount")).isEqualTo(7)
        assertThat(response.jsonPath().getInt("verifiedCount")).isEqualTo(4)
        assertThat(response.jsonPath().getList<String>("sections.key")).containsExactly("morphology", "properties")
        assertThat(response.nodes().map { it["path"] }).containsExactly(
            "morphology",
            "morphology.life-mode", milieu, devType, "$devType.perennial",
            "morphology.outlook", "morphology.outlook.maximal-height",
            "morphology.vegetative", buds, "$buds.type0", "$buds.type0.bud-length", "$buds.type1", "$buds.type1.bud-length",
            "properties", "properties.anecdote",
        )
        assertThat(response.node("morphology")["type"]).isEqualTo("GROUP")
        assertThat(response.node("morphology")["label"]).isEqualTo("Morphologie")
        assertThat(response.node(buds)["type"]).isEqualTo("LIST")
        assertThat(response.node("$buds.type0")["type"]).isEqualTo("ITEM")
        assertThat(response.node("$buds.type0")["label"]).isEqualTo("Bourgeon")
        assertThat(response.node("$devType.perennial")["openedBy"]).isEqualTo("perennial")
    }

    @Test
    fun `a field holds its kind, its value, its sources and its state`() {
        loadSchema()
        importDescriptions()

        val response = description()

        val choice = response.node(devType)
        assertThat(choice["type"]).isEqualTo("FIELD")
        assertThat(choice["key"]).isEqualTo("dev-type")
        assertThat(choice["label"]).isEqualTo("Type de développement")
        assertThat(choice["kind"]).isEqualTo("WEIGHTED_CHOICE")
        assertThat(choice["verified"]).isEqualTo(false)
        assertThat(choice.value()["options"]).isEqualTo(
            listOf(
                mapOf("key" to "annual", "label" to "annuelle", "weight" to 0.5f),
                mapOf("key" to "perennial", "label" to "vivace", "weight" to 0.5f),
            ),
        )
        assertThat(choice["sources"]).isEqualTo(
            listOf(
                mapOf("kind" to "ISBN", "reference" to "9782410013184"),
                mapOf("kind" to "URL", "reference" to "https://flora.test/alba"),
            ),
        )

        val range = response.node("morphology.outlook.maximal-height")
        assertThat(range["kind"]).isEqualTo("RANGE")
        assertThat(range["unit"]).isEqualTo("cm")
        assertThat(range.value()["min"]).isEqualTo(10)
        assertThat(range.value()["max"]).isEqualTo(60)
        assertThat(range["sources"]).isEqualTo(emptyList<Any>())

        val text = response.node("properties.anecdote")
        assertThat(text["kind"]).isEqualTo("TEXT")
        assertThat(text.value()["text"]).isEqualTo("Une anecdote")
        assertThat(text["verified"]).isEqualTo(true)
        assertThat(text["sources"]).isEqualTo(listOf(mapOf("kind" to "OBSERVATION", "reference" to "Obs. pers.")))
    }

    @Test
    fun `a taxon name carries the id of the one taxon of the referential that has this canonical name, else null`() {
        jdbc.update(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) values " +
                "('940004', 'Tdesc twin L.', 'Tdesc twin', 'species', 'accepted'), " +
                "('940005', 'Tdesc twin Mill.', 'Tdesc twin', 'species', 'accepted') on conflict do nothing",
        )
        val lookAlikes = "not-confuse.confusion-threat"
        loadSchema()
        importDescriptions(
            listOf(
                "Tdesc alba L.,$lookAlikes,[yes:1],,false",
                "Tdesc alba L.,$lookAlikes.yes.type0.name,\"\"\"Tdesc nigra\"\"\",,false",
                "Tdesc alba L.,$lookAlikes.yes.type1.name,\"\"\"Tdesc gr. nigra\"\"\",,false",
                "Tdesc alba L.,$lookAlikes.yes.type2.name,\"\"\"Tdesc twin\"\"\",,false",
            ),
        )

        listOf(user, null).forEach { token ->
            val response = get("/api/v1/taxons/$species/description", token).then().statusCode(200).extract().response()

            val found = response.node("$lookAlikes.yes.type0.name")
            assertThat(found["kind"]).isEqualTo("TAXON_NAME")
            assertThat(found.value()["name"]).isEqualTo("Tdesc nigra")
            assertThat(found.value()["taxonId"]).isEqualTo(undescribed)
            val unknown = response.node("$lookAlikes.yes.type1.name").value()
            assertThat(unknown["name"]).isEqualTo("Tdesc gr. nigra")
            assertThat(unknown.containsKey("taxonId")).isEqualTo(true)
            assertThat(unknown["taxonId"]).isNull()
            val shared = response.node("$lookAlikes.yes.type2.name").value()
            assertThat(shared["name"]).isEqualTo("Tdesc twin")
            assertThat(shared["taxonId"]).isNull()
        }
    }

    @Test
    fun `a taxon of another rank has its own description`() {
        loadSchema()
        importDescriptions()

        val response = description(family)

        assertThat(response.jsonPath().getInt("filledCount")).isEqualTo(1)
        assertThat(response.valuePaths()).containsExactly(milieu)
        assertThat(response.node(milieu).value()["options"]).isEqualTo(listOf(mapOf("key" to "aquatic", "label" to "aquatique", "weight" to 1)))
    }

    @Test
    fun `the three values of the verification filter keep their values, and the counters stay whole`() {
        loadSchema()
        importDescriptions()

        val all = description(query = "?verification=all")
        val verified = description(query = "?verification=verified")
        val unverified = description(query = "?verification=unverified")

        assertThat(all.valuePaths()).isEqualTo(description().valuePaths())
        assertThat(verified.valuePaths()).containsExactly(milieu, "$devType.perennial", "$buds.type1.bud-length", "properties.anecdote")
        assertThat(verified.node(devType)["value"]).isNull()
        assertThat(unverified.valuePaths()).containsExactly(devType, "morphology.outlook.maximal-height", "$buds.type0.bud-length")
        listOf(all, verified, unverified).forEach { response ->
            assertThat(response.jsonPath().getInt("filledCount")).isEqualTo(7)
            assertThat(response.jsonPath().getInt("verifiedCount")).isEqualTo(4)
        }
    }

    @Test
    fun `another verification value answers 400 INVALID_VERIFICATION_FILTER`() {
        loadSchema()

        val response = get("/api/v1/taxons/$species/description?verification=maybe", user).then().statusCode(400).extract()

        assertThat(response.jsonPath().getString("code")).isEqualTo("INVALID_VERIFICATION_FILTER")
    }

    @Test
    fun `the description is public and the same for every caller, and an invalid token answers 401`() {
        loadSchema()
        importDescriptions()

        val anonymous = get("/api/v1/taxons/$species/description").then().statusCode(200).extract().asString()

        assertThat(anonymous.contains("morphology.life-mode.milieu")).isEqualTo(true)
        assertThat(get("/api/v1/taxons/$species/description", user).then().statusCode(200).extract().asString()).isEqualTo(anonymous)
        assertThat(get("/api/v1/taxons/$species/description", noRole).then().statusCode(200).extract().asString()).isEqualTo(anonymous)
        get("/api/v1/taxons/$species/description", "token-description-unknown").then().statusCode(401)
    }

    @Test
    fun `an id that no taxon has, or that cannot be a taxon id, answers 404 TAXON_NOT_FOUND`() {
        loadSchema()

        listOf("949999", "x".repeat(60), "not an id", "Bellis_perennis!").forEach { id ->
            val response = get("/api/v1/taxons/$id/description", user).then().extract()

            assertThat(response.statusCode(), name = "id $id").isEqualTo(404)
            assertThat(response.jsonPath().getString("code")).isEqualTo("TAXON_NOT_FOUND")
        }
    }

    @Test
    fun `a taxon without a value has an empty description`() {
        loadSchema()
        importDescriptions()

        val response = description(undescribed)

        assertThat(response.jsonPath().getString("schemaVersion")).isEqualTo(commit)
        assertThat(response.jsonPath().getInt("filledCount")).isEqualTo(0)
        assertThat(response.jsonPath().getInt("verifiedCount")).isEqualTo(0)
        assertThat(response.jsonPath().getList<Any>("sections")).isEmpty()
    }

    @Test
    fun `while no schema is loaded a description is empty and has no version`() {
        val response = description()

        assertThat(response.jsonPath().getString("schemaVersion")).isNull()
        assertThat(response.jsonPath().getInt("filledCount")).isEqualTo(0)
        assertThat(response.jsonPath().getList<Any>("sections")).isEmpty()
        get("/api/v1/taxons/949999/description", user).then().statusCode(404)
    }

    @Test
    fun `the description varies by language`() {
        loadSchema()
        importDescriptions()

        description().assertVariesByLanguage()
        description(undescribed).assertVariesByLanguage()
    }

    @Test
    fun `labels are in French unless a requested language has them, and a bad header never fails`() {
        loadSchema()
        importDescriptions()

        listOf(null, "de", "en", "!!!", "fr;q=abc").forEach { header ->
            val response = description(acceptLanguage = header)

            assertThat(response.node(milieu)["label"], name = "header $header").isEqualTo("Milieu de vie")
            assertThat(response.node(milieu).value()["options"]).isEqualTo(listOf(mapOf("key" to "terrestrial", "label" to "terrestre", "weight" to 1)))
        }

        addText(milieu, "eng", "Habitat")
        addText(milieu, "deu", "Lebensraum")

        assertThat(description(acceptLanguage = "en").node(milieu)["label"]).isEqualTo("Habitat")
        assertThat(description(acceptLanguage = "de-CH, en;q=0.5").node(milieu)["label"]).isEqualTo("Lebensraum")
        assertThat(description(acceptLanguage = "es").node(milieu)["label"]).isEqualTo("Habitat")
        assertThat(description(acceptLanguage = "fr").node(milieu)["label"]).isEqualTo("Milieu de vie")
        assertThat(description(acceptLanguage = "de").node("morphology")["label"]).isEqualTo("Morphologie")
    }

    @Test
    fun `a value whose field a newer schema removes is no longer served or counted, and comes back with its field`() {
        loadSchema()
        importDescriptions()
        assertThat(description().valuePaths().last()).isEqualTo("properties.anecdote")

        loadSchemaWithoutProperties()
        val without = description()

        assertThat(without.jsonPath().getString("schemaVersion")).isEqualTo(newerCommit)
        assertThat(without.jsonPath().getInt("filledCount")).isEqualTo(6)
        assertThat(without.jsonPath().getInt("verifiedCount")).isEqualTo(3)
        assertThat(without.jsonPath().getList<String>("sections.key")).containsExactly("morphology")
        assertThat(jdbc.queryForObject("select count(*) from taxon_description_value where path = 'properties.anecdote'", Int::class.java)).isEqualTo(1)

        loadSchema()
        val again = description()

        assertThat(again.jsonPath().getInt("filledCount")).isEqualTo(7)
        assertThat(again.valuePaths().last()).isEqualTo("properties.anecdote")
    }
}
