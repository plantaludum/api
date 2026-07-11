package org.plantaludum.base.quiz.application.workflows

import org.plantaludum.base.quiz.application.workflows.like.LikeQuizUseCase
import org.plantaludum.base.quiz.application.workflows.like.UnlikeQuizUseCase
import org.plantaludum.base.quiz.application.workflows.like.GetLikedQuizzesUseCase
import org.plantaludum.base.quiz.application.workflows.game.RecordUserQuizGameUseCase
import org.plantaludum.base.quiz.application.workflows.game.GetUserQuizGameHistoryUseCase
import org.plantaludum.base.quiz.application.workflows.progression.GetUserQuizProgressionUseCase

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.GetLikedQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizProgressionQuery
import org.plantaludum.base.quiz.application.port.`in`.InvalidGameError
import org.plantaludum.base.quiz.application.port.`in`.InvalidGameErrorsError
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.QuizAlreadyLikedError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionUpdatedEvent
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameErrorDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UnknownQuizSpeciesError
import org.plantaludum.base.quiz.application.port.`in`.UnlikeQuizCommand
import org.plantaludum.base.quiz.application.port.out.game.FindUserQuizGamePort
import org.plantaludum.base.quiz.application.port.out.like.FindUserQuizLikePort
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.application.port.out.progression.FindUserQuizProgressionPort
import org.plantaludum.base.quiz.application.port.out.game.UserQuizGameEventPort
import org.plantaludum.base.quiz.application.port.out.like.UserQuizLikeEventPort
import org.plantaludum.base.quiz.application.port.out.progression.UserQuizProgressionEventPort
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.like.UserQuizLike
import org.plantaludum.base.quiz.domain.like.UserQuizLikeId
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDateTime

private const val USER = "user-1234"

private fun sampleQuiz(taxa: List<Long> = listOf(1L, 2L, 3L, 4L)): Quiz =
    either<ValidationErrors, UserRegisteredQuiz> {
        val now = LocalDateTime.now()
        UserRegisteredQuiz.of(
            id = QuizId.generate(),
            name = "Flore des prés".toNonEmptyString(),
            visibility = org.plantaludum.base.quiz.domain.QuizVisibility.GLOBAL,
            author = UserId.of("author-1"),
            species = taxa.map { QuizSpecies.of(it, emptyList()) },
            createdAt = now,
            updatedAt = now,
        )
    }.getOrNull()!!

private class PlayFakeFindQuizPort(private val quiz: Quiz?) : FindQuizPort {
    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(quiz)
    override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> =
        Either.Right(PagedResult(emptyList(), criteria.page.safePage, criteria.page.safeSize, 0L))
}

private class FakeFindUserQuizLikePort(
    private val existing: UserQuizLike? = null,
    private val all: List<UserQuizLike> = emptyList(),
) : FindUserQuizLikePort {
    override suspend fun findByUserAndQuiz(userId: String, quizId: String) = Either.Right(existing)
    override suspend fun findByUser(userId: String) = Either.Right(all)
}

private class FakeUserQuizLikeEventPort : UserQuizLikeEventPort {
    override suspend fun <T : UserQuizLikeEvent> handle(event: T): Either<WorkflowError, T> = Either.Right(event)
}

private class FakeFindUserQuizGamePort(private val games: List<UserQuizGame> = emptyList()) : FindUserQuizGamePort {
    override suspend fun findByUser(userId: String) = Either.Right(games)
    override suspend fun findByUserAndQuiz(userId: String, quizId: String) = Either.Right(games)
}

private class FakeUserQuizGameEventPort : UserQuizGameEventPort {
    override suspend fun <T : UserQuizGameEvent> handle(event: T): Either<WorkflowError, T> = Either.Right(event)
}

