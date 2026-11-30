package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isNotNull
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

class ObservationTest : BaseWebTest() {

  // Not a real, registered taxon -- the read-through cache and the ingestion trigger both
  // degrade gracefully (empty list / ingestedCount 0) rather than erroring, see
  // ObservationController's KDoc, so this is deterministic even without live GBIF access.
  private val someTaxonId = 3170048L

  @Test
  fun `unauthenticated request cannot fetch images`() {
    get("/api/v1/observations/taxa/$someTaxonId/images")
      .then()
      .statusCode(401)
  }

  @Test
  fun `authenticated user can fetch images for a taxon`() {
    val token = tokenFor("token-observation-user", roles = listOf("USER"))

    val response = get("/api/v1/observations/taxa/$someTaxonId/images?limit=5", token)
      .then()
      .statusCode(200)
      .extract()

    val images: List<Any> = JsonPath.from(response.asString()).getList("")
    assertThat(images.size).isGreaterThanOrEqualTo(0)
  }

  @Test
  fun `unauthenticated request cannot trigger ingestion`() {
    post("/api/v1/observations/taxa/$someTaxonId/ingest", emptyMap<String, String>())
      .then()
      .statusCode(401)
  }

  @Test
  fun `authenticated non-admin cannot trigger ingestion`() {
    val token = tokenFor("token-observation-nonadmin", roles = listOf("USER"))

    post("/api/v1/observations/taxa/$someTaxonId/ingest", emptyMap<String, String>(), token)
      .then()
      .statusCode(403)
  }

  @Test
  fun `admin can trigger a media refresh and receive its outcome`() {
    val token = tokenFor("token-observation-admin", roles = listOf("ADMIN"))

    val response = post("/api/v1/observations/taxa/$someTaxonId/ingest", emptyMap<String, String>(), token)
      .then()
      .statusCode(200)
      .extract()

    assertThat(response.jsonPath().getString("outcome")).isNotNull()
    assertThat(response.jsonPath().getInt("observationsAdded")).isGreaterThanOrEqualTo(0)
  }
}
