package org.plantaludum.base.web.integration.taxon

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.assertVariesByLanguage
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient

/** `GET /api/v1/taxons/{id}/vernacular-names`. */
class TaxonVernacularNamesTest : BaseWebTest() {

  @Autowired
  private lateinit var jdbcClient: JdbcClient

  private val user by lazy { tokenFor("token-taxon-names", subject = "taxon-names-0001", roles = listOf("USER")) }

  private fun insertTaxon(id: String) {
    jdbcClient.sql(
      "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
        "values (:id, 'Tvnames alpha L.', 'Tvnames alpha', 'species', 'accepted') on conflict (id) do nothing",
    ).param("id", id).update()
  }

  private fun insertName(taxonId: String, language: String, name: String, preferred: Boolean = false) {
    jdbcClient.sql(
      "insert into taxon_vernacular_name (taxon_id, language, name, preferred) " +
        "values (:id, :language, :name, :preferred) on conflict do nothing",
    ).param("id", taxonId).param("language", language).param("name", name).param("preferred", preferred).update()
  }

  private fun names(id: String, acceptLanguage: String? = null, token: String? = null): JsonPath =
    get("/api/v1/taxons/$id/vernacular-names", token, acceptLanguage).then().statusCode(200).extract().jsonPath()

  private fun JsonPath.languages(): List<String> = getList("groups.language")

  @Test
  fun `names are grouped by language with their preferred flag`() {
    insertTaxon("960001")
    insertName("960001", "fra", "Ponceau")
    insertName("960001", "fra", "Coquelicot", preferred = true)
    insertName("960001", "eng", "Common poppy")

    val json = names("960001", acceptLanguage = "fr")

    assertThat(json.getString("taxonId")).isEqualTo("960001")
    assertThat(json.languages()).containsExactly("fr", "en")
    assertThat(json.getList<Map<String, Any>>("groups[0].names")).containsExactly(
      mapOf("name" to "Coquelicot", "preferred" to true),
      mapOf("name" to "Ponceau", "preferred" to false),
    )
    assertThat(json.getList<Map<String, Any>>("groups[1].names")).containsExactly(
      mapOf("name" to "Common poppy", "preferred" to false),
    )
    assertThat(json.getMap<String, Any>("").keys).containsExactlyInAnyOrder("taxonId", "groups")
  }

  @Test
  fun `a name of undetermined language is not served`() {
    insertTaxon("960002")
    insertName("960002", "deu", "Klatschmohn")
    insertName("960002", "und", "Mystery poppy")

    assertThat(names("960002").languages()).containsExactly("de")
  }

  @Test
  fun `a taxon without any name answers 200 with no group`() {
    insertTaxon("960003")

    assertThat(names("960003").getList<Any>("groups")).isEmpty()
  }

  @Test
  fun `groups follow the requested languages, then English, then the language code`() {
    insertTaxon("960004")
    insertName("960004", "fra", "Coquelicot")
    insertName("960004", "eng", "Common poppy")
    insertName("960004", "deu", "Klatschmohn")
    insertName("960004", "nrf", "Roselle")

    assertThat(names("960004", acceptLanguage = "de").languages()).containsExactly("de", "en", "fr", "nrf")
    assertThat(names("960004", acceptLanguage = "fr-CH, de;q=0.5").languages()).containsExactly("fr", "de", "en", "nrf")
  }

  @Test
  fun `in a language the preferred name comes first, then alphabetical order with accents folded`() {
    insertTaxon("960005")
    insertName("960005", "fra", "Pavot")
    insertName("960005", "fra", "Éclair")
    insertName("960005", "fra", "Coquelicot", preferred = true)

    assertThat(names("960005", acceptLanguage = "fr").getList<String>("groups[0].names.name"))
      .containsExactly("Coquelicot", "Éclair", "Pavot")
  }

  @Test
  fun `a bad header never fails the read, and the groups start with English`() {
    insertTaxon("960006")
    insertName("960006", "fra", "Coquelicot")
    insertName("960006", "eng", "Common poppy")
    insertName("960006", "deu", "Klatschmohn")

    listOf(";;;", "!!!", "fr;q=abc", null).forEach { header ->
      assertThat(names("960006", acceptLanguage = header).languages(), name = "header $header").containsExactly("en", "de", "fr")
    }
  }

  @Test
  fun `the names vary by language`() {
    insertTaxon("960007")
    insertName("960007", "fra", "Coquelicot")
    insertTaxon("960008")

    get("/api/v1/taxons/960007/vernacular-names").then().statusCode(200).extract().response().assertVariesByLanguage()
    get("/api/v1/taxons/960008/vernacular-names").then().statusCode(200).extract().response().assertVariesByLanguage()
  }

  @Test
  fun `the names are public and the same for every caller, and an expired token answers 401`() {
    insertTaxon("960009")
    insertName("960009", "fra", "Coquelicot", preferred = true)
    val path = "/api/v1/taxons/960009/vernacular-names"

    val anonymous = get(path).then().statusCode(200).extract().asString()

    assertThat(anonymous.contains("Coquelicot")).isEqualTo(true)
    assertThat(get(path, user).then().statusCode(200).extract().asString()).isEqualTo(anonymous)
    assertThat(get(path, tokenFor("token-taxon-names-no-role")).then().statusCode(200).extract().asString()).isEqualTo(anonymous)
    get(path, expiredTokenFor("token-taxon-names-expired", roles = listOf("USER"))).then().statusCode(401)
    get(path, "token-taxon-names-unknown").then().statusCode(401)
  }

  @Test
  fun `an id that no taxon has, or that cannot be a taxon id, answers 404 TAXON_NOT_FOUND`() {
    listOf("969999", "not_an_id", "x".repeat(60)).forEach { id ->
      listOf(null, user).forEach { token ->
        val response = get("/api/v1/taxons/$id/vernacular-names", token).then().extract()

        assertThat(response.statusCode(), name = "id $id").isEqualTo(404)
        assertThat(response.jsonPath().getString("code")).isEqualTo("TAXON_NOT_FOUND")
      }
    }
  }
}
