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

  private fun taxonDtoFixture(usageKey: Long, vernacularName: String? = null) = TaxonDtoIn(
    scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
    lineage = listOf(
      TaxonRefDtoIn(key = 6L, name = "Plantae", rank = "KINGDOM"),
      TaxonRefDtoIn(key = 220L, name = "Papaveraceae", rank = "FAMILY"),
    ),
    gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = null, acceptedKey = null),
    vernacularName = vernacularName,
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

  @Test
  fun `admin can register a taxon with a French vernacular name and read it back`() {
    val token = tokenFor("token-admin-vernacular", roles = listOf("ADMIN"))
    val usageKey = 3170052L

    val registered = post("/api/v1/taxons", taxonDtoFixture(usageKey, vernacularName = "Coquelicot"), token)
      .then()
      .statusCode(200)
      .extract()
    // The registration response echoes the submitted taxon DTO under `taxonDto`.
    assertThat(registered.jsonPath().getString("taxonDto.vernacularName")).isEqualTo("Coquelicot")

    val fetched = get("/api/v1/taxons/$usageKey", token).then().statusCode(200).extract()
    assertThat(fetched.jsonPath().getString("vernacularName")).isEqualTo("Coquelicot")
  }

  @Test
  fun `a taxon registered without a vernacular name exposes null`() {
    val token = tokenFor("token-admin-no-vernacular", roles = listOf("ADMIN"))
    val usageKey = 3170053L

    post("/api/v1/taxons", taxonDtoFixture(usageKey), token).then().statusCode(200)

    val fetched = get("/api/v1/taxons/$usageKey", token).then().statusCode(200).extract()
    assertThat(fetched.jsonPath().getString("vernacularName")).isEqualTo(null)
  }

  @Test
  fun `a blank vernacular name is rejected with 400`() {
    val token = tokenFor("token-admin-blank-vernacular", roles = listOf("ADMIN"))

    post("/api/v1/taxons", taxonDtoFixture(3170054L, vernacularName = "   "), token)
      .then()
      .statusCode(400)
  }
}