private class FakeFindUserQuizProgressionPort(private val existing: UserQuizProgression? = null) : FindUserQuizProgressionPort {
    override suspend fun findByUserAndQuiz(userId: String, quizId: String) = Either.Right(existing)
    override suspend fun findByUser(userId: String) = Either.Right(listOfNotNull(existing))
}

private class FakeUserQuizProgressionEventPort : UserQuizProgressionEventPort {
    var handled: UserQuizProgressionUpdatedEvent? = null
    override suspend fun <T : UserQuizProgressionEvent> handle(event: T): Either<WorkflowError, T> {
        if (event is UserQuizProgressionUpdatedEvent) handled = event
        return Either.Right(event)
    }
}

private fun gameDto(
    quizId: String,
    status: GameStatusDto = GameStatusDto.COMPLETED,
    score: Long = 100,
    errors: List<UserQuizGameErrorDtoIn> = emptyList(),
): RecordUserQuizGameDtoIn {
    val start = LocalDateTime.of(2026, 7, 6, 10, 0)
    return RecordUserQuizGameDtoIn(
        quizId = quizId,
        status = status,
        score = score,
        durationSeconds = 120,
        startedAt = start,
        finishedAt = start.plusMinutes(2),
        errors = errors,
    )
}

class RecordUserQuizGameUseCaseTest {

    private fun useCase(
        quiz: Quiz?,
        progressionPort: FakeUserQuizProgressionEventPort = FakeUserQuizProgressionEventPort(),
        existingProgression: UserQuizProgression? = null,
    ) = RecordUserQuizGameUseCase(
        PlayFakeFindQuizPort(quiz),
        FakeUserQuizGameEventPort(),
        FakeFindUserQuizProgressionPort(existingProgression),
        progressionPort,
    )

    @Test
    fun `records a completed game and updates progression`() {
        runBlocking {
            val quiz = sampleQuiz()
            val progressionPort = FakeUserQuizProgressionEventPort()
            val result = useCase(quiz, progressionPort).execute(
                RecordUserQuizGameCommand(USER, gameDto(quiz.id.value, errors = listOf(UserQuizGameErrorDtoIn(1L, 2L)))),
            )

            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.game.userId).isEqualTo(USER)
            assertThat(progressionPort.handled).isNotNull()
            assertThat(progressionPort.handled!!.progression.timesPlayed).isEqualTo(1)
        }
    }

    @Test
    fun `records an abandoned game without touching progression`() {
        runBlocking {
            val quiz = sampleQuiz()
            val progressionPort = FakeUserQuizProgressionEventPort()
            val result = useCase(quiz, progressionPort).execute(
                RecordUserQuizGameCommand(USER, gameDto(quiz.id.value, status = GameStatusDto.ABANDONED)),
            )

            assertThat(result.isRight()).isTrue()
            assertThat(progressionPort.handled).isNull()
        }
    }

    @Test
    fun `fails when the quiz does not exist`() {
        runBlocking {
            val result = useCase(quiz = null).execute(RecordUserQuizGameCommand(USER, gameDto(QuizId.generate().value)))
            assertThat((result as Either.Left).value).isInstanceOf(QuizNotFoundError::class)
        }
    }

    @Test
    fun `fails when an error references a taxon outside the quiz`() {
        runBlocking {
            val quiz = sampleQuiz(taxa = listOf(1L, 2L, 3L, 4L))
            val result = useCase(quiz).execute(
                RecordUserQuizGameCommand(USER, gameDto(quiz.id.value, errors = listOf(UserQuizGameErrorDtoIn(999L, 1L)))),
            )
            assertThat((result as Either.Left).value).isInstanceOf(UnknownQuizSpeciesError::class)
        }
    }

    @Test
    fun `fails when there are more errors than species`() {
        runBlocking {
            val quiz = sampleQuiz(taxa = listOf(1L, 2L, 3L, 4L))
            val tooMany = (1..5).map { UserQuizGameErrorDtoIn(it.toLong(), 99L) }
            val result = useCase(quiz).execute(RecordUserQuizGameCommand(USER, gameDto(quiz.id.value, errors = tooMany)))
            assertThat((result as Either.Left).value).isInstanceOf(InvalidGameErrorsError::class)
        }
    }

    @Test
    fun `fails on a negative score`() {
        runBlocking {
            val quiz = sampleQuiz()
            val result = useCase(quiz).execute(RecordUserQuizGameCommand(USER, gameDto(quiz.id.value, score = -1)))
            assertThat((result as Either.Left).value).isInstanceOf(InvalidGameError::class)
        }
    }
}

