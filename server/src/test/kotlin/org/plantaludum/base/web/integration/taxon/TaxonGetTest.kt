package org.plantaludum.base.web.integration.taxon

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.assertVariesByLanguage
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient

/** `GET /api/v1/taxons/{id}` in the reader's languages. */
class TaxonGetTest : BaseWebTest() {

  @Autowired
  private lateinit var jdbcClient: JdbcClient

  private val user by lazy { tokenFor("token-taxon-get", subject = "taxon-get-0001", roles = listOf("USER")) }

  private fun insertTaxon(id: String, names: Map<String, String>) {
    jdbcClient.sql(
      "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
        "values (:id, 'Tget alpha L.', 'Tget alpha', 'species', 'accepted') on conflict (id) do nothing",
    ).param("id", id).update()
    names.forEach { (language, name) ->
      jdbcClient.sql(
        "insert into taxon_vernacular_name (taxon_id, language, name, preferred) " +
          "values (:id, :language, :name, true) on conflict do nothing",
      ).param("id", id).param("language", language).param("name", name).update()
    }
  }

  private fun name(id: String, header: String?): String? =
    get("/api/v1/taxons/$id", user, header).then().statusCode(200).extract().jsonPath().getString("vernacularName")

  @Test
  fun `codes stored differently from the ones clients send are matched`() {
    insertTaxon("930001", mapOf("nob" to "Valmue", "zho" to "虞美人", "msa" to "Popi", "eng" to "Poppy"))

    assertThat(name("930001", "nb-NO")).isEqualTo("Valmue")
    assertThat(name("930001", "zh-Hans-CN")).isEqualTo("虞美人")
    assertThat(name("930001", "cmn")).isEqualTo("虞美人")
    assertThat(name("930001", "ms-MY")).isEqualTo("Popi")
  }

  @Test
  fun `Norwegian falls back from Bokmal to the macrolanguage`() {
    insertTaxon("930002", mapOf("nor" to "Valmue", "eng" to "Poppy"))

    assertThat(name("930002", "nb-NO")).isEqualTo("Valmue")
  }

  @Test
  fun `an absent or unreadable header gives English, and quality decides between languages`() {
    insertTaxon("930003", mapOf("fra" to "Coquelicot", "deu" to "Klatschmohn", "eng" to "Poppy"))

    listOf(null, "!!!", "*", "it", "fr;q=abc").forEach { header ->
      assertThat(name("930003", header), name = "header $header").isEqualTo("Poppy")
    }
    assertThat(name("930003", "de;q=0.5, fr-CH;q=0.9")).isEqualTo("Coquelicot")
  }

  @Test
  fun `the taxon varies by language`() {
    insertTaxon("930004", emptyMap())

    get("/api/v1/taxons/930004", user).then().statusCode(200).extract().response().assertVariesByLanguage()
  }
}
