package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.QuizSpeciesDtoIn
import org.plantaludum.base.quiz.application.port.`in`.QuizType
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDateTime
import java.util.UUID

private const val AUTHOR = "user-12345"

private fun speciesDtos(n: Int) = (1..n).map { QuizSpeciesDtoIn(taxonId = it.toLong(), observationIds = emptyList()) }

private class FakeQuizEventPort : QuizEventPort {
  override suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T> = Either.Right(event)
}

private class FakeFindQuizPort(private val quiz: Quiz?) : FindQuizPort {
  override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(quiz)
  override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> =
    Either.Right(PagedResult(emptyList(), criteria.page.safePage, criteria.page.safeSize, 0L))
}

class CreateQuizUseCaseTest {
  private val useCase = CreateQuizUseCase(FakeQuizEventPort())

  @Test
  fun `creates a user-registered quiz with a generated uuid id`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Flore des prés", visibility = "GLOBAL", species = speciesDtos(4))
      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto))

      assertThat(result.isRight()).isTrue()
      val event = (result as Either.Right).value
      assertThat(event.quizDto.type).isEqualTo(QuizType.USER_REGISTERED)
      assertThat(event.quizDto.author).isEqualTo(AUTHOR)
      assertThat(event.quizDto.assignedTo).isEqualTo(null)
      UUID.fromString(event.quizDto.id) // generated id is a valid UUID (throws otherwise)
    }
  }

  @Test
  fun `rejects a quiz with fewer than the minimum species`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Trop court", visibility = "GLOBAL", species = speciesDtos(3))
      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto))

      assertThat(result.isLeft()).isTrue()
      assertThat((result as Either.Left).value).isInstanceOf(ApplicationError.Validation::class)
    }
  }

  @Test
  fun `rejects an invalid visibility value`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Mauvaise visi", visibility = "NOPE", species = speciesDtos(4))
      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto))

      assertThat(result.isLeft()).isTrue()
      assertThat((result as Either.Left).value).isInstanceOf(ApplicationError.Validation::class)
    }
  }
}

class GetQuizUseCaseTest {

  private fun sampleQuiz(): Quiz = either<ValidationErrors, UserRegisteredQuiz> {
    val now = LocalDateTime.now()
    UserRegisteredQuiz.of(
      id = QuizId.generate(),
      name = "Flore des prés".toNonEmptyString(),
      visibility = QuizVisibility.GLOBAL,
      author = UserId.of(AUTHOR),
      species = (1..4).map { QuizSpecies.of(it.toLong(), emptyList()) },
      createdAt = now,
      updatedAt = now,
    )
  }.getOrNull()!!

  @Test
  fun `returns the quiz when found`() {
    runBlocking {
      val quiz = sampleQuiz()
      val result = GetQuizUseCase(FakeFindQuizPort(quiz)).execute(GetQuizWithIdQuery(quiz.id.value))

      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value.quizDto.id).isEqualTo(quiz.id.value)
    }
  }

  @Test
  fun `returns not found when the quiz is missing`() {
    runBlocking {
      val result = GetQuizUseCase(FakeFindQuizPort(null)).execute(GetQuizWithIdQuery(UUID.randomUUID().toString()))

      assertThat(result.isLeft()).isTrue()
      assertThat((result as Either.Left).value).isInstanceOf(QuizNotFoundError::class)
    }
  }
}
