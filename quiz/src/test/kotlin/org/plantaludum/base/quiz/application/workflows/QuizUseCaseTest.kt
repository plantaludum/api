package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotInstanceOf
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
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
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

private fun speciesDtos(n: Int) = (1..n).map { QuizSpeciesDtoIn(taxonId = "$it", observationIds = emptyList()) }

private class FakeQuizEventPort : QuizEventPort {
  override suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T> = Either.Right(event)
}

private class FakeFindQuizPort(private val quiz: Quiz?) : FindQuizPort {
  override suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>> = TODO()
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
  fun `the created quiz carries the language of the command`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Flore des prés", visibility = "GLOBAL", species = speciesDtos(4))

      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto, language = "fra"))

      assertThat((result as Either.Right).value.quizDto.language).isEqualTo("fra")
    }
  }

  @Test
  fun `a quiz created without a language has none`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Flore des prés", visibility = "GLOBAL", species = speciesDtos(4))

      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto))

      assertThat((result as Either.Right).value.quizDto.language).isEqualTo(null)
    }
  }

  @Test
  fun `rejects a language that is not an ISO 639-3 code`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Flore des prés", visibility = "GLOBAL", species = speciesDtos(4))

      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto, language = "fr-FR"))

      assertThat(result.isLeft()).isTrue()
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
  fun `accepts a quiz with the maximum number of species`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Dix espèces", visibility = "GLOBAL", species = speciesDtos(10))
      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto))

      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value.quizDto.species.size).isEqualTo(10)
    }
  }

  @Test
  fun `rejects a quiz with more than the maximum species`() {
    runBlocking {
      val dto = CreateQuizDtoIn(name = "Trop long", visibility = "GLOBAL", species = speciesDtos(11))
      val result = useCase.execute(CreateQuizCommand(AUTHOR, dto))

      assertThat(result.isLeft()).isTrue()
      val error = (result as Either.Left).value
      assertThat(error).isInstanceOf(ApplicationError.Validation::class)
      assertThat(error.message).contains("at most 10 species, got 11")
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

  private val stranger = "stranger-0001"
  private val friend = "friend-0001"

  private fun registered(visibility: QuizVisibility = QuizVisibility.GLOBAL, author: String = AUTHOR): Quiz =
    either<ValidationErrors, UserRegisteredQuiz> {
      val now = LocalDateTime.now()
      UserRegisteredQuiz.of(
        id = QuizId.generate(),
        name = "Flore des prés".toNonEmptyString(),
        visibility = visibility,
        author = UserId.of(author),
        species = (1..4).map { QuizSpecies.of("$it", emptyList()) },
        createdAt = now,
        updatedAt = now,
      )
    }.getOrNull()!!

  private fun systemGenerated(recipient: String): Quiz = either<ValidationErrors, Quiz> {
    val now = LocalDateTime.now()
    SystemGeneratedQuiz.of(
      QuizId.generate(), "Perso".toNonEmptyString(), UserId.of(recipient),
      (1..4).map { QuizSpecies.of("$it", emptyList()) }, now, now,
    )
  }.getOrNull()!!

  private fun get(
    quiz: Quiz?,
    callerId: String?,
    friendshipApi: ReadFakeFriendshipApi = ReadFakeFriendshipApi(),
  ) = runBlocking {
    GetQuizUseCase(FakeFindQuizPort(quiz), friendshipApi)
      .execute(GetQuizWithIdQuery(quiz?.id?.value ?: UUID.randomUUID().toString(), callerId))
  }

  private fun assertNotFound(result: Either<ApplicationError, *>) {
    assertThat(result.isLeft()).isTrue()
    val error = (result as Either.Left).value
    assertThat(error).isInstanceOf(QuizNotFoundError::class)
  }

  @Test
  fun `returns the quiz when found`() {
    val quiz = registered()
    val result = get(quiz, callerId = null)

    assertThat(result.isRight()).isTrue()
    assertThat((result as Either.Right).value.quizDto.id).isEqualTo(quiz.id.value)
  }

  @Test
  fun `returns not found when the quiz is missing`() {
    assertNotFound(get(null, callerId = AUTHOR))
  }

  @Test
  fun `an unreadable quiz gets the same error as an unknown id`() {
    val unknown = (get(null, callerId = stranger) as Either.Left).value
    val hidden = (get(registered(QuizVisibility.PRIVATE), callerId = stranger) as Either.Left).value

    assertThat(hidden).isInstanceOf(QuizNotFoundError::class)
    assertThat(hidden.code).isEqualTo(unknown.code)
    assertThat(hidden.message.substringBefore(" for id")).isEqualTo(unknown.message.substringBefore(" for id"))
  }

  @Test
  fun `private, unlisted and system quizzes of others are not readable`() {
    assertNotFound(get(registered(QuizVisibility.PRIVATE), callerId = stranger))
    assertNotFound(get(registered(QuizVisibility.UNLISTED), callerId = stranger))
    assertNotFound(get(systemGenerated(AUTHOR), callerId = stranger))
    assertNotFound(get(registered(QuizVisibility.FRIEND), callerId = stranger))
  }

  @Test
  fun `an anonymous caller reads global quizzes only`() {
    assertThat(get(registered(QuizVisibility.GLOBAL), callerId = null).isRight()).isTrue()
    assertNotFound(get(registered(QuizVisibility.UNLISTED), callerId = null))
    assertNotFound(get(registered(QuizVisibility.FRIEND), callerId = null))
  }

  @Test
  fun `the author, an accepted friend and the recipient read their quizzes`() {
    assertThat(get(registered(QuizVisibility.PRIVATE), callerId = AUTHOR).isRight()).isTrue()
    val friends = ReadFakeFriendshipApi(mapOf(friend to setOf(AUTHOR)))
    assertThat(get(registered(QuizVisibility.FRIEND), callerId = friend, friendshipApi = friends).isRight()).isTrue()
    assertThat(get(systemGenerated(stranger), callerId = stranger).isRight()).isTrue()
  }

  @Test
  fun `friends are only resolved for a friend quiz of another author`() {
    val friendshipApi = ReadFakeFriendshipApi()
    get(registered(QuizVisibility.GLOBAL), callerId = stranger, friendshipApi = friendshipApi)
    get(registered(QuizVisibility.FRIEND), callerId = AUTHOR, friendshipApi = friendshipApi)
    get(registered(QuizVisibility.FRIEND), callerId = null, friendshipApi = friendshipApi)
    get(systemGenerated(stranger), callerId = stranger, friendshipApi = friendshipApi)
    assertThat(friendshipApi.getFriendsCalls).isEqualTo(0)

    get(registered(QuizVisibility.FRIEND), callerId = stranger, friendshipApi = friendshipApi)
    assertThat(friendshipApi.getFriendsCalls).isEqualTo(1)
  }

  @Test
  fun `a friendship outage fails the read instead of answering not found`() {
    val result = get(registered(QuizVisibility.FRIEND), callerId = stranger, friendshipApi = ReadFakeFriendshipApi(failing = true))

    assertThat(result.isLeft()).isTrue()
    assertThat((result as Either.Left).value).isNotInstanceOf(QuizNotFoundError::class)
  }
}
