package org.plantaludum.base.quiz.domain

import org.plantaludum.base.quiz.domain.game.GameErrorReason
import org.plantaludum.base.quiz.domain.game.GameLevel
import org.plantaludum.base.quiz.domain.game.GameNames
import org.plantaludum.base.quiz.domain.game.GameSettings
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.quiz.domain.game.answeredTaxonId
import org.plantaludum.base.quiz.domain.game.ensureWithinQuestionsPerPlant
import org.plantaludum.base.quiz.domain.game.reason

import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import java.time.Instant
import java.time.LocalDateTime

class UserQuizGameErrorTest {

    private fun build(correct: String, reason: GameErrorReason, answered: String?) =
        either<ValidationErrors, UserQuizGameError> { UserQuizGameError.of(correct, reason, answered) }

    @Test
    fun `builds a wrong answer with the taxon answered`() {
        val error = build("3W7ZK", GameErrorReason.WRONG_ANSWER, "6Z5L7").getOrNull()!!
        assertThat(error.reason).isEqualTo(GameErrorReason.WRONG_ANSWER)
        assertThat(error.answeredTaxonId?.value).isEqualTo("6Z5L7")
    }

    @Test
    fun `builds a skipped question and a question out of time without an answered taxon`() {
        listOf(GameErrorReason.SKIPPED, GameErrorReason.TIME_UP).forEach { reason ->
            val error = build("3W7ZK", reason, null).getOrNull()!!
            assertThat(error.reason).isEqualTo(reason)
            assertThat(error.answeredTaxonId).isNull()
        }
    }

    @Test
    fun `rejects a wrong answer without the taxon answered`() {
        assertThat(build("3W7ZK", GameErrorReason.WRONG_ANSWER, null).isLeft()).isTrue()
    }

    @Test
    fun `rejects a skipped question and a question out of time with an answered taxon`() {
        assertThat(build("3W7ZK", GameErrorReason.SKIPPED, "6Z5L7").isLeft()).isTrue()
        assertThat(build("3W7ZK", GameErrorReason.TIME_UP, "6Z5L7").isLeft()).isTrue()
    }

    @Test
    fun `rejects a wrong answer whose correct and answered taxa are equal`() {
        assertThat(build("3W7ZK", GameErrorReason.WRONG_ANSWER, "3W7ZK").isLeft()).isTrue()
    }

    @Test
    fun `rejects a malformed answered taxon id`() {
        assertThat(build("3W7ZK", GameErrorReason.WRONG_ANSWER, "").isLeft()).isTrue()
        assertThat(build("3W7ZK", GameErrorReason.WRONG_ANSWER, "abc def").isLeft()).isTrue()
    }

    @Test
    fun `accepts two mistakes on one species and rejects a third`() {
        fun mistakes(count: Int) = either<ValidationErrors, Unit> {
            List(count) { UserQuizGameError.of("3W7ZK", GameErrorReason.SKIPPED, null) }.ensureWithinQuestionsPerPlant()
        }
        assertThat(mistakes(2).isRight()).isTrue()
        assertThat(mistakes(3).isLeft()).isTrue()
    }
}

class GameSettingsTest {

    private fun build(plantCount: Int = 8, photosPerQuestion: Int = 2, timeLimitSeconds: Int? = null) =
        either<ValidationErrors, GameSettings> {
            GameSettings.of(GameLevel.CUSTOM, plantCount, photosPerQuestion, GameNames.BOTH, timeLimitSeconds)
        }

    @Test
    fun `builds the settings of an Expert game`() {
        val settings = either<ValidationErrors, GameSettings> {
            GameSettings.of(GameLevel.EXPERT, 10, 1, GameNames.SCIENTIFIC, 20)
        }.getOrNull()!!
        assertThat(settings.level).isEqualTo(GameLevel.EXPERT)
        assertThat(settings.plantCount).isEqualTo(10)
        assertThat(settings.photosPerQuestion).isEqualTo(1)
        assertThat(settings.names).isEqualTo(GameNames.SCIENTIFIC)
        assertThat(settings.timeLimitSeconds).isEqualTo(20)
    }

    @Test
    fun `accepts every level and every choice of names`() {
        GameLevel.entries.forEach { level ->
            GameNames.entries.forEach { names ->
                assertThat(either<ValidationErrors, GameSettings> { GameSettings.of(level, 4, 3, names, null) }.isRight()).isTrue()
            }
        }
    }

    @Test
    fun `rejects fewer than four plants`() {
        assertThat(build(plantCount = 4).isRight()).isTrue()
        assertThat(build(plantCount = 3).isLeft()).isTrue()
    }

    @Test
    fun `rejects more plants than the quiz has species`() {
        val settings = build(plantCount = 8).getOrNull()!!
        assertThat(either<ValidationErrors, Unit> { settings.ensureFits(8) }.isRight()).isTrue()
        assertThat(either<ValidationErrors, Unit> { settings.ensureFits(6) }.isLeft()).isTrue()
    }

