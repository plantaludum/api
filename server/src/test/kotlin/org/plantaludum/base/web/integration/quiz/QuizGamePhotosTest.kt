package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import io.restassured.path.json.JsonPath
import io.restassured.response.Response
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID

/**
 * `POST /api/v1/quizzes/{id}/game-photos` end to end. Each test uses its own taxon ids, because
 * the Testcontainers database is shared across the web tests.
 */
class QuizGamePhotosTest : BaseWebTest() {

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private fun subject(name: String) = "photos-$name-0001"

    private fun user(name: String) = tokenFor("token-photos-$name", subject = subject(name), roles = listOf("USER"))

    private fun taxa(prefix: String) = (1..4).map { "$prefix$it" }

    private fun createQuiz(token: String, taxa: List<String>, visibility: String = "GLOBAL"): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Photos",
                "visibility" to visibility,
                "species" to taxa.map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    private fun insertPhoto(taxonId: String, license: String = "CC_BY"): Long {
        val gbifId = nextGbifId++
        val id = jdbcClient.sql(
            "insert into observation (taxon_id, gbif_id, event_date, institution_code) " +
                "values (:taxon, :gbif, '2024-05-01', 'iNaturalist') returning id",
        ).param("taxon", taxonId).param("gbif", gbifId).query(Long::class.java).single()
        jdbcClient.sql(
            "insert into observation_media (observation_id, type, url, license_type, license_rights_holder) " +
                "values (:observation, 'STILL_IMAGE', :url, :license, 'Jane Doe')",
        ).param("observation", id).param("url", "https://example.org/$gbifId.jpg").param("license", license).update()
        return id
    }

    private var nextGbifId = 96_000_000L

    private fun request(photosPerSpecies: Int, seen: Map<String, List<Long>>? = null): Map<String, Any?> = buildMap {
        put("photosPerSpecies", photosPerSpecies)
        seen?.let { put("seen", it.map { (taxonId, ids) -> mapOf("taxonId" to taxonId, "photoIds" to ids) }) }
    }

    private fun ask(quizId: String, body: Map<String, Any?>, token: String? = null): Response =
        post("/api/v1/quizzes/$quizId/game-photos", body, token)

    private fun JsonPath.photoIds(taxonId: String): List<Long> =
        getList<Number>("species.find { it.taxonId == '$taxonId' }.photos.id").map { it.toLong() }

    @Test
    fun `a guest gets the photos of a GLOBAL quiz, with the observation id, the url, the credit and the licence`() {
        val taxa = taxa("GP10")
        val quizId = createQuiz(user("guest-author"), taxa)
        val stored = List(2) { insertPhoto(taxa[0]) }

        val body = ask(quizId, request(6)).then().statusCode(200).extract().jsonPath()

        assertThat(body.getList<String>("species.taxonId")).isEqualTo(taxa)
        assertThat(body.photoIds(taxa[0]).toSet()).isEqualTo(stored.toSet())
        assertThat(body.getList<Any>("species[1].photos")).isEmpty()
        assertThat(body.getString("species[0].photos[0].image.url").startsWith("https://example.org/")).isTrue()
        assertThat(body.getString("species[0].photos[0].image.licenseType")).isEqualTo("CC_BY")
        assertThat(body.getString("species[0].photos[0].image.attributionText").contains("Jane Doe")).isTrue()
    }

    @Test
    fun `two draws give six different photos per species and differ`() {
        val taxa = taxa("GP20")
        val quizId = createQuiz(user("draws"), taxa)
        repeat(60) { insertPhoto(taxa[0]) }

        val draws = List(4) { ask(quizId, request(6)).then().statusCode(200).extract().jsonPath().photoIds(taxa[0]) }

        draws.forEach { assertThat(it.toSet().size).isEqualTo(6) }
        assertThat(draws.toSet().size > 1).isTrue()
    }

