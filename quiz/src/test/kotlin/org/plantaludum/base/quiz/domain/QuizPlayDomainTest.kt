package org.plantaludum.base.quiz.domain

import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import java.time.LocalDateTime

class UserQuizGameErrorTest {

    @Test
    fun `rejects an error whose correct and answered taxa are equal`() {
        val result = either<ValidationErrors, UserQuizGameError> { UserQuizGameError.of("42", "42") }
        assertThat(result.isLeft()).isTrue()
    }

    @Test
    fun `builds an error for two distinct taxa`() {
        val result = either<ValidationErrors, UserQuizGameError> { UserQuizGameError.of("42", "7") }
        assertThat(result.isRight()).isTrue()
    }
}

class UserQuizGameTest {

    private val userId = either<ValidationErrors, UserId> { UserId.of("user-1234") }.getOrNull()!!
    private val quizId = QuizId.generate()
    private val start = LocalDateTime.of(2026, 7, 6, 10, 0)
    private val end = start.plusMinutes(3)

    private fun build(
        score: Long = 100,
        duration: Long = 180,
        startedAt: LocalDateTime = start,
        finishedAt: LocalDateTime = end,
    ) = either<ValidationErrors, UserQuizGame> {
        UserQuizGame.of(
            id = UserQuizGameId.generate(),
            userId = userId,
            quizId = quizId,
            status = GameStatus.COMPLETED,
            score = score,
            durationSeconds = duration,
            startedAt = startedAt,
            finishedAt = finishedAt,
            errors = emptyList(),
        )
    }

    @Test
    fun `builds a valid completed game`() {
        assertThat(build().isRight()).isTrue()
    }

    @Test
    fun `rejects a negative score`() {
        assertThat(build(score = -1).isLeft()).isTrue()
    }

    @Test
    fun `rejects a negative duration`() {
        assertThat(build(duration = -1).isLeft()).isTrue()
    }

    @Test
    fun `rejects a game that finished before it started`() {
        assertThat(build(startedAt = end, finishedAt = start).isLeft()).isTrue()
    }
}

class UserQuizProgressionTest {

    private val userId = either<ValidationErrors, UserId> { UserId.of("user-1234") }.getOrNull()!!
    private val quizId = QuizId.generate()
    private val t0 = LocalDateTime.of(2026, 7, 6, 10, 0)

    @Test
    fun `first completion seeds the stats`() {
        val progression = UserQuizProgression.firstCompletion(userId, quizId, score = 80, at = t0)
        assertThat(progression.bestScore).isEqualTo(80)
        assertThat(progression.timesPlayed).isEqualTo(1)
        assertThat(progression.lastPlayedAt).isEqualTo(t0)
    }

    @Test
    fun `recordCompletion increments plays, keeps the best score, and advances the timestamp`() {
        val t1 = t0.plusDays(1)
        val updated = UserQuizProgression.firstCompletion(userId, quizId, score = 80, at = t0)
            .recordCompletion(score = 50, at = t1)

        assertThat(updated.timesPlayed).isEqualTo(2)
        assertThat(updated.bestScore).isEqualTo(80) // 50 < 80, best unchanged
        assertThat(updated.lastPlayedAt).isEqualTo(t1)
    }

    @Test
    fun `recordCompletion raises the best score when beaten`() {
        val updated = UserQuizProgression.firstCompletion(userId, quizId, score = 80, at = t0)
            .recordCompletion(score = 95, at = t0.plusDays(1))

        assertThat(updated.bestScore).isEqualTo(95)
        assertThat(95 < updated.bestScore).isFalse()
    }
}

class QuizVisibilityTest {

    private val caller = "caller-0001"
    private val friend = "friend-0001"
    private val stranger = "stranger-0001"
    private val friends = setOf(friend)

    private fun species() = either<ValidationErrors, List<QuizSpecies>> {
        listOf(1L, 2L, 3L, 4L).map { QuizSpecies.of("$it", emptyList()) }
    }.getOrNull()!!

    private fun registered(visibility: QuizVisibility, author: String): Quiz =
        either<ValidationErrors, Quiz> {
            val now = LocalDateTime.now()
            UserRegisteredQuiz.of(
                QuizId.generate(), "Flore".toNonEmptyString(), visibility, UserId.of(author), species(), now, now,
            )
        }.getOrNull()!!

    @Test
    fun `an editorial quiz is visible to anyone`() {
        val quiz = either<ValidationErrors, Quiz> {
            val now = LocalDateTime.now()
            EditorialQuiz.of(QuizId.generate(), "Officiel".toNonEmptyString(), UserId.of("editor-0001"), species(), now, now)
        }.getOrNull()!!
        assertThat(quiz.isVisibleTo(caller, emptySet())).isTrue()
    }

    @Test
    fun `a system generated quiz is never visible, not even to its recipient`() {
        val quiz = either<ValidationErrors, Quiz> {
            val now = LocalDateTime.now()
            SystemGeneratedQuiz.of(QuizId.generate(), "Perso".toNonEmptyString(), UserId.of(caller), species(), now, now)
        }.getOrNull()!!
        assertThat(quiz.isVisibleTo(caller, friends)).isFalse()
    }

    @Test
    fun `a global quiz of a stranger is visible`() {
        assertThat(registered(QuizVisibility.GLOBAL, stranger).isVisibleTo(caller, friends)).isTrue()
    }

    @Test
    fun `unlisted and private quizzes of a stranger are not visible`() {
        assertThat(registered(QuizVisibility.UNLISTED, stranger).isVisibleTo(caller, friends)).isFalse()
        assertThat(registered(QuizVisibility.PRIVATE, stranger).isVisibleTo(caller, friends)).isFalse()
    }

    @Test
    fun `the author sees every visibility of their own quizzes`() {
        QuizVisibility.entries.forEach { visibility ->
            assertThat(registered(visibility, caller).isVisibleTo(caller, emptySet())).isTrue()
        }
    }

    @Test
    fun `a friend quiz is visible to an accepted friend only`() {
        assertThat(registered(QuizVisibility.FRIEND, friend).isVisibleTo(caller, friends)).isTrue()
        assertThat(registered(QuizVisibility.FRIEND, stranger).isVisibleTo(caller, friends)).isFalse()
    }

    @Test
    fun `private and unlisted quizzes of a friend are not visible`() {
        assertThat(registered(QuizVisibility.PRIVATE, friend).isVisibleTo(caller, friends)).isFalse()
        assertThat(registered(QuizVisibility.UNLISTED, friend).isVisibleTo(caller, friends)).isFalse()
    }
}
