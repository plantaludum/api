package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.PreviewImagesRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.GameErrorReasonDto
import org.plantaludum.base.quiz.application.port.`in`.GameIdConflictError
import org.plantaludum.base.quiz.application.port.`in`.GameLevelDto
import org.plantaludum.base.quiz.application.port.`in`.GameNamesDto
import org.plantaludum.base.quiz.application.port.`in`.GameSettingsDto
import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizProgressionQuery
import org.plantaludum.base.quiz.application.port.`in`.InvalidGameError
import org.plantaludum.base.quiz.application.port.`in`.InvalidGameErrorsError
import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UnknownQuizSpeciesError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameErrorDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameRecordedEvent
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.application.port.out.game.FindUserQuizGamePort
import org.plantaludum.base.quiz.application.port.out.game.GameRecording
import org.plantaludum.base.quiz.application.port.out.game.RecordUserQuizGamePort
import org.plantaludum.base.quiz.application.port.out.progression.FindUserQuizProgressionPort
import org.plantaludum.base.quiz.application.workflows.game.GetUserQuizGameHistoryUseCase
import org.plantaludum.base.quiz.application.workflows.game.RecordUserQuizGameUseCase
import org.plantaludum.base.quiz.application.workflows.progression.GetUserQuizProgressionUseCase
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.quiz.domain.game.GameLevel
import org.plantaludum.base.quiz.domain.game.GameNames
import org.plantaludum.base.quiz.domain.game.GameSettings
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

private const val PLAYER = "player-1234"
private const val OTHER_AUTHOR = "author-0001"
private const val FRIEND_AUTHOR = "friend-0001"

private fun quiz(
    visibility: QuizVisibility = QuizVisibility.GLOBAL,
    author: String = OTHER_AUTHOR,
    taxa: List<String> = (1..8).map { "T$it" },
    name: String = "Flore des prés",
    speciesChangedAt: Instant? = null,
): Quiz = either<ValidationErrors, Quiz> {
    val now = LocalDateTime.now()
    UserRegisteredQuiz.of(
        QuizId.generate(), name.toNonEmptyString(), visibility, UserId.of(author),
        taxa.map { QuizSpecies.of(it, emptyList()) }, now, now, speciesChangedAt = speciesChangedAt,
    )
}.getOrNull()!!

private class GameFakeFindQuizPort(private val quizzes: List<Quiz>) : FindQuizPort {
    var findByIdsCalls = mutableListOf<Set<String>>()
    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(quizzes.firstOrNull { it.id.value == id })
    override suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>> {
        findByIdsCalls += ids
        return Either.Right(quizzes.filter { it.id.value in ids })
    }
    override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> = TODO()
}

private class FakeRecordUserQuizGamePort(
    private val outcome: (UserQuizGame) -> GameRecording = { GameRecording.Created(it) },
) : RecordUserQuizGamePort {
    val recorded = mutableListOf<UserQuizGame>()
    override suspend fun record(game: UserQuizGame): Either<WorkflowError, GameRecording> {
        recorded += game
        return Either.Right(outcome(game))
    }
}

private val START: Instant = Instant.parse("2026-07-06T10:00:00Z")

private fun wrong(correct: String, answered: String?) = UserQuizGameErrorDtoIn(correct, GameErrorReasonDto.WRONG_ANSWER, answered)

private fun gameDto(
    quizId: String,
    id: String = UUID.randomUUID().toString(),
    status: GameStatusDto = GameStatusDto.COMPLETED,
    plantCount: Int = 8,
    photosPerQuestion: Int = 3,
    timeLimitSeconds: Int? = null,
    questionCount: Int = 16,
    errors: List<UserQuizGameErrorDtoIn> = emptyList(),
    rightAnswerCount: Int = questionCount - errors.size,
    durationSeconds: Long = 120,
    startedAt: Instant = START,
    finishedAt: Instant = START.plusSeconds(120),
) = RecordUserQuizGameDtoIn(
    id = id,
    quizId = quizId,
    status = status,
    settings = GameSettingsDto(GameLevelDto.DISCOVERY, plantCount, photosPerQuestion, GameNamesDto.BOTH, timeLimitSeconds),
    questionCount = questionCount,
    rightAnswerCount = rightAnswerCount,
    durationSeconds = durationSeconds,
    startedAt = startedAt,
    finishedAt = finishedAt,
    errors = errors,
)

