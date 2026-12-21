package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.PhotosDrawnEvent
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.SpeciesImageDtoOut
import org.plantaludum.base.observation.application.port.`in`.SpeciesObservationDtoOut
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.GetQuizGamePhotosQuery
import org.plantaludum.base.quiz.application.port.`in`.InvalidGamePhotosRequestError
import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.SeenPhotosDtoIn
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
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

private const val CALLER = "caller-0001"
private const val AUTHOR = "author-0001"

private class PhotosFindQuizPort(private val quiz: Quiz?) : FindQuizPort {
  override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(quiz?.takeIf { it.id.value == id })
  override suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>> = TODO()
  override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> = TODO()
}

private fun photo(id: Long) = SpeciesObservationDtoOut(
  id = id,
  image = SpeciesImageDtoOut("https://example.org/$id.jpg", "Alex — CC_BY", "CC_BY", "Alex"),
  eventDate = "2021-05-21", eventTime = null, countryCode = "FR", locality = null, institutionCode = "iNaturalist",
)

private class PhotosObservationApi(
  private val stored: Map<String, List<Long>> = emptyMap(),
  private val failing: Boolean = false,
) : ObservationApi {
  var lastQuery: DrawPhotosForTaxaQuery? = null
  override suspend fun drawPhotosForTaxa(query: DrawPhotosForTaxaQuery): Either<ApplicationError, PhotosDrawnEvent> {
    lastQuery = query
    if (failing) return Either.Left(ApplicationError.Unexpected(message = "database down"))
    return PhotosDrawnEvent(query.taxonIds.associateWith { stored[it].orEmpty().take(query.perTaxon).map(::photo) }).right()
  }
  override suspend fun getPreviewImagesForTaxa(query: GetPreviewImagesForTaxaQuery) = TODO()
  override suspend fun getSearchPreviews(query: GetSearchPreviewsQuery) = TODO()
  override suspend fun getImagesForTaxon(query: GetImagesForTaxonQuery) = TODO()
  override suspend fun ingestObservationsForTaxon(command: IngestObservationsForTaxonCommand) = TODO()
  override suspend fun refreshTaxonMedia(command: RefreshTaxonMediaCommand) = TODO()
  override suspend fun getObservationsForTaxa(query: GetObservationsForTaxaQuery) = TODO()
  override suspend fun getCachedImagesForTaxa(query: GetCachedImagesForTaxaQuery) = TODO()
}

class GetQuizGamePhotosUseCaseTest {

  private fun quiz(
    visibility: QuizVisibility = QuizVisibility.GLOBAL,
    pinned: Map<String, List<Long>> = emptyMap(),
  ): Quiz = either<ValidationErrors, Quiz> {
    val now = LocalDateTime.now()
    val species = listOf("T1", "T2", "T3", "T4").map { QuizSpecies.of(it, pinned[it].orEmpty()) }
    UserRegisteredQuiz.of(QuizId.generate(), "Flore des prés".toNonEmptyString(), visibility, UserId.of(AUTHOR), species, now, now)
  }.getOrNull()!!

  private fun photos(
    quiz: Quiz,
    observationApi: PhotosObservationApi = PhotosObservationApi(),
    friendshipApi: ReadFakeFriendshipApi = ReadFakeFriendshipApi(),
    callerId: String? = null,
    photosPerSpecies: Int = 6,
    seen: List<SeenPhotosDtoIn> = emptyList(),
    quizId: String = quiz.id.value,
  ) = runBlocking {
    GetQuizGamePhotosUseCase(GetQuizUseCase(PhotosFindQuizPort(quiz), friendshipApi), observationApi)
      .execute(GetQuizGamePhotosQuery(quizId, callerId, photosPerSpecies, seen))
  }

  @Test
  fun `a guest gets one entry per species of a GLOBAL quiz, in the quiz order`() {
    val observationApi = PhotosObservationApi(mapOf("T1" to listOf(11L, 12L), "T3" to (30L..40L).toList()))

    val species = (photos(quiz(), observationApi, photosPerSpecies = 6) as Either.Right).value.photos.species

    assertThat(species.map { it.taxonId }).containsExactly("T1", "T2", "T3", "T4")
    assertThat(species[0].photos.map { it.id }).containsExactly(11L, 12L)
    assertThat(species[1].photos).isEmpty()
    assertThat(species[2].photos.size).isEqualTo(6)
    assertThat(species[0].photos.first().image.attributionText).isEqualTo("Alex — CC_BY")
    assertThat(observationApi.lastQuery!!.perTaxon).isEqualTo(6)
  }

