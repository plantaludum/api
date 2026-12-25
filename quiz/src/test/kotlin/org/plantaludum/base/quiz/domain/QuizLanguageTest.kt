package org.plantaludum.base.quiz.domain

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import java.time.LocalDateTime

class QuizLanguageTest {

    private val now = LocalDateTime.now()

    private fun language(code: String) = either<ValidationErrors, QuizLanguage> { QuizLanguage.of(code) }

    private fun species() = either<ValidationErrors, List<QuizSpecies>> {
        (1L..4L).map { QuizSpecies.of("$it", emptyList()) }
    }.getOrNull()!!

    @Test
    fun `an ISO 639-3 code is a quiz language`() {
        listOf("fra", "eng", "deu", "nob").forEach { code ->
            assertThat(language(code).getOrNull()?.value, name = code).isEqualTo(code)
        }
    }

    @Test
    fun `anything else is refused`() {
        listOf("", "fr", "FRA", "fr-FR", "fran", "f1a", " fra", "und").forEach { code ->
            assertThat(language(code).isLeft(), name = "'$code'").isTrue()
        }
    }

    @Test
    fun `every quiz type carries the language it is built with`() {
        val french = language("fra").getOrNull()
        val quizzes = either<ValidationErrors, List<Quiz>> {
            listOf(
                UserRegisteredQuiz.of(
                    QuizId.generate(), "Q".toNonEmptyString(), QuizVisibility.GLOBAL, UserId.of("author-0001"),
                    species(), now, now, french,
                ),
                EditorialQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("editor-0001"), species(), now, now, french),
                SystemGeneratedQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("recipient-0001"), species(), now, now, french),
            )
        }.getOrNull()!!

        quizzes.forEach { assertThat(it.language?.value).isEqualTo("fra") }
    }

    @Test
    fun `a quiz built without a language has none`() {
        val quizzes = either<ValidationErrors, List<Quiz>> {
            listOf(
                UserRegisteredQuiz.of(
                    QuizId.generate(), "Q".toNonEmptyString(), QuizVisibility.GLOBAL, UserId.of("author-0001"),
                    species(), now, now,
                ),
                EditorialQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("editor-0001"), species(), now, now),
                SystemGeneratedQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("recipient-0001"), species(), now, now),
            )
        }.getOrNull()!!

        quizzes.forEach { assertThat(it.language).isNull() }
    }
}