class RecordUserQuizGameUseCaseTest {

    private val played = quiz()
    private val port = FakeRecordUserQuizGamePort()

    private suspend fun record(dto: RecordUserQuizGameDtoIn, recordPort: RecordUserQuizGamePort = port, quizzes: List<Quiz> = listOf(played)) =
        RecordUserQuizGameUseCase(GameFakeFindQuizPort(quizzes), recordPort).execute(RecordUserQuizGameCommand(PLAYER, dto))

    private suspend fun rejected(dto: RecordUserQuizGameDtoIn): Any {
        val result = record(dto)
        assertThat(port.recorded).isEmpty()
        return (result as Either.Left).value
    }

    @Test
    fun `records a completed game of 16 questions with 13 right answers and three mistakes`() {
        runBlocking {
            val dto = gameDto(
                played.id.value,
                errors = listOf(
                    wrong("T1", "T2"),
                    UserQuizGameErrorDtoIn("T3", GameErrorReasonDto.SKIPPED),
                    UserQuizGameErrorDtoIn("T4", GameErrorReasonDto.TIME_UP),
                ),
            )
            val event = (record(dto) as Either.Right).value

            assertThat(event.created).isTrue()
            assertThat(event.game.id).isEqualTo(dto.id)
            assertThat(event.game.userId).isEqualTo(PLAYER)
            assertThat(event.game.questionCount).isEqualTo(16)
            assertThat(event.game.rightAnswerCount).isEqualTo(13)
            assertThat(event.game.settings).isEqualTo(dto.settings)
            assertThat(event.game.errors.map { it.reason }).containsExactly(
                GameErrorReasonDto.WRONG_ANSWER, GameErrorReasonDto.SKIPPED, GameErrorReasonDto.TIME_UP,
            )
            assertThat(event.game.errors.map { it.answeredTaxonId }).containsExactly("T2", null, null)
            assertThat(port.recorded.single().id.value).isEqualTo(dto.id)
        }
    }

    @Test
    fun `records a flawless game sent without its list of mistakes`() {
        runBlocking {
            val event = (record(gameDto(played.id.value)) as Either.Right).value
            assertThat(event.game.errors).isEmpty()
        }
    }

    @Test
    fun `a game already recorded by the same user is returned as first recorded`() {
        runBlocking {
            val stored = either<ValidationErrors, UserQuizGame> {
                UserQuizGame.of(
                    UserQuizGameId.generate(), UserId.of(PLAYER), QuizId.of(played.id.value), GameStatus.COMPLETED,
                    GameSettings.of(GameLevel.EXPERT, 4, 1, GameNames.SCIENTIFIC, 20), 8, 8, 60, START, START.plusSeconds(60), emptyList(),
                )
            }.getOrNull()!!
            val event = (record(
                gameDto(played.id.value, id = stored.id.value),
                recordPort = FakeRecordUserQuizGamePort { GameRecording.AlreadyRecorded(stored) },
            ) as Either.Right).value

            assertThat(event.created).isFalse()
            assertThat(event.game.questionCount).isEqualTo(8)
            assertThat(event.game.settings.level).isEqualTo(GameLevelDto.EXPERT)
        }
    }