    @Test
    fun `seen photos are served last, the oldest seen first, and a forbidden licence is never served`() {
        val taxa = taxa("GP30")
        val quizId = createQuiz(user("seen"), taxa)
        val many = List(20) { insertPhoto(taxa[0]) }
        val few = List(8) { insertPhoto(taxa[1]) }
        val reserved = insertPhoto(taxa[2], license = "ALL_RIGHTS_RESERVED")
        val seenOfFew = few.drop(2).reversed()

        val body = ask(
            quizId,
            request(4, mapOf(taxa[0] to many.take(10), taxa[1] to seenOfFew, taxa[2] to listOf(reserved), "OUTSIDE" to listOf(1L, 2L))),
        ).then().statusCode(200).extract().jsonPath()

        assertThat(body.photoIds(taxa[0]).none { it in many.take(10) }).isTrue()
        assertThat(body.photoIds(taxa[0]).size).isEqualTo(4)
        assertThat(body.photoIds(taxa[1]).take(2).toSet()).isEqualTo(few.take(2).toSet())
        assertThat(body.photoIds(taxa[1]).drop(2)).isEqualTo(seenOfFew.take(2))
        assertThat(body.photoIds(taxa[2])).isEmpty()
        assertThat(body.getList<String>("species.taxonId")).isEqualTo(taxa)
    }

    @Test
    fun `0 and 7 photos and 501 seen ids answer 400 with INVALID_GAME_PHOTOS_REQUEST`() {
        val taxa = taxa("GP40")
        val quizId = createQuiz(user("limits"), taxa)

        listOf(request(0), request(7), request(6, mapOf(taxa[0] to (1L..501L).toList()))).forEach { body ->
            assertThat(ask(quizId, body).then().statusCode(400).extract().jsonPath().getString("code"))
                .isEqualTo("INVALID_GAME_PHOTOS_REQUEST")
        }
        ask(quizId, request(1)).then().statusCode(200)
        ask(quizId, request(6, mapOf(taxa[0] to (1L..500L).toList()))).then().statusCode(200)
    }

    @Test
    fun `a private quiz of another user answers 404 with the message of an unknown id`() {
        val author = user("private-author")
        val quizId = createQuiz(author, taxa("GP50"), visibility = "PRIVATE")
        val unknownId = UUID.randomUUID().toString()

        val hidden = ask(quizId, request(6), user("private-other")).then().statusCode(404).extract().jsonPath()
        val asGuest = ask(quizId, request(6)).then().statusCode(404).extract().jsonPath()
        val unknown = ask(unknownId, request(6)).then().statusCode(404).extract().jsonPath()

        assertThat(hidden.getString("code")).isEqualTo("QUIZ_NOT_FOUND")
        assertThat(asGuest.getString("code")).isEqualTo("QUIZ_NOT_FOUND")
        assertThat(hidden.getString("message").replace(quizId, "ID")).isEqualTo(unknown.getString("message").replace(unknownId, "ID"))
        ask(quizId, request(6), author).then().statusCode(200)
    }

    @Test
    fun `an invalid token answers 401, even on a GLOBAL quiz`() {
        val quizId = createQuiz(user("token"), taxa("GP60"))

        ask(quizId, request(6), "not-a-registered-token").then().statusCode(401)
    }

    @Test
    fun `the request records nothing`() {
        val taxa = taxa("GP70")
        val quizId = createQuiz(user("read-only"), taxa)
        val stored = insertPhoto(taxa[0])
        fun rows(table: String) = jdbcClient.sql("select count(*) from $table").query(Long::class.java).single()
        val before = listOf("observation", "observation_media", "quiz_game").map(::rows)

        repeat(2) { ask(quizId, request(6, mapOf(taxa[0] to listOf(stored)))).then().statusCode(200) }

        assertThat(listOf("observation", "observation_media", "quiz_game").map(::rows)).isEqualTo(before)
        assertThat(ask(quizId, request(6)).then().extract().jsonPath().photoIds(taxa[0])).containsExactly(stored)
    }
}
