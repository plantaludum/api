package org.plantaludum.base.web.integration.taxon

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoIn
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.test.BaseWebTest

class TaxonTest : BaseWebTest() {

  private fun taxonDtoFixture(id: String, vernacularName: String? = null, rank: String = "species") = TaxonDtoIn(
    id = id,
    scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
    rank = rank,
    classification = ClassificationDtoIn(kingdom = "Plantae", family = "Papaveraceae"),
    vernacularName = vernacularName,
  )

  @Test
  fun `unauthenticated request cannot register a taxon`() {
    post("/api/v1/taxons", taxonDtoFixture(id = "TT48"))
      .then()
      .statusCode(401)
  }

  @Test
  fun `authenticated non-admin cannot register a taxon`() {
    val token = tokenFor("token-user", roles = listOf("USER"))

    post("/api/v1/taxons", taxonDtoFixture(id = "TT49"), token)
      .then()
      .statusCode(403)
  }

  @Test
  fun `admin can register a taxon and receive its assigned id`() {
    val token = tokenFor("token-admin", roles = listOf("ADMIN"))

    val response = post("/api/v1/taxons", taxonDtoFixture(id = "TT50"), token)
      .then()
      .statusCode(200)
      .extract()

    assertThat(response.jsonPath().getString("id")).isEqualTo("TT50")
  }

  @Test
  fun `registered taxon can be fetched by id`() {
    val adminToken = tokenFor("token-admin-2", roles = listOf("ADMIN"))
    val registered = post("/api/v1/taxons", taxonDtoFixture(id = "TT51"), adminToken)
      .then()
      .statusCode(200)
      .extract()
    val registeredId = registered.jsonPath().getString("id")

    val userToken = tokenFor("token-user-2", roles = listOf("USER"))
    val response = get("/api/v1/taxons/$registeredId", userToken)
      .then()
      .statusCode(200)
      .extract()

    assertThat(response.jsonPath().getString("id")).isEqualTo(registeredId)
    assertThat(response.jsonPath().getString("classification.family")).isEqualTo("Papaveraceae")
    assertThat(response.jsonPath().getMap<String, Any>("").containsKey("gbifReference")).isEqualTo(false)
  }

  @Test
  fun `fetching an unknown taxon id returns 404`() {
    val token = tokenFor("token-user-3", roles = listOf("USER"))

    get("/api/v1/taxons/ZZZZZZZ", token)
      .then()
      .statusCode(404)
  }

  @Test
  fun `admin can register a taxon with a French vernacular name and read it back`() {
    val token = tokenFor("token-admin-vernacular", roles = listOf("ADMIN"))
    val usageKey = "TT52"

    val registered = post("/api/v1/taxons", taxonDtoFixture(usageKey, vernacularName = "Coquelicot"), token)
      .then()
      .statusCode(200)
      .extract()
    // The registration response echoes the submitted taxon DTO under `taxonDto`.
    assertThat(registered.jsonPath().getString("taxonDto.vernacularName")).isEqualTo("Coquelicot")

    val fetched = get("/api/v1/taxons/$usageKey", token, acceptLanguage = "fr").then().statusCode(200).extract()
    assertThat(fetched.jsonPath().getString("vernacularName")).isEqualTo("Coquelicot")
  }

  @Test
  fun `a taxon registered without a vernacular name exposes null`() {
    val token = tokenFor("token-admin-no-vernacular", roles = listOf("ADMIN"))
    val usageKey = "TT53"

    post("/api/v1/taxons", taxonDtoFixture(usageKey), token).then().statusCode(200)

    val fetched = get("/api/v1/taxons/$usageKey", token).then().statusCode(200).extract()
    assertThat(fetched.jsonPath().getString("vernacularName")).isEqualTo(null)
  }

  @Test
  fun `a blank vernacular name is rejected with 400`() {
    val token = tokenFor("token-admin-blank-vernacular", roles = listOf("ADMIN"))

    post("/api/v1/taxons", taxonDtoFixture("TT54", vernacularName = "   "), token)
      .then()
      .statusCode(400)
  }

  @Test
  fun `an uppercase rank is stored in lowercase`() {
    val token = tokenFor("token-admin-rank", roles = listOf("ADMIN"))

    val registered = post("/api/v1/taxons", taxonDtoFixture("TT55", rank = "SPECIES"), token).then().statusCode(200).extract()

    assertThat(registered.jsonPath().getString("taxonDto.rank")).isEqualTo("species")
  }

  @Test
  fun `a malformed taxon id is rejected with 400`() {
    val token = tokenFor("token-admin-bad-id", roles = listOf("ADMIN"))

    post("/api/v1/taxons", taxonDtoFixture("not-an-id"), token).then().statusCode(400)
  }
}