    @Test
    fun `a game id recorded by another user is a conflict that shows nothing of the other game`() {
        runBlocking {
            val dto = gameDto(played.id.value)
            val error = (record(dto, recordPort = FakeRecordUserQuizGamePort { GameRecording.IdOwnedByAnotherUser }) as Either.Left).value

            assertThat(error).isInstanceOf(GameIdConflictError::class)
            assertThat(error.code).isEqualTo("GAME_ID_CONFLICT")
            assertThat(error.message).isEqualTo("The game id ${dto.id} is already used")
        }
    }

    @Test
    fun `fails when the quiz does not exist, before the content is checked`() {
        runBlocking {
            val invalid = gameDto(QuizId.generate().value, durationSeconds = -1)
            assertThat(rejected(invalid)).isInstanceOf(QuizNotFoundError::class)
        }
    }

    @Test
    fun `a second sending with an invalid content is refused like a first one`() {
        runBlocking {
            val alreadyStored = FakeRecordUserQuizGamePort { error("the id must not be looked up for an invalid game") }
            val result = record(gameDto(played.id.value, durationSeconds = -1), recordPort = alreadyStored)
            assertThat((result as Either.Left).value).isInstanceOf(InvalidGameError::class)
            assertThat(alreadyStored.recorded).isEmpty()
        }
    }

    @Test
    fun `refuses a missing or malformed game id`() {
        runBlocking {
            assertThat(rejected(gameDto(played.id.value, id = "not-a-uuid"))).isInstanceOf(InvalidGameError::class)
            assertThat(rejected(gameDto(played.id.value, id = ""))).isInstanceOf(InvalidGameError::class)
        }
    }

    @Test
    fun `refuses a mistake whose correct species is not in the quiz`() {
        runBlocking {
            val error = rejected(gameDto(played.id.value, errors = listOf(wrong("T99", "T1"))))
            assertThat(error).isInstanceOf(UnknownQuizSpeciesError::class)
        }
    }

    @Test
    fun `accepts a wrong answer whose answered taxon is outside the quiz`() {
        runBlocking {
            assertThat(record(gameDto(played.id.value, errors = listOf(wrong("T1", "6Z5L7")))).isRight()).isTrue()
        }
    }

    @Test
    fun `accepts two mistakes per species on a game of eight questions on four species`() {
        runBlocking {
            val four = quiz(taxa = listOf("T1", "T2", "T3", "T4"))
            val errors = listOf("T1", "T2", "T3", "T4").flatMap { listOf(wrong(it, "6Z5L7"), wrong(it, "7AAA")) }
            val result = record(gameDto(four.id.value, plantCount = 4, questionCount = 8, errors = errors), quizzes = listOf(four))
            assertThat(result.isRight()).isTrue()
        }
    }

    @Test
    fun `refuses three mistakes on the same species`() {
        runBlocking {
            val errors = List(3) { UserQuizGameErrorDtoIn("T1", GameErrorReasonDto.SKIPPED) }
            assertThat(rejected(gameDto(played.id.value, errors = errors))).isInstanceOf(InvalidGameErrorsError::class)
        }
    }

    @Test
    fun `refuses inconsistent mistakes`() {
        runBlocking {
            listOf(
                wrong("T1", "T1"),
                wrong("T1", ""),
                wrong("T1", null),
                UserQuizGameErrorDtoIn("T1", GameErrorReasonDto.SKIPPED, "T2"),
                UserQuizGameErrorDtoIn("T1", GameErrorReasonDto.TIME_UP, "T2"),
            ).forEach { mistake ->
                assertThat(rejected(gameDto(played.id.value, errors = listOf(mistake)))).isInstanceOf(InvalidGameErrorsError::class)
            }
        }
    }

    @Test
    fun `refuses numbers that do not add up`() {
        runBlocking {
            val twoMistakes = listOf(wrong("T1", "T2"), wrong("T3", "T4"))
            val error = rejected(gameDto(played.id.value, questionCount = 16, rightAnswerCount = 13, errors = twoMistakes))
            assertThat(error).isInstanceOf(InvalidGameError::class)
        }
    }

