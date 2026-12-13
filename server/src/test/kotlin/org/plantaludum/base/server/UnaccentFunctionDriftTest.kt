package org.plantaludum.base.server

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import org.junit.jupiter.api.Test

/**
 * `plantaludum_unaccent` is declared by `quiz-4` and re-declared (CREATE OR REPLACE) by
 * `user-profile-1` and `taxon-6`, so that the user and taxon changelogs run alone in their tests
 * (and `taxon` runs before `quiz` in the master changelog). Both bodies must
 * stay identical, because a drift would silently change the tokenization of one side on a full
 * database (the last one applied wins). Only `server` sees every changelog on its classpath.
 */
class UnaccentFunctionDriftTest {

    private fun functionDefinition(resource: String): String? {
        val text = checkNotNull(javaClass.classLoader.getResource(resource)) { "missing $resource" }.readText()
        val match = Regex("""CREATE OR REPLACE FUNCTION plantaludum_unaccent\(value text\)(.*?)\$\$;""", RegexOption.DOT_MATCHES_ALL)
            .find(text) ?: return null
        return match.value.replace(Regex("\\s+"), " ").trim()
    }

    @Test
    fun `quiz-4 and user-profile-1 declare the same function body`() {
        val quiz = functionDefinition("db/changelog/quiz/db.changelog-quiz.yaml")
        val user = functionDefinition("db/changelog/user/db.changelog-user-profile.yaml")
        assertThat(quiz).isNotNull()
        assertThat(user).isEqualTo(quiz)
    }

    @Test
    fun `taxon-6 declares the same function body as quiz-4`() {
        val quiz = functionDefinition("db/changelog/quiz/db.changelog-quiz.yaml")
        val taxon = functionDefinition("db/changelog/taxon/db.changelog-taxon.yaml")
        assertThat(quiz).isNotNull()
        assertThat(taxon).isEqualTo(quiz)
    }
}