class LikeQuizUseCaseTest {

    @Test
    fun `likes a quiz`() {
        runBlocking {
            val quiz = sampleQuiz()
            val result = LikeQuizUseCase(PlayFakeFindQuizPort(quiz), FakeFindUserQuizLikePort(), FakeUserQuizLikeEventPort())
                .execute(LikeQuizCommand(USER, quiz.id.value))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.like.quizId).isEqualTo(quiz.id.value)
        }
    }

    @Test
    fun `fails to like a missing quiz`() {
        runBlocking {
            val result = LikeQuizUseCase(PlayFakeFindQuizPort(null), FakeFindUserQuizLikePort(), FakeUserQuizLikeEventPort())
                .execute(LikeQuizCommand(USER, QuizId.generate().value))
            assertThat((result as Either.Left).value).isInstanceOf(QuizNotFoundError::class)
        }
    }

    @Test
    fun `fails to like an already-liked quiz`() {
        runBlocking {
            val quiz = sampleQuiz()
            val existing = either<ValidationErrors, UserQuizLike> {
                UserQuizLike(UserQuizLikeId.generate(), UserId.of(USER), QuizId.of(quiz.id.value), LocalDateTime.now())
            }.getOrNull()!!
            val result = LikeQuizUseCase(PlayFakeFindQuizPort(quiz), FakeFindUserQuizLikePort(existing = existing), FakeUserQuizLikeEventPort())
                .execute(LikeQuizCommand(USER, quiz.id.value))
            assertThat((result as Either.Left).value).isInstanceOf(QuizAlreadyLikedError::class)
        }
    }
}

class UnlikeQuizUseCaseTest {

    @Test
    fun `fails to unlike a quiz that is not liked`() {
        runBlocking {
            val result = UnlikeQuizUseCase(FakeFindUserQuizLikePort(), FakeUserQuizLikeEventPort())
                .execute(UnlikeQuizCommand(USER, QuizId.generate().value))
            assertThat((result as Either.Left).value).isInstanceOf(UserQuizLikeNotFoundError::class)
        }
    }
}

class QuizPlayReadUseCasesTest {

    @Test
    fun `lists liked quizzes`() {
        runBlocking {
            val like = either<ValidationErrors, UserQuizLike> {
                UserQuizLike(UserQuizLikeId.generate(), UserId.of(USER), QuizId.generate(), LocalDateTime.now())
            }.getOrNull()!!
            val result = GetLikedQuizzesUseCase(FakeFindUserQuizLikePort(all = listOf(like)))
                .execute(GetLikedQuizzesQuery(USER))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.likes.size).isEqualTo(1)
        }
    }

    @Test
    fun `game history is empty for a fresh user`() {
        runBlocking {
            val result = GetUserQuizGameHistoryUseCase(FakeFindUserQuizGamePort()).execute(GetUserQuizGameHistoryQuery(USER))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.games.size).isEqualTo(0)
        }
    }

    @Test
    fun `progression list is empty for a fresh user`() {
        runBlocking {
            val result = GetUserQuizProgressionUseCase(FakeFindUserQuizProgressionPort()).execute(GetUserQuizProgressionQuery(USER))
            assertThat(result.isRight()).isTrue()
            assertThat((result as Either.Right).value.progressions.size).isEqualTo(0)
        }
    }
}