    @Test
    fun `accepts a game abandoned halfway`() {
        runBlocking {
            val dto = gameDto(
                played.id.value, status = GameStatusDto.ABANDONED, questionCount = 16, rightAnswerCount = 5,
                errors = listOf(wrong("T1", "T2")),
            )
            assertThat(record(dto).isRight()).isTrue()
        }
    }

    @Test
    fun `refuses a game of four plants with nine questions`() {
        runBlocking {
            assertThat(rejected(gameDto(played.id.value, plantCount = 4, questionCount = 9))).isInstanceOf(InvalidGameError::class)
        }
    }

    @Test
    fun `refuses invalid settings`() {
        runBlocking {
            val six = quiz(taxa = (1..6).map { "T$it" })
            val tooManyPlants = RecordUserQuizGameUseCase(GameFakeFindQuizPort(listOf(six)), port)
                .execute(RecordUserQuizGameCommand(PLAYER, gameDto(six.id.value, plantCount = 8)))
            assertThat((tooManyPlants as Either.Left).value).isInstanceOf(InvalidGameError::class)

            listOf(
                gameDto(played.id.value, plantCount = 3, questionCount = 6),
                gameDto(played.id.value, photosPerQuestion = 0),
                gameDto(played.id.value, photosPerQuestion = 4),
                gameDto(played.id.value, timeLimitSeconds = 0),
            ).forEach { assertThat(rejected(it)).isInstanceOf(InvalidGameError::class) }
        }
    }

    @Test
    fun `refuses a negative duration and an end before the start, and accepts zero values`() {
        runBlocking {
            assertThat(rejected(gameDto(played.id.value, durationSeconds = -1))).isInstanceOf(InvalidGameError::class)
            assertThat(rejected(gameDto(played.id.value, finishedAt = START.minusSeconds(1)))).isInstanceOf(InvalidGameError::class)
            assertThat(record(gameDto(played.id.value, durationSeconds = 0, finishedAt = START)).isRight()).isTrue()
        }
    }

    private suspend fun recordOnFiveSpecies(
        speciesChangedAt: Instant?,
        plantCount: Int = 4,
        errors: List<UserQuizGameErrorDtoIn> = emptyList(),
    ): Either<ApplicationError, UserQuizGameRecordedEvent> {
        val edited = quiz(taxa = (1..5).map { "T$it" }, speciesChangedAt = speciesChangedAt)
        val dto = gameDto(edited.id.value, plantCount = plantCount, questionCount = plantCount * 2, errors = errors)
        return record(dto, quizzes = listOf(edited))
    }

    @Test
    fun `accepts a mistake on a removed species when the game started before the change`() {
        runBlocking {
            val result = recordOnFiveSpecies(START.plusSeconds(1), errors = listOf(wrong("T8", "T1")))

            assertThat((result as Either.Right).value.game.errors.single().correctTaxonId).isEqualTo("T8")
        }
    }

    @Test
    fun `refuses a mistake on a removed species when the game started at or after the change`() {
        runBlocking {
            listOf(START, START.minusSeconds(1)).forEach { changedAt ->
                val result = recordOnFiveSpecies(changedAt, errors = listOf(wrong("T8", "T1")))
                assertThat((result as Either.Left).value).isInstanceOf(UnknownQuizSpeciesError::class)
            }
        }
    }

    @Test
    fun `accepts the plants of a quiz shortened during the game, up to the largest quiz`() {
        runBlocking {
            assertThat(recordOnFiveSpecies(START.plusSeconds(1), plantCount = 8).isRight()).isTrue()
            assertThat(recordOnFiveSpecies(START.plusSeconds(1), plantCount = 10).isRight()).isTrue()
            val tooMany = recordOnFiveSpecies(START.plusSeconds(1), plantCount = 11)
            assertThat((tooMany as Either.Left).value).isInstanceOf(InvalidGameError::class)
        }
    }

