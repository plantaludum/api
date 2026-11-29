package org.plantaludum.base.web.integration.feed

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isIn
import assertk.assertions.isLessThanOrEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

class FeedTest : BaseWebTest() {

    private fun createGlobalQuiz(token: String, name: String): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to name,
                "visibility" to "GLOBAL",
                "species" to (1..4).map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    @Test
    fun `feed is public and returns the latest quizzes newest-first as QUIZ items`() {
        val author = tokenFor("token-author", subject = "feed-author-1", roles = listOf("USER"))
        val older = createGlobalQuiz(author, "Feed older quiz")
        val newer = createGlobalQuiz(author, "Feed newer quiz")

        // No Authorization header: the feed must be reachable anonymously (GLOBAL quizzes).
        val res = get("/api/v1/feed").then().statusCode(200).extract()

        assertThat(res.jsonPath().getLong("totalElements")).isGreaterThanOrEqualTo(2)
        assertThat(res.jsonPath().getString("items[0].type")).isEqualTo("QUIZ")
        // Newest first: the most recently created quiz leads the feed.
        assertThat(res.jsonPath().getString("items[0].quiz.id")).isEqualTo(newer)

        val ids = res.jsonPath().getList<String>("items.quiz.id")
        assertThat(ids).contains(older)
        assertThat(ids).contains(newer)
    }

    @Test
    fun `feed returns the full page envelope with clamped paging`() {
        val author = tokenFor("token-author", subject = "feed-author-envelope", roles = listOf("USER"))
        createGlobalQuiz(author, "Feed envelope quiz")

        val res = get("/api/v1/feed?size=2&page=0").then().statusCode(200).extract()

        val items = res.jsonPath().getList<Map<String, Any>>("items")
        val page = res.jsonPath().getInt("page")
        val size = res.jsonPath().getInt("size")
        val totalElements = res.jsonPath().getLong("totalElements")
        val totalPages = res.jsonPath().getInt("totalPages")

        assertThat(page).isEqualTo(0)
        assertThat(size).isEqualTo(2)
        assertThat(items.size).isLessThanOrEqualTo(2)
        assertThat(totalElements).isGreaterThanOrEqualTo(1L)
        assertThat(totalPages).isEqualTo(((totalElements + size - 1) / size).toInt())
    }

    @Test
    fun `feed page past the last one returns an empty items list and HTTP 200`() {
        val res = get("/api/v1/feed?size=20&page=1000").then().statusCode(200).extract()

        assertThat(res.jsonPath().getInt("page")).isEqualTo(1000)
        assertThat(res.jsonPath().getList<Any>("items")).isEqualTo(emptyList<Any>())
    }

    /**
     * EXP-01 / mobile T015: a quiz card fetched with `includeTaxon=true` carries the French
     * vernacular name of each registered species, so the mobile can display it instead of the
     * scientific name.
     */
    @Test
    fun `includeTaxon exposes the French vernacular name of a feed quiz species`() {
        val usageKey = 5386231L
        val admin = tokenFor("token-feed-admin", roles = listOf("ADMIN"))
        val registration = post(
            "/api/v1/taxons",
            mapOf(
                "scientificName" to mapOf("full" to "Bellis perennis L.", "canonical" to "Bellis perennis", "authorship" to "L."),
                "lineage" to listOf(
                    mapOf("key" to 6L, "name" to "Plantae", "rank" to "KINGDOM"),
                    mapOf("key" to 3065L, "name" to "Asteraceae", "rank" to "FAMILY"),
                ),
                "gbifReference" to mapOf("usageKey" to usageKey, "nubKey" to usageKey),
                "vernacularName" to "Pâquerette",
            ),
            admin,
        ).then().extract().statusCode()
        // Shared Testcontainers database: a previous test may already have registered this taxon.
        assertThat(registration).isIn(200, 409)

        val author = tokenFor("token-author", subject = "feed-author-vernacular", roles = listOf("USER"))
        val quizId = post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Feed vernacular quiz",
                "visibility" to "GLOBAL",
                "species" to listOf(usageKey, 1L, 2L, 3L).map {
                    mapOf("taxonId" to it, "observationIds" to emptyList<Long>())
                },
            ),
            author,
        ).then().statusCode(201).extract().jsonPath().getString("id")

        val res = get("/api/v1/feed?size=100&includeTaxon=true").then().statusCode(200).extract()

        val species = res.jsonPath().getList<Map<String, Any>>("items")
            .first { it["quiz"] is Map<*, *> && (it["quiz"] as Map<*, *>)["id"] == quizId }
            .let { (it["quiz"] as Map<*, *>)["species"] as List<Map<String, Any>> }
        val bellis = species.first { (it["taxonId"] as Number).toLong() == usageKey }
        val taxon = bellis["taxon"] as Map<*, *>
        assertThat(taxon["vernacularName"]).isEqualTo("Pâquerette")
    }
}
