package org.plantaludum.base.web.integration.taxon

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import org.junit.jupiter.api.Test
import org.plantaludum.base.taxon.application.port.`in`.GbifReferenceDtoIn
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRefDtoIn
import org.plantaludum.base.test.BaseWebTest

class TaxonTest : BaseWebTest() {

  private fun taxonDtoFixture(usageKey: Long) = TaxonDtoIn(
    scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
    lineage = listOf(
      TaxonRefDtoIn(key = 6L, name = "Plantae", rank = "KINGDOM"),
      TaxonRefDtoIn(key = 220L, name = "Papaveraceae", rank = "FAMILY"),
    ),
    gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = null, acceptedKey = null),
  )

  @Test
  fun `unauthenticated request cannot register a taxon`() {
    post("/api/v1/taxons", taxonDtoFixture(usageKey = 3170048L))
      .then()
      .statusCode(401)
  }

  @Test
  fun `authenticated non-admin cannot register a taxon`() {
    val token = tokenFor("token-user", roles = listOf("USER"))

    post("/api/v1/taxons", taxonDtoFixture(usageKey = 3170049L), token)
      .then()
      .statusCode(403)
  }

  @Test
  fun `admin can register a taxon and receive its assigned id`() {
    val token = tokenFor("token-admin", roles = listOf("ADMIN"))

    val response = post("/api/v1/taxons", taxonDtoFixture(usageKey = 3170050L), token)
      .then()
      .statusCode(200)
      .extract()

    assertThat(response.jsonPath().getLong("id")).isGreaterThan(0L)
  }

  @Test
  fun `registered taxon can be fetched by id`() {
    val adminToken = tokenFor("token-admin-2", roles = listOf("ADMIN"))
    val registered = post("/api/v1/taxons", taxonDtoFixture(usageKey = 3170051L), adminToken)
      .then()
      .statusCode(200)
      .extract()
    val registeredId = registered.jsonPath().getLong("id")

    val userToken = tokenFor("token-user-2", roles = listOf("USER"))
    val response = get("/api/v1/taxons/$registeredId", userToken)
      .then()
      .statusCode(200)
      .extract()

    assertThat(response.jsonPath().getLong("id")).isEqualTo(registeredId)
    assertThat(response.jsonPath().getString("gbifReference.usageKey")).isEqualTo("3170051")
  }

  @Test
  fun `fetching an unknown taxon id returns 404`() {
    val token = tokenFor("token-user-3", roles = listOf("USER"))

    get("/api/v1/taxons/999999999", token)
      .then()
      .statusCode(404)
  }
}