    @Test
    fun `still refuses a malformed correct species on a game started before the change`() {
        runBlocking {
            val result = recordOnFiveSpecies(START.plusSeconds(1), errors = listOf(wrong("not a taxon", "T1")))
            assertThat((result as Either.Left).value).isInstanceOf(InvalidGameErrorsError::class)
        }
    }

    @Test
    fun `keeps both checks on a quiz whose species never changed`() {
        runBlocking {
            val mistake = recordOnFiveSpecies(speciesChangedAt = null, errors = listOf(wrong("T8", "T1")))
            assertThat((mistake as Either.Left).value).isInstanceOf(UnknownQuizSpeciesError::class)
            val plants = recordOnFiveSpecies(speciesChangedAt = null, plantCount = 8)
            assertThat((plants as Either.Left).value).isInstanceOf(InvalidGameError::class)
        }
    }
}

private class HistoryFakeFindUserQuizGamePort(private val games: List<UserQuizGame>) : FindUserQuizGamePort {
    var lastQuizId: String? = null
    var lastPage: PageQuery? = null
    var lastStatus: GameStatus? = null
    override suspend fun findPage(
        userId: String,
        quizId: String?,
        status: GameStatus?,
        page: PageQuery,
    ): Either<WorkflowError, PagedResult<UserQuizGame>> {
        lastQuizId = quizId
        lastStatus = status
        lastPage = page
        return Either.Right(PagedResult.of(games, page, 25L))
    }
}

private class HistoryFakeObservationApi(private val previews: Map<String, MediaDtoOut>, private val failing: Boolean = false) : ObservationApi {
    var requestedTaxonIds: List<String>? = null
    override suspend fun getPreviewImagesForTaxa(query: GetPreviewImagesForTaxaQuery) =
        if (failing) Either.Left(org.plantaludum.common.application.error.ApplicationError.Unexpected(message = "cache down"))
        else PreviewImagesRetrievedEvent(previews.filterKeys { it in query.taxonIds }).right().also { requestedTaxonIds = query.taxonIds }
    override suspend fun getSearchPreviews(query: GetSearchPreviewsQuery) = TODO()
    override suspend fun getImagesForTaxon(query: GetImagesForTaxonQuery) = TODO()
    override suspend fun ingestObservationsForTaxon(command: IngestObservationsForTaxonCommand) = TODO()
    override suspend fun refreshTaxonMedia(command: RefreshTaxonMediaCommand) = TODO()
    override suspend fun getObservationsForTaxa(query: GetObservationsForTaxaQuery) = TODO()
    override suspend fun drawPhotosForTaxa(query: org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery): Nothing = TODO()
    override suspend fun getCachedImagesForTaxa(query: GetCachedImagesForTaxaQuery) = TODO()
}

private fun photo(url: String) = MediaDtoOut(url, "StillImage", "© Jane Doe (CC BY 4.0)", "CC_BY_4_0", true)

private fun gameOn(quiz: Quiz): UserQuizGame = either<ValidationErrors, UserQuizGame> {
    UserQuizGame.of(
        UserQuizGameId.generate(), UserId.of(PLAYER), QuizId.of(quiz.id.value), GameStatus.COMPLETED,
        GameSettings.of(GameLevel.DISCOVERY, 4, 3, GameNames.BOTH, null), 8, 8, 60, START, START.plusSeconds(60), emptyList(),
    )
}.getOrNull()!!

class GetUserQuizGameHistoryUseCaseTest {

    private suspend fun history(
        quizzes: List<Quiz>,
        friendshipApi: ReadFakeFriendshipApi = ReadFakeFriendshipApi(),
        observationApi: HistoryFakeObservationApi = HistoryFakeObservationApi(emptyMap()),
        games: List<UserQuizGame> = quizzes.map { gameOn(it) },
        knownQuizzes: List<Quiz> = quizzes,
    ) = GetUserQuizGameHistoryUseCase(
        HistoryFakeFindUserQuizGamePort(games), GameFakeFindQuizPort(knownQuizzes), friendshipApi, observationApi,
    ).execute(GetUserQuizGameHistoryQuery(PLAYER))

