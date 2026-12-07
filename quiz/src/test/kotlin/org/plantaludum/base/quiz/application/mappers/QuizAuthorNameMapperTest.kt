package org.plantaludum.base.quiz.application.mappers

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.toNonEmptyString
import java.time.LocalDateTime

/** EXP-02C (Q5=B): only a community quiz can carry an author name. */
class QuizAuthorNameMapperTest {

    private val now = LocalDateTime.now()
    context(_: arrow.core.raise.Raise<org.plantaludum.common.types.ValidationErrors>)
    private fun species() = (1L..4L).map { QuizSpecies.of(it, emptyList()) }
    private val names = mapOf(
        "community-author" to "instelce",
        "438bc830-df5e-3c75-baad-be64b1f08d1e" to "should-never-show",
        "assigned-user-1" to "should-never-show-either",
    )

    @Test
    fun `a community quiz gets its author's username when known`() {
        val quiz = either {
            UserRegisteredQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), QuizVisibility.GLOBAL, UserId.of("community-author"), species(), now, now)
        }.getOrNull()!!
        assertThat(quiz.toDtoOut(authorNames = names).authorName).isEqualTo("instelce")
        assertThat(quiz.toDtoOut().authorName).isNull()
    }

    @Test
    fun `an editorial quiz never has a name`() {
        val quiz = either {
            EditorialQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("438bc830-df5e-3c75-baad-be64b1f08d1e"), species(), now, now)
        }.getOrNull()!!
        val dto = quiz.toDtoOut(authorNames = names)
        assertThat(dto.authorName).isNull()
        assertThat(dto.author).isEqualTo("438bc830-df5e-3c75-baad-be64b1f08d1e")
    }

    @Test
    fun `a system-generated quiz never has a name and does not leak its recipient`() {
        val quiz = either {
            SystemGeneratedQuiz.of(QuizId.generate(), "Q".toNonEmptyString(), UserId.of("assigned-user-1"), species(), now, now)
        }.getOrNull()!!
        val dto = quiz.toDtoOut(authorNames = names)
        assertThat(dto.authorName).isNull()
        assertThat(dto.author).isNull()
    }
}
