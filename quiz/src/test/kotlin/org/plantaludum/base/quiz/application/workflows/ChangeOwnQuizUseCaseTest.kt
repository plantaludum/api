package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.DeleteQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.QuizDeletedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.QuizSpeciesDtoIn
import org.plantaludum.base.quiz.application.port.`in`.QuizUpdatedEvent
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizDtoIn
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.application.port.out.QuizMissing
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizLanguage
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

private const val OWNER = "owner-0001"
private const val STRANGER = "stranger-0001"
private val CREATED: LocalDateTime = LocalDateTime.of(2026, 6, 1, 12, 0)

private class OneQuizPort(private val quiz: Quiz?) : FindQuizPort {
  override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(quiz?.takeIf { it.id.value == id })
  override suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>> = TODO()
  override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> = TODO()
}

private class RecordingEventPort(private val failure: WorkflowError? = null) : QuizEventPort {
  val events = mutableListOf<QuizEvent>()
  override suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T> {
    failure?.let { return Either.Left(it) }
    events += event
    return Either.Right(event)
  }
}

private fun <Q : Quiz> valid(build: context(arrow.core.raise.Raise<ValidationErrors>) () -> Q): Q =
  either<ValidationErrors, Q> { build() }.getOrNull()!!

private fun registered(visibility: QuizVisibility = QuizVisibility.GLOBAL, taxa: List<String> = listOf("A", "B", "C", "D", "E")): UserRegisteredQuiz =
  valid {
    UserRegisteredQuiz.of(
      QuizId.generate(), "Flore".toNonEmptyString(), visibility, UserId.of(OWNER),
      taxa.map { QuizSpecies.of(it, emptyList()) }, CREATED, CREATED, QuizLanguage.of("fra"),
    )
  }

private fun official(): Quiz = valid {
  EditorialQuiz.of(
    QuizId.generate(), "Officiel".toNonEmptyString(), UserId.of("editor-0001"),
    (1..4).map { QuizSpecies.of("$it", emptyList()) }, CREATED, CREATED,
  )
}

private fun generatedFor(recipient: String): Quiz = valid {
  SystemGeneratedQuiz.of(
    QuizId.generate(), "Perso".toNonEmptyString(), UserId.of(recipient),
    (1..4).map { QuizSpecies.of("$it", emptyList()) }, CREATED, CREATED,
  )
}

private fun body(
  name: String = "Flore",
  visibility: String = "GLOBAL",
  taxa: List<String> = listOf("A", "B", "C", "D", "E"),
) = UpdateQuizDtoIn(name, visibility, taxa.map { QuizSpeciesDtoIn(it) })

private fun ApplicationError.comparedTo(quizId: String) = Triple(this::class, code, message.replace(quizId, "<id>"))

class UpdateQuizUseCaseTest {

  private val port = RecordingEventPort()

  private fun update(
    quiz: Quiz?,
    dto: UpdateQuizDtoIn = body(),
    callerId: String = OWNER,
    quizId: String = quiz?.id?.value ?: QuizId.generate().value,
    friendshipApi: ReadFakeFriendshipApi = ReadFakeFriendshipApi(),
    eventPort: QuizEventPort = port,
  ) = runBlocking {
    UpdateQuizUseCase(OneQuizPort(quiz), eventPort, friendshipApi).execute(UpdateQuizCommand(quizId, callerId, dto))
  }

  private fun updated(quiz: Quiz, dto: UpdateQuizDtoIn): QuizUpdatedEvent = (update(quiz, dto) as Either.Right).value

  private fun refused(quiz: Quiz?, dto: UpdateQuizDtoIn = body(), callerId: String = STRANGER, friends: ReadFakeFriendshipApi = ReadFakeFriendshipApi()): ApplicationError {
    val error = (update(quiz, dto, callerId, friendshipApi = friends) as Either.Left).value
    assertThat(port.events).isEmpty()
    return error
  }

  @Test
  fun `a rename keeps the values an edit never changes and adds no species`() {
    val quiz = registered()

    val event = updated(quiz, body(name = "Flore des Alpes", visibility = "PRIVATE"))

    assertThat(event.quizDto.name).isEqualTo("Flore des Alpes")
    assertThat(event.quizDto.visibility).isEqualTo("PRIVATE")
    assertThat(event.quizDto.id).isEqualTo(quiz.id.value)
    assertThat(event.quizDto.author).isEqualTo(OWNER)
    assertThat(event.quizDto.language).isEqualTo("fra")
    assertThat(event.quizDto.createdAt).isEqualTo(CREATED)
    assertThat(event.quizDto.updatedAt.isAfter(CREATED)).isEqualTo(true)
    assertThat(event.addedTaxonIds).isEmpty()
    assertThat(event.speciesChanged).isEqualTo(false)
    assertThat(port.events).containsExactly(event)
  }

  @Test
  fun `a new order alone is not a change of species`() {
    val event = updated(registered(), body(taxa = listOf("E", "D", "C", "B", "A")))

    assertThat(event.quizDto.species.map { it.taxonId }).containsExactly("E", "D", "C", "B", "A")
    assertThat(event.addedTaxonIds).isEmpty()
    assertThat(event.speciesChanged).isEqualTo(false)
  }