    @Test
    fun `rejects photos per question outside one to three`() {
        assertThat(build(photosPerQuestion = 0).isLeft()).isTrue()
        assertThat(build(photosPerQuestion = 1).isRight()).isTrue()
        assertThat(build(photosPerQuestion = 3).isRight()).isTrue()
        assertThat(build(photosPerQuestion = 4).isLeft()).isTrue()
    }

    @Test
    fun `rejects a time limit that is not positive and accepts no limit`() {
        assertThat(build(timeLimitSeconds = null).isRight()).isTrue()
        assertThat(build(timeLimitSeconds = 20).isRight()).isTrue()
        assertThat(build(timeLimitSeconds = 0).isLeft()).isTrue()
        assertThat(build(timeLimitSeconds = -5).isLeft()).isTrue()
    }
}

class UserQuizGameTest {

    private val userId = either<ValidationErrors, UserId> { UserId.of("user-1234") }.getOrNull()!!
    private val quizId = QuizId.generate()
    private val start = Instant.parse("2026-07-06T10:00:00Z")
    private val end = start.plusSeconds(180)

    private fun mistakes(count: Int) = either<ValidationErrors, List<UserQuizGameError>> {
        // Two mistakes per species at most, so the species changes every second mistake.
        List(count) { UserQuizGameError.of("T${it / 2}", GameErrorReason.SKIPPED, null) }
    }.getOrNull()!!

    private fun build(
        status: GameStatus = GameStatus.COMPLETED,
        plantCount: Int = 8,
        questionCount: Int = 16,
        rightAnswerCount: Int = 13,
        mistakeCount: Int = 3,
        duration: Long = 180,
        startedAt: Instant = start,
        finishedAt: Instant = end,
    ) = either<ValidationErrors, UserQuizGame> {
        UserQuizGame.of(
            id = UserQuizGameId.generate(),
            userId = userId,
            quizId = quizId,
            status = status,
            settings = GameSettings.of(GameLevel.DISCOVERY, plantCount, 3, GameNames.BOTH, null),
            questionCount = questionCount,
            rightAnswerCount = rightAnswerCount,
            durationSeconds = duration,
            startedAt = startedAt,
            finishedAt = finishedAt,
            errors = mistakes(mistakeCount),
        )
    }

    @Test
    fun `builds a completed game of 16 questions with 13 right answers and three mistakes`() {
        val game = build().getOrNull()!!
        assertThat(game.questionCount).isEqualTo(16)
        assertThat(game.rightAnswerCount).isEqualTo(13)
        assertThat(game.errors.size).isEqualTo(3)
    }

    @Test
    fun `builds a flawless game without any mistake`() {
        assertThat(build(rightAnswerCount = 16, mistakeCount = 0).isRight()).isTrue()
    }

    @Test
    fun `rejects a game without questions`() {
        assertThat(build(questionCount = 0, rightAnswerCount = 0, mistakeCount = 0).isLeft()).isTrue()
    }

    @Test
    fun `rejects more than two questions per plant played`() {
        assertThat(build(plantCount = 4, questionCount = 8, rightAnswerCount = 8, mistakeCount = 0).isRight()).isTrue()
        assertThat(build(plantCount = 4, questionCount = 9, rightAnswerCount = 9, mistakeCount = 0).isLeft()).isTrue()
    }

    @Test
    fun `accepts a game of eight questions with two mistakes on each of its four plants`() {
        assertThat(build(plantCount = 4, questionCount = 8, rightAnswerCount = 0, mistakeCount = 8).isRight()).isTrue()
    }

    @Test
    fun `rejects a negative number of right answers`() {
        assertThat(build(status = GameStatus.ABANDONED, rightAnswerCount = -1, mistakeCount = 0).isLeft()).isTrue()
    }

    @Test
    fun `rejects a completed game whose right answers and mistakes do not add up to its questions`() {
        assertThat(build(rightAnswerCount = 13, mistakeCount = 2).isLeft()).isTrue()
        assertThat(build(rightAnswerCount = 14, mistakeCount = 3).isLeft()).isTrue()
    }

    @Test
    fun `accepts an abandoned game with fewer answers than questions`() {
        assertThat(build(status = GameStatus.ABANDONED, rightAnswerCount = 5, mistakeCount = 1).isRight()).isTrue()
        assertThat(build(status = GameStatus.ABANDONED, rightAnswerCount = 0, mistakeCount = 0).isRight()).isTrue()
    }

    @Test
    fun `rejects an abandoned game with more answers than questions`() {
        assertThat(build(status = GameStatus.ABANDONED, rightAnswerCount = 14, mistakeCount = 3).isLeft()).isTrue()
    }

    @Test
    fun `rejects a negative duration`() {
        assertThat(build(duration = -1).isLeft()).isTrue()
    }

    @Test
    fun `rejects a game that finished before it started`() {
        assertThat(build(startedAt = end, finishedAt = start).isLeft()).isTrue()
    }

    @Test
    fun `accepts a duration of zero and equal start and end times`() {
        assertThat(build(duration = 0, startedAt = start, finishedAt = start).isRight()).isTrue()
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