    @Test
    fun `a game on a readable quiz carries the name of the quiz and a photo with its credit`() {
        runBlocking {
            val played = quiz(name = "Arbres de France", taxa = listOf("T1", "T2", "T3", "T4"))
            val observationApi = HistoryFakeObservationApi(mapOf("T2" to photo("u2"), "T3" to photo("u3")))

            val item = (history(listOf(played), observationApi = observationApi) as Either.Right).value.games.items.single()

            assertThat(item.quizName).isEqualTo("Arbres de France")
            assertThat(item.quizPhoto).isEqualTo(photo("u2"))
            assertThat(item.quizPhoto!!.attributionText).isEqualTo("© Jane Doe (CC BY 4.0)")
            assertThat(observationApi.requestedTaxonIds).isEqualTo(listOf("T1", "T2", "T3", "T4"))
        }
    }

    @Test
    fun `a readable quiz without a stored photo has a name and no photo, even when the lookup fails`() {
        runBlocking {
            val played = quiz()
            val withoutPhoto = (history(listOf(played)) as Either.Right).value.games.items.single()
            assertThat(withoutPhoto.quizName).isEqualTo("Flore des prés")
            assertThat(withoutPhoto.quizPhoto).isNull()

            val lookupDown = history(listOf(played), observationApi = HistoryFakeObservationApi(emptyMap(), failing = true))
            assertThat((lookupDown as Either.Right).value.games.items.single().quizPhoto).isNull()
        }
    }

    @Test
    fun `a game on a private quiz of another user is listed with neither the name nor a photo`() {
        runBlocking {
            val private = quiz(visibility = QuizVisibility.PRIVATE)
            val observationApi = HistoryFakeObservationApi(mapOf("T1" to photo("u1")))

            val item = (history(listOf(private), observationApi = observationApi) as Either.Right).value.games.items.single()

            assertThat(item.quizId).isEqualTo(private.id.value)
            assertThat(item.quizName).isNull()
            assertThat(item.quizPhoto).isNull()
            assertThat(observationApi.requestedTaxonIds).isNull()
        }
    }

    @Test
    fun `a game on a deleted quiz is listed with neither the name nor a photo`() {
        runBlocking {
            val deleted = quiz()
            val item = (history(listOf(deleted), knownQuizzes = emptyList()) as Either.Right).value.games.items.single()
            assertThat(item.quizName).isNull()
        }
    }

    @Test
    fun `a FRIEND quiz is named for an accepted friend only, and the friends are resolved once`() {
        runBlocking {
            val ofFriend = quiz(visibility = QuizVisibility.FRIEND, author = FRIEND_AUTHOR, name = "Chez un ami")
            val ofStranger = quiz(visibility = QuizVisibility.FRIEND, author = OTHER_AUTHOR, name = "Chez un inconnu")
            val friendshipApi = ReadFakeFriendshipApi(acceptedFriendsOf = mapOf(PLAYER to setOf(FRIEND_AUTHOR)))

            val items = (history(listOf(ofFriend, ofStranger, ofFriend), friendshipApi) as Either.Right).value.games.items

            assertThat(items.map { it.quizName }).containsExactly("Chez un ami", null, "Chez un ami")
            assertThat(friendshipApi.getFriendsCalls).isEqualTo(1)
        }
    }

    @Test
    fun `the friends are not resolved when no quiz of the page needs them`() {
        runBlocking {
            val friendshipApi = ReadFakeFriendshipApi(failing = true)
            val own = quiz(visibility = QuizVisibility.FRIEND, author = PLAYER, name = "Le mien")

            val items = (history(listOf(quiz(), own, quiz(visibility = QuizVisibility.PRIVATE)), friendshipApi) as Either.Right).value.games.items

            assertThat(items.map { it.quizName }).containsExactly("Flore des prés", "Le mien", null)
            assertThat(friendshipApi.getFriendsCalls).isEqualTo(0)
        }
    }

