package org.plantaludum.base.web.integration.quiz

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.test.BaseWebTest

/**
 * The language of a quiz: set from the `Accept-Language` header of the creation request, returned
 * by every read, and without effect on the search. Each test uses its own users and its own quiz
 * names, because the Testcontainers database is shared across test classes.
 */
class QuizLanguageTest : BaseWebTest() {

    private fun user(name: String) = tokenFor("token-language-$name", subject = "language-$name-0001", roles = listOf("USER"))

    private fun body(name: String) = mapOf(
        "name" to name,
        "visibility" to "GLOBAL",
        "species" to (1..4).map { mapOf("taxonId" to it, "observationIds" to emptyList<Long>()) },
    )

    private fun create(token: String, name: String, acceptLanguage: String?) =
        post("/api/v1/quizzes", body(name), token, acceptLanguage).then().statusCode(201).extract().jsonPath()

    private fun createdLanguage(name: String, acceptLanguage: String?): String? =
        create(user(name), "Language $name", acceptLanguage).getString("language")

    // Creation

    @Test
    fun `a header with a region gives the language without the region`() {
        assertThat(createdLanguage("region", "fr-BE")).isEqualTo("fra")
    }

    @Test
    fun `the first of several languages is kept`() {
        assertThat(createdLanguage("several", "de, fr;q=0.8")).isEqualTo("deu")
        assertThat(createdLanguage("weighted", "fr;q=0.5, de")).isEqualTo("deu")
    }

    @Test
    fun `an English header gives English`() {
        assertThat(createdLanguage("english", "en-GB")).isEqualTo("eng")
    }

    @Test
    fun `a Norwegian header keeps the code of its own variant`() {
        assertThat(createdLanguage("bokmal", "nb")).isEqualTo("nob")
        assertThat(createdLanguage("norwegian", "no")).isEqualTo("nor")
    }

    @Test
    fun `a quiz created without a header has no language`() {
        assertThat(createdLanguage("no-header", null)).isNull()
    }

    @Test
    fun `a blank, unreadable or unknown header creates the quiz without a language`() {
        listOf("   ", "!!!", "fr;q=abc", ";;;", "qq", "*").forEachIndexed { index, header ->
            assertThat(createdLanguage("unreadable-$index", header), name = "header '$header'").isNull()
        }
    }

    @Test
    fun `a language sent in the body is ignored`() {
        val token = user("body-field")

        val withHeader = post("/api/v1/quizzes", body("Language body field") + ("language" to "deu"), token, "fr")
            .then().statusCode(201).extract().jsonPath()
        val withoutHeader = post("/api/v1/quizzes", body("Language body field alone") + ("language" to "deu"), token)
            .then().statusCode(201).extract().jsonPath()

        assertThat(withHeader.getString("language")).isEqualTo("fra")
        assertThat(withoutHeader.getString("language")).isNull()
    }

    // Reads

    @Test
    fun `the language of a quiz does not depend on the language of the reader`() {
        val token = user("frozen")
        val id = create(token, "Language frozen", "fr").getString("id")

        assertThat(get("/api/v1/quizzes/$id", token, "de").then().statusCode(200).extract().jsonPath().getString("language"))
            .isEqualTo("fra")
        assertThat(get("/api/v1/quizzes/$id/detail", acceptLanguage = "de").then().statusCode(200).extract().jsonPath().getString("language"))
            .isEqualTo("fra")
    }

    @Test
    fun `the basic read and the detail carry the language of the quiz`() {
        val token = user("reads")
        val french = create(token, "Language reads french", "fr").getString("id")
        val unknown = create(token, "Language reads unknown", null).getString("id")

        assertThat(get("/api/v1/quizzes/$french", token).then().statusCode(200).extract().jsonPath().getString("language"))
            .isEqualTo("fra")
        assertThat(get("/api/v1/quizzes/$unknown", token).then().statusCode(200).extract().jsonPath().getString("language"))
            .isNull()
        // The detail is public: an anonymous caller reads the language too.
        assertThat(get("/api/v1/quizzes/$french/detail").then().statusCode(200).extract().jsonPath().getString("language"))
            .isEqualTo("fra")
        assertThat(get("/api/v1/quizzes/$unknown/detail").then().statusCode(200).extract().jsonPath().getString("language"))
            .isNull()
    }

    @Test
    fun `each search result carries the language of its quiz`() {
        val token = user("search-result")
        val french = create(token, "Languagesearchresult french", "fr").getString("id")
        val unknown = create(token, "Languagesearchresult unknown", null).getString("id")

        val results = get("/api/v1/quizzes/search?name=languagesearchresult").then().statusCode(200).extract().jsonPath()

        assertThat(results.getString("items.find { it.id == '$french' }.language")).isEqualTo("fra")
        assertThat(results.getString("items.find { it.id == '$unknown' }.language")).isNull()
    }

    // Search order

    @Test
    fun `the same search gives the same quizzes in the same order in two languages`() {
        val token = user("search-order")
        create(token, "Languagesearchorder ancien", "fr")
        create(token, "Languagesearchorder mittel", "de")
        create(token, "Languagesearchorder uusi", "fi")
        create(token, "Languagesearchorder none", null)

        fun search(path: String, language: String?) =
            get(path, acceptLanguage = language).then().statusCode(200).extract().jsonPath()

        listOf("/api/v1/quizzes/search?size=100", "/api/v1/quizzes/search?name=languagesearchorder&size=100").forEach { path ->
            val french = search(path, "fr")
            val german = search(path, "de")
            val none = search(path, null)

            assertThat(german.getList<String>("items.id"), name = path).isEqualTo(french.getList<String>("items.id"))
            assertThat(none.getList<String>("items.id"), name = path).isEqualTo(french.getList<String>("items.id"))
            assertThat(german.getLong("totalElements"), name = path).isEqualTo(french.getLong("totalElements"))
        }
    }

    @Test
    fun `the search without a term stays newest first whatever the language`() {
        val token = user("search-default")
        val oldFrench = create(token, "Language search default french", "fr").getString("id")
        val recentFinnish = create(token, "Language search default finnish", "fi").getString("id")

        val ids = get("/api/v1/quizzes/search?size=100", acceptLanguage = "fr")
            .then().statusCode(200).extract().jsonPath().getList<String>("items.id")

        assertThat(ids.indexOf(recentFinnish)).isLessThan(ids.indexOf(oldFrench))
        assertThat(ids.take(2)).containsExactly(recentFinnish, oldFrench)
    }
}
