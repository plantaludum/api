package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNull
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.assertVariesByLanguage
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetSocketAddress
import java.sql.Timestamp
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single-quiz reads end to end: `GET /api/v1/quizzes/{id}` stays authenticated, and
 * `GET /api/v1/quizzes/{id}/detail` is public. Both answer 404 for a quiz the caller may not read,
 * with the same body as an unknown id. GBIF is replaced by a local HTTP stub that counts its calls.
 * Every test uses its own users and taxa, because the Testcontainers database is shared across
 * the class.
 */
class QuizDetailTest : BaseWebTest() {

    companion object {
        private val gbifCalls = AtomicInteger(0)
        private val gbifResponse: String = requireNotNull(QuizDetailTest::class.java.getResource("/gbif/inaturalist-search.json")).readText()

        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                gbifCalls.incrementAndGet()
                val body = gbifResponse.toByteArray()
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
            registry.add("observation.enrichment.detail.gbif-min-interval") { "0ms" }
            // The read-through is off by default since REF-01; this class tests it.
            registry.add("observation.enrichment.detail.enabled") { "true" }
        }
    }

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private fun user(name: String) = tokenFor("token-detail-$name", subject = subject(name), roles = listOf("USER"))

    private fun subject(name: String) = "detail-$name-0001"

    private fun createQuiz(token: String, name: String, visibility: String = "GLOBAL", taxa: List<Long> = listOf(1, 2, 3, 4)): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to name,
                "visibility" to visibility,
                "species" to taxa.map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    /** The API cannot create a system-generated quiz, so the test writes one directly. */
    private fun createSystemQuiz(recipient: String): String {
        val id = UUID.randomUUID().toString()
        val now = Timestamp.valueOf(LocalDateTime.now())
        jdbcTemplate.update(
            "insert into quiz (id, name, type, visibility, author, assigned_to, created_at, updated_at) " +
                "values (?, 'Detail system quiz', 'SYSTEM_GENERATED', 'PRIVATE', null, ?, ?, ?)",
            id, recipient, now, now,
        )
        (1L..4L).forEach { taxonId ->
            jdbcTemplate.update("insert into quiz_species (quiz_id, taxon_id) values (?, ?)", id, taxonId.toString())
        }
        return id
    }

    private fun registerTaxon(id: Long, name: String) {
        jdbcTemplate.update(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) values (?, ?, ?, 'species', 'accepted')",
            id.toString(), "$name L.", name,
        )
    }

    private fun befriend(requesterToken: String, target: String, targetToken: String) {
        val requestId = post("/api/v1/friend-requests", mapOf("targetUserId" to subject(target)), requesterToken)
            .then().statusCode(201).extract().jsonPath().getString("id")
        post("/api/v1/friend-requests/$requestId/response", mapOf("accept" to true), targetToken).then().statusCode(200)
    }

    private val unknownId = "00000000-0000-0000-0000-000000000000"

    @Test
    fun `get by id still requires a token`() {
        val quizId = createQuiz(user("anon-author"), "Detail get anonymous")
        get("/api/v1/quizzes/$quizId").then().statusCode(401)
    }

    @Test
    fun `get by id keeps its 200 shape for a readable quiz`() {
        val author = user("shape-author")
        val quizId = createQuiz(author, "Detail get shape")

        val res = get("/api/v1/quizzes/$quizId", user("shape-reader")).then().statusCode(200).extract().jsonPath()
        assertThat(res.getString("id")).isEqualTo(quizId)
        assertThat(res.getString("author")).isEqualTo(subject("shape-author"))
        assertThat(res.getList<Any>("species").size).isEqualTo(4)
    }

    @Test
    fun `get by id and the detail answer 404 with the unknown-id body for an unreadable quiz`() {
        val author = user("hidden-author")
        val stranger = user("hidden-stranger")
        val unknown = get("/api/v1/quizzes/$unknownId", stranger).then().statusCode(404).extract().jsonPath()
        get("/api/v1/quizzes/$unknownId/detail").then().statusCode(404)

        listOf("PRIVATE", "UNLISTED", "FRIEND").forEach { visibility ->
            val quizId = createQuiz(author, "Detail get $visibility", visibility = visibility)
            val hidden = get("/api/v1/quizzes/$quizId", stranger).then().statusCode(404).extract().jsonPath()
            assertThat(hidden.getString("code")).isEqualTo(unknown.getString("code"))
            assertThat(hidden.getString("code")).isEqualTo("QUIZ_NOT_FOUND")
            get("/api/v1/quizzes/$quizId/detail", stranger).then().statusCode(404)
            get("/api/v1/quizzes/$quizId/detail").then().statusCode(404)
        }
        val systemQuiz = createSystemQuiz(subject("hidden-author"))
        get("/api/v1/quizzes/$systemQuiz", stranger).then().statusCode(404)
        get("/api/v1/quizzes/$systemQuiz/detail", stranger).then().statusCode(404)
    }

    @Test
    fun `get by id and the detail let the author, an accepted friend and the recipient read`() {
        val authorToken = user("reader-author")
        val friendToken = user("reader-friend")
        val privateId = createQuiz(authorToken, "Detail get own private", visibility = "PRIVATE")
        val friendId = createQuiz(authorToken, "Detail get friend", visibility = "FRIEND")

        get("/api/v1/quizzes/$privateId", authorToken).then().statusCode(200)
        get("/api/v1/quizzes/$privateId/detail", authorToken).then().statusCode(200)
        get("/api/v1/quizzes/$friendId", friendToken).then().statusCode(404)
        get("/api/v1/quizzes/$friendId/detail", friendToken).then().statusCode(404)
        befriend(authorToken, "reader-friend", friendToken)
        get("/api/v1/quizzes/$friendId", friendToken).then().statusCode(200)
        get("/api/v1/quizzes/$friendId/detail", friendToken).then().statusCode(200)

        val recipient = user("reader-recipient")
        val systemQuiz = createSystemQuiz(subject("reader-recipient"))
        get("/api/v1/quizzes/$systemQuiz", recipient).then().statusCode(200)
        get("/api/v1/quizzes/$systemQuiz/detail", recipient).then().statusCode(200)
    }

    @Test
    fun `an anonymous caller reads the detail of a global quiz, and unregistered taxa never reach GBIF`() {
        val quizId = createQuiz(user("anon-detail-author"), "Detail anonymous global")
        val before = gbifCalls.get()

        val res = get("/api/v1/quizzes/$quizId/detail").then().statusCode(200).extract().jsonPath()

        assertThat(res.getString("id")).isEqualTo(quizId)
        assertThat(res.getString("type")).isEqualTo("USER_REGISTERED")
        assertThat(res.getString("authorName")).isEqualTo(subject("anon-detail-author"))
        assertThat(res.getList<String>("species.taxonId").map { it.toLong() }).containsExactly(1L, 2L, 3L, 4L)
        assertThat(res.getList<String>("species.observationsStatus").distinct()).containsExactly("UNAVAILABLE")
        assertThat(res.getString("species[0].scientificName")).isNull()
        val keys = res.getMap<String, Any>("").keys
        assertThat(keys).doesNotContain("author")
        assertThat(keys).doesNotContain("assignedTo")
        assertThat(gbifCalls.get()).isEqualTo(before)
    }

    @Test
    fun `a registered species without images is filled from GBIF and served with its detail`() {
        registerTaxon(770001L, "Papaver rhoeas")
        val quizId = createQuiz(user("cold-author"), "Detail cold species", taxa = listOf(770001L, 2L, 3L, 4L))
        val before = gbifCalls.get()

        var species = get("/api/v1/quizzes/$quizId/detail").then().statusCode(200).extract().jsonPath()
        // The wait budget normally covers the fill; a slow machine gets PENDING and a later read.
        repeat(20) {
            if (species.getString("species[0].observationsStatus") == "READY") return@repeat
            Thread.sleep(250)
            species = get("/api/v1/quizzes/$quizId/detail").then().statusCode(200).extract().jsonPath()
        }

        assertThat(species.getString("species[0].observationsStatus")).isEqualTo("READY")
        assertThat(species.getString("species[0].scientificName")).isEqualTo("Papaver rhoeas L.")
        val observations = species.getList<Map<String, Any?>>("species[0].observations")
        assertThat(observations.size).isGreaterThan(0)
        assertThat(observations.size).isLessThanOrEqualTo(3)
        val first = observations.first()
        assertThat(first["countryCode"]).isEqualTo("ES")
        assertThat(first["eventTime"]).isEqualTo("10:59:13")
        assertThat(first["locality"]).isEqualTo("Marroquina, 28030 Madrid, España")
        assertThat(first["institutionCode"]).isEqualTo("iNaturalist")
        assertThat(first.keys).doesNotContain("sourceUrl")
        assertThat(species.getString("species[1].observationsStatus")).isEqualTo("UNAVAILABLE")

        val callsAfterFill = gbifCalls.get()
        assertThat(callsAfterFill).isGreaterThan(before)
        get("/api/v1/quizzes/$quizId/detail").then().statusCode(200)
        assertThat(gbifCalls.get()).isEqualTo(callsAfterFill)
    }

    @Test
    fun `the detail varies by language`() {
        val quizId = createQuiz(user("vary-author"), "Detail vary")

        get("/api/v1/quizzes/$quizId/detail").then().statusCode(200).extract().response().assertVariesByLanguage()
    }
}