  @Test
  fun `a removal and two additions report the two added species once each`() {
    val event = updated(registered(), body(taxa = listOf("A", "B", "C", "D", "F", "G")))

    assertThat(event.addedTaxonIds).containsExactly("F", "G")
    assertThat(event.speciesChanged).isEqualTo(true)
  }

  @Test
  fun `a removal alone is a change of species without an addition`() {
    val event = updated(registered(), body(taxa = listOf("A", "B", "C", "D")))

    assertThat(event.addedTaxonIds).isEmpty()
    assertThat(event.speciesChanged).isEqualTo(true)
  }

  @Test
  fun `invalid bodies are refused with the messages of the creation`() {
    listOf(
      body(taxa = listOf("A", "B", "C")),
      body(taxa = (1..11).map { "T$it" }),
      body(name = ""),
      body(visibility = "NOPE"),
      body(taxa = listOf("not a taxon", "B", "C", "D")),
    ).forEach { dto ->
      val onCreation = runBlocking {
        CreateQuizUseCase(RecordingEventPort()).execute(CreateQuizCommand(OWNER, CreateQuizDtoIn(dto.name, dto.visibility, dto.species)))
      }
      val error = refused(registered(), dto, callerId = OWNER)
      assertThat(error).isInstanceOf(ApplicationError.Validation::class)
      assertThat(error).isEqualTo((onCreation as Either.Left).value)
    }
  }

  @Test
  fun `an unreadable quiz gets the same error as an unknown id`() {
    val hidden = registered(QuizVisibility.PRIVATE)
    val hiddenError = refused(hidden)
    val unknownId = QuizId.generate().value
    val unknownError = (update(null, callerId = STRANGER, quizId = unknownId) as Either.Left).value

    assertThat(hiddenError).isInstanceOf(QuizNotFoundError::class)
    assertThat(hiddenError.comparedTo(hidden.id.value)).isEqualTo(unknownError.comparedTo(unknownId))
    assertThat(refused(generatedFor(OWNER))).isInstanceOf(QuizNotFoundError::class)
  }

  @Test
  fun `a readable quiz the caller did not author is forbidden, before its body is validated`() {
    val friends = ReadFakeFriendshipApi(mapOf(STRANGER to setOf(OWNER)))
    listOf(registered(), registered(QuizVisibility.FRIEND), official(), generatedFor(STRANGER)).forEach { quiz ->
      listOf(body(), body(name = "", taxa = emptyList())).forEach { dto ->
        val error = refused(quiz, dto, friends = friends)
        assertThat(error).isInstanceOf(ApplicationError.Forbidden::class)
        assertThat(error.code).isEqualTo("FORBIDDEN")
      }
    }
  }

  @Test
  fun `friends that cannot be resolved fail the edit`() {
    val error = refused(registered(QuizVisibility.FRIEND), friends = ReadFakeFriendshipApi(failing = true))

    assertThat(error).isInstanceOf(ApplicationError.Unexpected::class)
  }

  @Test
  fun `a quiz deleted before the write gets the error of an unknown id`() {
    val quiz = registered()
    val error = (update(quiz, eventPort = RecordingEventPort(QuizMissing(quiz.id.value))) as Either.Left).value

    assertThat(error).isInstanceOf(QuizNotFoundError::class)
  }
}

class DeleteQuizUseCaseTest {

  private val port = RecordingEventPort()

  private fun delete(quiz: Quiz?, callerId: String, friends: ReadFakeFriendshipApi = ReadFakeFriendshipApi(), eventPort: QuizEventPort = port) =
    runBlocking {
      DeleteQuizUseCase(OneQuizPort(quiz), eventPort, friends)
        .execute(DeleteQuizCommand(quiz?.id?.value ?: QuizId.generate().value, callerId))
    }

  @Test
  fun `the author deletes a quiz of any visibility`() {
    QuizVisibility.entries.forEach { visibility ->
      val quiz = registered(visibility)
      assertThat((delete(quiz, OWNER) as Either.Right).value.quizId).isEqualTo(quiz.id.value)
      assertThat((port.events.last() as QuizDeletedEvent).quizId).isEqualTo(quiz.id.value)
    }
  }

  @Test
  fun `a quiz that is unreadable or not owned emits nothing`() {
    listOf(null, registered(QuizVisibility.PRIVATE), registered(QuizVisibility.UNLISTED), generatedFor(OWNER)).forEach {
      assertThat((delete(it, STRANGER) as Either.Left).value).isInstanceOf(QuizNotFoundError::class)
    }
    listOf(registered(), official(), generatedFor(STRANGER)).forEach {
      assertThat((delete(it, STRANGER) as Either.Left).value).isInstanceOf(ApplicationError.Forbidden::class)
    }
    val unresolved = delete(registered(QuizVisibility.FRIEND), STRANGER, ReadFakeFriendshipApi(failing = true))
    assertThat((unresolved as Either.Left).value).isInstanceOf(ApplicationError.Unexpected::class)
    assertThat(port.events).isEmpty()
  }

  @Test
  fun `a quiz deleted by a simultaneous request gets the error of an unknown id`() {
    val quiz = registered()
    val result = delete(quiz, OWNER, eventPort = RecordingEventPort(QuizMissing(quiz.id.value)))

    assertThat((result as Either.Left).value).isInstanceOf(QuizNotFoundError::class)
  }
}
