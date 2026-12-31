package org.plantaludum.base.web.integration.feed

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isLessThanOrEqualTo
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest
import org.plantaludum.base.test.assertVariesByLanguage
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient

class FeedTest : BaseWebTest() {

    @Autowired
    private lateinit var jdbcClient: JdbcClient

    private fun createGlobalQuiz(token: String, name: String, acceptLanguage: String? = null): String =
        post(
            "/api/v1/quizzes",
            mapOf(
                "name" to name,
                "visibility" to "GLOBAL",
                "species" to (1..4).map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            token,
            acceptLanguage,
        ).then().statusCode(201).extract().jsonPath().getString("id")

    /** Every quiz id of the feed, read page after page, in the order served. */
    private fun feedIds(acceptLanguage: String?, token: String? = null): List<String> {
        val ids = mutableListOf<String>()
        var page = 0
        do {
            val json = get("/api/v1/feed?size=100&page=$page", token, acceptLanguage).then().statusCode(200).extract().jsonPath()
            ids += json.getList<String>("items.quiz.id")
            page++
        } while (page < json.getInt("totalPages"))
        return ids
    }

    @Test
    fun `feed is public and returns the latest quizzes newest-first as QUIZ items`() {
        val author = tokenFor("token-author", subject = "feed-author-1", roles = listOf("USER"))
        // Icelandic is used by this test alone, so its two quizzes are the whole first rank of an
        // Icelandic reader, whatever the other tests wrote in the shared database.
        val older = createGlobalQuiz(author, "Feed older quiz", "is")
        val newer = createGlobalQuiz(author, "Feed newer quiz", "is")

        // No Authorization header: the feed must be reachable anonymously (GLOBAL quizzes).
        val res = get("/api/v1/feed", acceptLanguage = "is").then().statusCode(200).extract()

        assertThat(res.jsonPath().getLong("totalElements")).isGreaterThanOrEqualTo(2)
        assertThat(res.jsonPath().getString("items[0].type")).isEqualTo("QUIZ")
        // Newest first inside a language rank: the most recently created quiz leads the feed.
        assertThat(res.jsonPath().getString("items[0].quiz.id")).isEqualTo(newer)
        assertThat(res.jsonPath().getString("items[1].quiz.id")).isEqualTo(older)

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
     * A quiz card fetched with `includeTaxon=true` carries the French
     * vernacular name of each registered species, beside the scientific name.
     */
    @Test
    fun `includeTaxon exposes the French vernacular name of a feed quiz species`() {
        val taxonId = "3W7ZK"
        // Shared Testcontainers database: another test class may already have stored this taxon.
        jdbcClient.sql(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, scientific_name_authorship, rank, status, kingdom, family) " +
                "values (:id, 'Bellis perennis L.', 'Bellis perennis', 'L.', 'species', 'accepted', 'Plantae', 'Asteraceae') " +
                "on conflict (id) do nothing"
        ).param("id", taxonId).update()
        jdbcClient.sql(
            "insert into taxon_vernacular_name (taxon_id, language, name, preferred) " +
                "select :id, 'fra', 'Pâquerette', true " +
                "where not exists (select from taxon_vernacular_name where taxon_id = :id and language = 'fra' and preferred)"
        ).param("id", taxonId).update()

        val author = tokenFor("token-author", subject = "feed-author-vernacular", roles = listOf("USER"))
        val quizId = post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Feed vernacular quiz",
                "visibility" to "GLOBAL",
                "species" to listOf(taxonId, "1", "2", "3").map {
                    mapOf("taxonId" to it, "observationIds" to emptyList<Long>())
                },
            ),
            author,
        ).then().statusCode(201).extract().jsonPath().getString("id")

        val res = get("/api/v1/feed?size=100&includeTaxon=true", acceptLanguage = "fr").then().statusCode(200).extract()