  @Test
  fun `the seen photos reach the draw per species, and a species outside the quiz is ignored`() {
    val observationApi = PhotosObservationApi()
    val seen = listOf(
      SeenPhotosDtoIn("T1", listOf(3L, 1L)),
      SeenPhotosDtoIn("T9", listOf(7L)),
      SeenPhotosDtoIn("T1", listOf(2L)),
    )

    assertThat(photos(quiz(), observationApi, seen = seen).isRight()).isTrue()

    assertThat(observationApi.lastQuery!!.seen).isEqualTo(mapOf("T1" to listOf(3L, 1L, 2L)))
  }

  @Test
  fun `the photos pinned by the author have no priority`() {
    val observationApi = PhotosObservationApi(mapOf("T1" to listOf(11L)))

    val species = (photos(quiz(pinned = mapOf("T1" to listOf(99L))), observationApi) as Either.Right).value.photos.species

    assertThat(species.first().photos.map { it.id }).containsExactly(11L)
  }

  @Test
  fun `0 and 7 photos per species are refused before the quiz is read`() {
    listOf(0, 7, -1).forEach { count ->
      val observationApi = PhotosObservationApi()
      val error = (photos(quiz(), observationApi, photosPerSpecies = count) as Either.Left).value
      assertThat(error).isInstanceOf(InvalidGamePhotosRequestError::class)
      assertThat(error.code).isEqualTo("INVALID_GAME_PHOTOS_REQUEST")
      assertThat(observationApi.lastQuery).isNull()
    }
    listOf(1, 6).forEach { assertThat(photos(quiz(), photosPerSpecies = it).isRight()).isTrue() }
  }

  @Test
  fun `501 seen ids for one species are refused, 500 are accepted`() {
    val tooMany = listOf(SeenPhotosDtoIn("T1", (1L..501L).toList()))
    val split = listOf(SeenPhotosDtoIn("T1", (1L..300L).toList()), SeenPhotosDtoIn("T1", (301L..501L).toList()))
    val atLimit = listOf(SeenPhotosDtoIn("T1", (1L..500L).toList()), SeenPhotosDtoIn("T2", (501L..1000L).toList()))

    assertThat((photos(quiz(), seen = tooMany) as Either.Left).value).isInstanceOf(InvalidGamePhotosRequestError::class)
    assertThat((photos(quiz(), seen = split) as Either.Left).value).isInstanceOf(InvalidGamePhotosRequestError::class)
    assertThat(photos(quiz(), seen = atLimit).isRight()).isTrue()
  }

  @Test
  fun `an unknown quiz and a private quiz of another user answer the same not found`() {
    val private = quiz(visibility = QuizVisibility.PRIVATE)
    val unknownId = QuizId.generate().value

    val hidden = (photos(private, callerId = CALLER) as Either.Left).value
    val unknown = (photos(private, callerId = CALLER, quizId = unknownId) as Either.Left).value

    assertThat(hidden).isInstanceOf(QuizNotFoundError::class)
    assertThat(unknown).isInstanceOf(QuizNotFoundError::class)
    assertThat(hidden.message.replace(private.id.value, "ID")).isEqualTo(unknown.message.replace(unknownId, "ID"))
    assertThat(photos(private, callerId = AUTHOR).isRight()).isTrue()
  }

  @Test
  fun `a FRIEND quiz is served to an accepted friend, and friends that cannot be resolved fail the request`() {
    val ofFriend = quiz(visibility = QuizVisibility.FRIEND)

    assertThat(photos(ofFriend, friendshipApi = ReadFakeFriendshipApi(mapOf(CALLER to setOf(AUTHOR))), callerId = CALLER).isRight()).isTrue()
    assertThat((photos(ofFriend, callerId = CALLER) as Either.Left).value).isInstanceOf(QuizNotFoundError::class)

    val undecided = (photos(ofFriend, friendshipApi = ReadFakeFriendshipApi(failing = true), callerId = CALLER) as Either.Left).value
    assertThat(undecided).isNotInstanceOf(QuizNotFoundError::class)
  }

  @Test
  fun `a draw that fails fails the request`() {
    assertThat(photos(quiz(), PhotosObservationApi(failing = true)).isLeft()).isTrue()
  }
}