    @Test
    fun `friends that cannot be resolved fail the history instead of hiding or showing the quiz`() {
        runBlocking {
            val ofFriend = quiz(visibility = QuizVisibility.FRIEND, author = FRIEND_AUTHOR)
            val result = history(listOf(ofFriend), ReadFakeFriendshipApi(failing = true))

            assertThat(result.isLeft()).isTrue()
            assertThat((result as Either.Left).value).isNotInstanceOf(QuizNotFoundError::class)
        }
    }

    @Test
    fun `the page and the quiz filter reach the port, and the page carries its number, size and total`() {
        runBlocking {
            val played = quiz()
            val games = HistoryFakeFindUserQuizGamePort(listOf(gameOn(played)))
            val quizzes = GameFakeFindQuizPort(listOf(played))
            val result = GetUserQuizGameHistoryUseCase(games, quizzes, ReadFakeFriendshipApi(), HistoryFakeObservationApi(emptyMap()))
                .execute(GetUserQuizGameHistoryQuery(PLAYER, quizId = played.id.value, page = PageQuery(page = 1, size = 20)))

            val page = (result as Either.Right).value.games
            assertThat(games.lastQuizId).isEqualTo(played.id.value)
            assertThat(games.lastStatus).isNull()
            assertThat(games.lastPage).isEqualTo(PageQuery(page = 1, size = 20))
            assertThat(page.page).isEqualTo(1)
            assertThat(page.size).isEqualTo(20)
            assertThat(page.totalElements).isEqualTo(25L)
            assertThat(quizzes.findByIdsCalls).containsExactly(setOf(played.id.value))
        }
    }

    @Test
    fun `a completed game on a quiz the caller can no longer read is still listed when the status is set`() {
        runBlocking {
            val madePrivate = quiz(visibility = QuizVisibility.PRIVATE)
            val games = HistoryFakeFindUserQuizGamePort(listOf(gameOn(madePrivate)))
            val observationApi = HistoryFakeObservationApi(mapOf("T1" to photo("u1")))
            val result = GetUserQuizGameHistoryUseCase(games, GameFakeFindQuizPort(listOf(madePrivate)), ReadFakeFriendshipApi(), observationApi)
                .execute(GetUserQuizGameHistoryQuery(PLAYER, status = GameStatusDto.COMPLETED))

            val item = (result as Either.Right).value.games.items.single()
            assertThat(games.lastStatus).isEqualTo(GameStatus.COMPLETED)
            assertThat(item.quizId).isEqualTo(madePrivate.id.value)
            assertThat(item.status).isEqualTo(GameStatusDto.COMPLETED)
            assertThat(item.quizName).isNull()
            assertThat(item.quizPhoto).isNull()
        }
    }

    @Test
    fun `the history of a user without a game is an empty page`() {
        runBlocking {
            val result = history(emptyList())
            assertThat((result as Either.Right).value.games.items).isEmpty()
        }
    }
}

private class FakeFindUserQuizProgressionPort(private val existing: UserQuizProgression? = null) : FindUserQuizProgressionPort {
    override suspend fun findByUserAndQuiz(userId: String, quizId: String) = Either.Right(existing)
    override suspend fun findByUser(userId: String) = Either.Right(listOfNotNull(existing))
}

class GetUserQuizProgressionUseCaseTest {

    @Test
    fun `progression list is empty for a fresh user`() {
        runBlocking {
            val result = GetUserQuizProgressionUseCase(FakeFindUserQuizProgressionPort()).execute(GetUserQuizProgressionQuery(PLAYER))
            assertThat((result as Either.Right).value.progressions).isEmpty()
        }
    }
}
