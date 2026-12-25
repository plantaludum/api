package org.plantaludum.base.quiz.application.mappers

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizLanguage
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import java.time.LocalDateTime

class QuizLanguageMapperTest {

    private val now = LocalDateTime.now()

    private fun quizzes(code: String?): List<Quiz> = either<ValidationErrors, List<Quiz>> {
        val language = code?.let { QuizLanguage.of(it) }
        val species = (1L..4L).map { QuizSpecies.of("$it", emptyList()) }
        listOf(
            UserRegisteredQuiz.of(
                QuizId.generate(), "Q".toNonEmptyString(), QuizVisibility.GLOBAL, UserId.of("author-0001"),
                species, now, now, language,
            ),
            EditorialQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("editor-0001"), species, now, now, language),
            SystemGeneratedQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("recipient-0001"), species, now, now, language),
        )
    }.getOrNull()!!

    @Test
    fun `the quiz and its detail carry the language of the quiz`() {
        quizzes("fra").forEach { quiz ->
            val dto = quiz.toDtoOut()
            assertThat(dto.language).isEqualTo("fra")
            assertThat(dto.toDetailDtoOut(emptyMap(), authorName = null, observations = emptyMap()).language).isEqualTo("fra")
        }
    }

    @Test
    fun `a quiz without a language gives a null language`() {
        quizzes(null).forEach { quiz ->
            val dto = quiz.toDtoOut()
            assertThat(dto.language).isNull()
            assertThat(dto.toDetailDtoOut(emptyMap(), authorName = null, observations = emptyMap()).language).isNull()
        }
    }
}
