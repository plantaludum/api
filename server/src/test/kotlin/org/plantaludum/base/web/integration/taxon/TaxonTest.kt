package org.plantaludum.base.web.integration.taxon

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient

class TaxonTest : BaseWebTest() {

  @Autowired
  private lateinit var jdbcClient: JdbcClient

  private fun insertTaxon(id: String) {
    jdbcClient.sql(
      "insert into taxon (id, scientific_name_full, scientific_name_canonical, scientific_name_authorship, rank, status, kingdom, family) " +
        "values (:id, 'Papaver rhoeas L.', 'Papaver rhoeas', 'L.', 'species', 'accepted', 'Plantae', 'Papaveraceae')",
    ).param("id", id).update()
  }

  private fun taxonCount(id: String): Long =
    jdbcClient.sql("select count(*) from taxon where id = :id").param("id", id).query(Long::class.java).single()

  @Test
  fun `no role can add a taxon, the registration route is gone`() {
    val body = mapOf(
      "id" to "TT50",
      "scientificName" to mapOf("full" to "Papaver rhoeas L.", "canonical" to "Papaver rhoeas", "authorship" to "L."),
      "rank" to "species",
      "classification" to mapOf("kingdom" to "Plantae", "family" to "Papaveraceae"),
    )

    post("/api/v1/taxons", body, tokenFor("token-admin", roles = listOf("ADMIN"))).then().statusCode(404)
    post("/api/v1/taxons", body, tokenFor("token-user", roles = listOf("USER"))).then().statusCode(404)
    post("/api/v1/taxons", body).then().statusCode(401)

    assertThat(taxonCount("TT50")).isEqualTo(0L)
  }

  @Test
  fun `a taxon of the referential can be fetched by id`() {
    insertTaxon("TT51")

    val response = get("/api/v1/taxons/TT51", tokenFor("token-user-2", roles = listOf("USER")))
      .then()
      .statusCode(200)
      .extract()

    assertThat(response.jsonPath().getString("id")).isEqualTo("TT51")
    assertThat(response.jsonPath().getString("scientificName")).isEqualTo("Papaver rhoeas L.")
    assertThat(response.jsonPath().getString("canonicalName")).isEqualTo("Papaver rhoeas")
    assertThat(response.jsonPath().getString("classification.family")).isEqualTo("Papaveraceae")
    assertThat(response.jsonPath().getMap<String, Any>("").containsKey("gbifReference")).isEqualTo(false)
  }

  @Test
  fun `a taxon is public and the same for every caller, and an expired token answers 401`() {
    insertTaxon("TT54")

    val anonymous = get("/api/v1/taxons/TT54").then().statusCode(200).extract().asString()

    assertThat(anonymous.contains("Papaver rhoeas L.")).isEqualTo(true)
    assertThat(get("/api/v1/taxons/TT54", tokenFor("token-user-5", roles = listOf("USER"))).then().statusCode(200).extract().asString())
      .isEqualTo(anonymous)
    assertThat(get("/api/v1/taxons/TT54", tokenFor("token-no-role-5")).then().statusCode(200).extract().asString())
      .isEqualTo(anonymous)
    get("/api/v1/taxons/TT54", expiredTokenFor("token-expired-5", roles = listOf("USER"))).then().statusCode(401)
    get("/api/v1/taxons/TT54", "token-unknown-5").then().statusCode(401)
  }

  @Test
  fun `fetching an unknown or malformed taxon id without a token returns 404`() {
    listOf("ZZZZZZZ", "not_an_id").forEach { id ->
      val response = get("/api/v1/taxons/$id").then().statusCode(404).extract()
      assertThat(response.jsonPath().getString("code"), name = "id $id").isEqualTo("TAXON_NOT_FOUND")
    }
  }

  @Test
  fun `fetching an unknown or malformed taxon id returns 404`() {
    val token = tokenFor("token-user-3", roles = listOf("USER"))

    listOf("ZZZZZZZ", "not_an_id").forEach { id ->
      val response = get("/api/v1/taxons/$id", token).then().statusCode(404).extract()
      assertThat(response.jsonPath().getString("code"), name = "id $id").isEqualTo("TAXON_NOT_FOUND")
    }
  }

  @Test
  fun `a taxon without a vernacular name exposes null`() {
    insertTaxon("TT53")

    val fetched = get("/api/v1/taxons/TT53", tokenFor("token-user-4", roles = listOf("USER"))).then().statusCode(200).extract()

    assertThat(fetched.jsonPath().getString("vernacularName")).isEqualTo(null)
  }
}
