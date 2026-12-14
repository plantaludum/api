package org.plantaludum.base.web.integration

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * `GET /api/v1/observations/taxa/previews` end to end. GBIF is a local stub that fails and counts
 * every call, because this read must never reach GBIF. Search fills are on, so that the absence of
 * calls comes from the endpoint itself.
 */
class ObservationPreviewsTest : BaseWebTest() {

  companion object {
    private val gbifCalls = AtomicInteger(0)

    private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
      createContext("/") { exchange ->
        gbifCalls.incrementAndGet()
        exchange.sendResponseHeaders(500, -1)
        exchange.close()
      }
      start()
    }

    @DynamicPropertySource
    @JvmStatic
    fun properties(registry: DynamicPropertyRegistry) {
      registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}/v1" }
      registry.add("observation.enrichment.search.enabled") { "true" }
    }
  }

  @Autowired
  private lateinit var jdbcClient: JdbcClient

  private val user by lazy { tokenFor("token-previews", subject = "previews-0001", roles = listOf("USER")) }

  private fun insertImage(taxonId: String, gbifId: Long) {
    val observationId = jdbcClient.sql(
      "insert into observation (taxon_id, gbif_id, event_date, institution_code) " +
        "values (:taxon, :gbif, '2024-05-01', 'iNaturalist') returning id",
    ).param("taxon", taxonId).param("gbif", gbifId).query(Long::class.java).single()
    jdbcClient.sql(
      "insert into observation_media (observation_id, type, url, license_type) " +
        "values (:observation, 'STILL_IMAGE', :url, 'CC_BY')",
    ).param("observation", observationId).param("url", "https://example.org/$gbifId.jpg").update()
  }

  private fun previews(query: String, token: String? = user) = get("/api/v1/observations/taxa/previews?$query", token)

  private fun ids(values: Iterable<String>) = values.joinToString("&") { "taxonIds=$it" }

  @Test
  fun `an anonymous caller gets 401`() {
    previews("taxonIds=940001", token = null).then().statusCode(401)
  }

  @Test
  fun `no usable id or more than twenty distinct ids are a 400`() {
    previews("taxonIds=").then().statusCode(400)
    // A blank value: RestAssured encodes the space itself.
    previews("taxonIds= ").then().statusCode(400)
    get("/api/v1/observations/taxa/previews", user).then().statusCode(400)
    val body = previews(ids((1..21).map { "94$it" })).then().statusCode(400).extract().jsonPath()
    assertThat(body.getString("code")).isEqualTo("VALIDATION_ERROR")
  }

  @Test
  fun `twenty-one values with two duplicates are accepted`() {
    val values = (1..19).map { "95$it" } + listOf("951", "952")

    val json = previews(ids(values)).then().statusCode(200).extract().jsonPath()

    assertThat(json.getList<String>("taxonId").size).isEqualTo(19)
  }

  @Test
  fun `entries keep the order of first appearance, with the cached image or UNAVAILABLE, without GBIF`() {
    insertImage("940010", 94001000)
    val before = gbifCalls.get()

    val json = previews(ids(listOf("ZZUNKNOWN", "940010", "ZZUNKNOWN"))).then().statusCode(200).extract().jsonPath()

    assertThat(json.getList<String>("taxonId")).containsExactly("ZZUNKNOWN", "940010")
    assertThat(json.getList<String>("previewStatus")).containsExactly("UNAVAILABLE", "READY")
    assertThat(json.get<Any?>("[0].previewMedia")).isNull()
    assertThat(json.getString("[1].previewMedia.url")).isEqualTo("https://example.org/94001000.jpg")
    assertThat(gbifCalls.get()).isEqualTo(before)
  }
}
