package org.plantaludum.base.web.integration.observation

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.sun.net.httpserver.HttpServer
import io.restassured.path.json.JsonPath
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.util.UUID

/**
 * A stored photo of unknown licence is served by no route. GBIF is a stub without results, so that
 * an on-demand fill cannot bring another photo in. Each test uses its own taxon ids, because the
 * Testcontainers database is shared across the web tests.
 */
class UnknownLicencePhotosTest : BaseWebTest() {

    companion object {
        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val body = """{"offset":0,"limit":20,"endOfRecords":true,"count":0,"results":[]}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun gbifStub(registry: DynamicPropertyRegistry) {
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}/v1" }
            registry.add("observation.enrichment.media.gbif-min-interval") { "0ms" }
        }
    }

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private var nextGbifId = 97_000_000L

    private fun user(name: String) = tokenFor("token-unknown-$name", subject = "unknown-$name-0001", roles = listOf("USER"))

    private fun registerTaxon(id: String) {
        jdbcClient.sql(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
                "values (:id, :full, :name, 'species', 'accepted') on conflict do nothing",
        ).param("id", id).param("full", "Unknownia $id L.").param("name", "Unknownia $id").update()
    }

    /** One observation per photo, so that each photo has its own observation id. */
    private fun insertPhoto(taxonId: String, license: String): Long {
        val gbifId = nextGbifId++
        val id = jdbcClient.sql(
            "insert into observation (taxon_id, gbif_id, event_date, institution_code) " +
                "values (:taxon, :gbif, '2024-05-01', 'iNaturalist') returning id",
        ).param("taxon", taxonId).param("gbif", gbifId).query(Long::class.java).single()
        jdbcClient.sql(
            "insert into observation_media (observation_id, type, url, license_type, license_rights_holder) " +
                "values (:observation, 'STILL_IMAGE', :url, :license, 'Ed Dolphin')",
        ).param("observation", id).param("url", url(gbifId)).param("license", license).update()
        return id
    }

    private fun url(gbifId: Long) = "https://example.org/$gbifId.jpg"

    private fun urlOf(observationId: Long): String =
        jdbcClient.sql("select url from observation_media where observation_id = :id")
            .param("id", observationId).query(String::class.java).single()

    private fun createQuiz(token: String, taxa: List<String>): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Unknown licences",
                "visibility" to "GLOBAL",
                "species" to taxa.map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    @Test
    fun `the images of a taxon and the species previews skip a photo of unknown licence`() {
        val (onlyUnknown, mixed) = listOf("UNKL11", "UNKL12").onEach(::registerTaxon)
        insertPhoto(onlyUnknown, "UNKNOWN")
        insertPhoto(mixed, "UNKNOWN")
        val open = insertPhoto(mixed, "CC_BY")
        val token = user("images")

        val unknownImages = get("/api/v1/observations/taxa/$onlyUnknown/images?limit=10", token)
            .then().statusCode(200).extract().jsonPath()
        val mixedImages = get("/api/v1/observations/taxa/$mixed/images?limit=10", token)
            .then().statusCode(200).extract().jsonPath()
        val previews = get("/api/v1/observations/taxa/previews?taxonIds=$onlyUnknown&taxonIds=$mixed", token)
            .then().statusCode(200).extract().jsonPath()

        assertThat(unknownImages.getList<String>("url")).isEmpty()
        assertThat(mixedImages.getList<String>("url")).containsExactly(urlOf(open))
        assertThat(previews.getList<String>("previewStatus")).containsExactly("UNAVAILABLE", "READY")
        assertThat(previews.get<Any?>("[0].previewMedia")).isNull()
        assertThat(previews.getString("[1].previewMedia.url")).isEqualTo(urlOf(open))
    }

    @Test
    fun `the quiz detail skips a photo of unknown licence`() {
        val taxa = listOf("UNKL21", "UNKL22", "UNKL23", "UNKL24").onEach(::registerTaxon)
        insertPhoto(taxa[0], "UNKNOWN")
        insertPhoto(taxa[1], "UNKNOWN")
        val open = insertPhoto(taxa[1], "CC_BY")
        val quizId = createQuiz(user("detail"), taxa)

        val detail = get("/api/v1/quizzes/$quizId/detail").then().statusCode(200).extract().jsonPath()

        assertThat(detail.getString("species[0].observationsStatus")).isEqualTo("UNAVAILABLE")
        assertThat(detail.getList<Any>("species[0].observations")).isEmpty()
        assertThat(detail.getList<Number>("species[1].observations.id").map { it.toLong() }).containsExactly(open)
        assertThat(detail.getList<String>("species[1].observations.image.url")).containsExactly(urlOf(open))
    }

    @Test
    fun `the photos of a game skip a photo of unknown licence, even when it is sent as seen`() {
        val taxa = listOf("UNKL31", "UNKL32", "UNKL33", "UNKL34")
        val unknownOnly = insertPhoto(taxa[0], "UNKNOWN")
        val unknownMixed = insertPhoto(taxa[1], "UNKNOWN")
        val open = insertPhoto(taxa[1], "CC_BY")
        val quizId = createQuiz(user("game"), taxa)
        val seen = mapOf(taxa[0] to listOf(unknownOnly), taxa[1] to listOf(unknownMixed, open))

        listOf(null, seen).forEach { seenPhotos ->
            val body = buildMap<String, Any?> {
                put("photosPerSpecies", 6)
                seenPhotos?.let { put("seen", it.map { (taxonId, ids) -> mapOf("taxonId" to taxonId, "photoIds" to ids) }) }
            }
            val photos = post("/api/v1/quizzes/$quizId/game-photos", body).then().statusCode(200).extract().jsonPath()

            assertThat(photos.photoIds(taxa[0])).isEmpty()
            assertThat(photos.photoIds(taxa[1])).containsExactly(open)
        }
    }

    @Test
    fun `the game history shows no quiz photo of unknown licence`() {
        val unknownFirst = listOf("UNKL41", "UNKL42", "UNKL43", "UNKL44")
        val mixedFirst = listOf("UNKL51", "UNKL52", "UNKL53", "UNKL54")
        insertPhoto(unknownFirst[0], "UNKNOWN")
        insertPhoto(mixedFirst[0], "UNKNOWN")
        val open = insertPhoto(mixedFirst[0], "CC_BY")
        val player = user("history")
        val withoutPhoto = createQuiz(player, unknownFirst)
        val withPhoto = createQuiz(player, mixedFirst)
        listOf(withoutPhoto, withPhoto).forEach { quizId -> post("/api/v1/quiz-games", game(quizId), player).then().statusCode(201) }

        val history = get("/api/v1/quiz-games", player).then().statusCode(200).extract().jsonPath()

        assertThat(history.get<Any?>("items.find { it.quizId == '$withoutPhoto' }.quizPhoto")).isNull()
        assertThat(history.getString("items.find { it.quizId == '$withPhoto' }.quizPhoto.url")).isEqualTo(urlOf(open))
    }

    private fun JsonPath.photoIds(taxonId: String): List<Long> =
        getList<Number>("species.find { it.taxonId == '$taxonId' }.photos.id").map { it.toLong() }

    private fun game(quizId: String): Map<String, Any?> = mapOf(
        "id" to UUID.randomUUID().toString(),
        "quizId" to quizId,
        "status" to "COMPLETED",
        "settings" to mapOf(
            "level" to "DISCOVERY", "plantCount" to 4, "photosPerQuestion" to 3, "names" to "BOTH", "timeLimitSeconds" to null,
        ),
        "questionCount" to 8,
        "rightAnswerCount" to 8,
        "durationSeconds" to 60,
        "startedAt" to "2026-07-06T19:59:00Z",
        "finishedAt" to "2026-07-06T20:00:00Z",
        "errors" to emptyList<Any>(),
    )
}