        val species = res.jsonPath().getList<Map<String, Any>>("items")
            .first { it["quiz"] is Map<*, *> && (it["quiz"] as Map<*, *>)["id"] == quizId }
            .let { (it["quiz"] as Map<*, *>)["species"] as List<Map<String, Any>> }
        val bellis = species.first { it["taxonId"] == taxonId }
        val taxon = bellis["taxon"] as Map<*, *>
        assertThat(taxon["vernacularName"]).isEqualTo("Pâquerette")
    }

    @Test
    fun `the same name is served on the feed, quiz search, quiz detail, taxon read and taxon search`() {
        val taxonId = "930101"
        jdbcClient.sql(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
                "values (:id, 'Tfivereads alpha L.', 'Tfivereads alpha', 'species', 'accepted')"
        ).param("id", taxonId).update()
        mapOf("fra" to "Coquelicot tfive", "deu" to "Klatschmohn tfive", "eng" to "Poppy tfive").forEach { (language, name) ->
            jdbcClient.sql("insert into taxon_vernacular_name (taxon_id, language, name, preferred) values (:id, :language, :name, true)")
                .param("id", taxonId).param("language", language).param("name", name).update()
        }
        val author = tokenFor("token-feed-five", subject = "feed-author-five", roles = listOf("USER"))
        val quizId = post(
            "/api/v1/quizzes",
            mapOf(
                "name" to "Tfivereads quiz",
                "visibility" to "GLOBAL",
                "species" to listOf(taxonId, "1", "2", "3").map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
            ),
            author,
        ).then().statusCode(201).extract().jsonPath().getString("id")

        fun read(path: String) = get(path, author, "de-DE").then().statusCode(200).extract().jsonPath()
        val quizName = "items.find { it.quiz.id == '$quizId' }.quiz.species.find { it.taxonId == '$taxonId' }.taxon.vernacularName"
        val searchName = "items.find { it.id == '$quizId' }.species.find { it.taxonId == '$taxonId' }.taxon.vernacularName"
        val names = listOf(
            read("/api/v1/feed?size=100&includeTaxon=true").getString(quizName),
            read("/api/v1/quizzes/search?name=tfivereads&includeTaxon=true").getString(searchName),
            read("/api/v1/quizzes/$quizId/detail").getString("species.find { it.taxonId == '$taxonId' }.vernacularName"),
            read("/api/v1/taxons/$taxonId").getString("vernacularName"),
            read("/api/v1/taxons/search?q=tfivereads").getString("items[0].vernacularName"),
        )

        assertThat(names).containsExactly(*Array(5) { "Klatschmohn tfive" })
    }

    @Test
    fun `the feed varies by language`() {
        get("/api/v1/feed").then().statusCode(200).extract().response().assertVariesByLanguage()
    }

    private fun rankAuthor(name: String) =
        tokenFor("token-feed-rank-$name", subject = "feed-rank-$name-0001", roles = listOf("USER"))

    @Test
    fun `a French quiz comes before a more recent Finnish quiz for a French reader`() {
        val author = rankAuthor("french")
        val oldFrench = createGlobalQuiz(author, "Feed rank old French", "fr")
        val recentFinnish = createGlobalQuiz(author, "Feed rank recent Finnish", "fi")

        val response = get("/api/v1/feed?size=100", acceptLanguage = "fr-FR").then().statusCode(200).extract().response()
        response.assertVariesByLanguage()
        val ids = feedIds("fr-FR")

        assertThat(ids.indexOf(oldFrench)).isLessThan(ids.indexOf(recentFinnish))
        assertThat(response.jsonPath().getString("items.find { it.quiz.id == '$oldFrench' }.quiz.language")).isEqualTo("fra")
    }

    @Test
    fun `the feed orders the three language ranks, each newest first`() {
        val author = rankAuthor("three")
        val french = createGlobalQuiz(author, "Feed three French", "fr")
        val english = createGlobalQuiz(author, "Feed three English", "en")
        val unknown = createGlobalQuiz(author, "Feed three unknown")
        val finnish = createGlobalQuiz(author, "Feed three Finnish", "fi")
        val german = createGlobalQuiz(author, "Feed three German", "de")
        val mine = setOf(french, english, unknown, finnish, german)

        fun order(header: String?) = feedIds(header).filter { it in mine }

        // French alone: French, then English, then the rest by date, a quiz without a language included.
        assertThat(order("fr")).containsExactly(french, english, german, finnish, unknown)
        // Two requested languages share the first rank and are mixed by date.
        assertThat(order("fr, de")).containsExactly(german, french, english, finnish, unknown)
        // English is in the first rank when the header names it.
        assertThat(order("en, fr")).containsExactly(english, french, german, finnish, unknown)
        // Without a header, English comes first, then every other quiz.
        assertThat(order(null)).containsExactly(english, german, finnish, unknown, french)
    }

    @Test
    fun `an unreadable header orders the feed as no header does and never fails`() {
        val author = rankAuthor("unreadable")
        createGlobalQuiz(author, "Feed unreadable French", "fr")
        createGlobalQuiz(author, "Feed unreadable English", "en")

        val withoutHeader = feedIds(null)

        listOf("!!!", "fr;q=abc", ";;;", "   ").forEach { header ->
            assertThat(feedIds(header), name = "header '$header'").isEqualTo(withoutHeader)
        }
    }

    @Test
    fun `a quiz created in an equivalent code is in the first rank`() {
        val author = rankAuthor("equivalent")
        val norwegian = createGlobalQuiz(author, "Feed equivalent Norwegian", "no")
        val recentFinnish = createGlobalQuiz(author, "Feed equivalent Finnish", "fi")

        val ids = feedIds("nb")

        assertThat(ids.indexOf(norwegian)).isLessThan(ids.indexOf(recentFinnish))
    }

    @Test
    fun `a language beyond the limit of three is not in the first rank`() {
        val author = rankAuthor("limit")
        val spanish = createGlobalQuiz(author, "Feed limit Spanish", "es")
        val recentItalian = createGlobalQuiz(author, "Feed limit Italian", "it")
        val mine = setOf(spanish, recentItalian)

        // Spanish is the fourth language: only French, German and Italian are requested.
        assertThat(feedIds("fr, de, it, es").filter { it in mine }).containsExactly(recentItalian, spanish)
        assertThat(feedIds("es").filter { it in mine }).containsExactly(spanish, recentItalian)
    }

    @Test
    fun `the feed holds every listed quiz exactly once, whatever the language asked for`() {
        val author = rankAuthor("complete")
        createGlobalQuiz(author, "Feed complete French", "fr")
        createGlobalQuiz(author, "Feed complete Finnish", "fi")
        createGlobalQuiz(author, "Feed complete unknown")

        val french = feedIds("fr")
        val withoutHeader = feedIds(null)

        assertThat(french.size).isEqualTo(french.toSet().size)
        assertThat(french.toSet()).isEqualTo(withoutHeader.toSet())
        assertThat(french.size.toLong())
            .isEqualTo(get("/api/v1/feed", acceptLanguage = "fr").then().statusCode(200).extract().jsonPath().getLong("totalElements"))
    }
}
