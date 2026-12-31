package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.ObservationsForTaxaRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.SpeciesImageDtoOut
import org.plantaludum.base.observation.application.port.`in`.SpeciesObservationDtoOut
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsDto
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.GetQuizDetailQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.SystemGeneratedQuiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoOut
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
import org.plantaludum.base.user.application.port.`in`.UsernamesRetrievedEvent
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDateTime

private const val DETAIL_AUTHOR = "author-0001"

private class DetailFindQuizPort(private val quiz: Quiz?) : FindQuizPort {
  override suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>> = TODO()
  override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(quiz)
  override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> = TODO()
}

private class DetailTaxonApi(private val known: Set<Long>, private val failing: Boolean = false) : TaxonApi {
  override suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery) =
    if (failing) Either.Left(ApplicationError.Unexpected(message = "taxon down"))
    else Either.Right(TaxaRetrievedEvent(query.taxonIds.filter { it.toLong() in known }.associateWith { taxon(it.toLong()) }))
  override suspend fun getTaxonWithId(query: GetTaxonWithIdQuery) = TODO()
  override suspend fun getTaxaByCanonicalNames(query: org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery) = TODO()
  override suspend fun getAcceptedTaxaByCanonicalNames(query: org.plantaludum.base.taxon.application.port.`in`.GetAcceptedTaxaByCanonicalNamesQuery) = TODO()
  override suspend fun resolveObservationTaxa(query: org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery) = TODO()
}

private fun taxon(id: Long) = TaxonDtoOut(
  id = id.toString(), scientificName = "Taxon $id",
  classification = ClassificationDtoOut(kingdom = "Plantae", phylum = null, clazz = null, order = null, family = null, genus = null),
  vernacularName = "Nom $id",
)

private class DetailUserProfileApi(private val failing: Boolean = false) : UserProfileApi {
  var lookups = 0
  override suspend fun getUsernames(query: GetUsernamesQuery) = run {
    lookups++
    if (failing) Either.Left(UserProfileLookupFailedError("down"))
    else Either.Right(UsernamesRetrievedEvent(query.userIds.associateWith { "name-of-$it" }))
  }
  override suspend fun findUserIdsByName(query: FindUserIdsByNameQuery) = TODO()
}

private class DetailObservationApi(private val failing: Boolean = false) : ObservationApi {
  override suspend fun getSearchPreviews(query: org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery) = TODO()
  var lastQuery: GetObservationsForTaxaQuery? = null
  override suspend fun getObservationsForTaxa(query: GetObservationsForTaxaQuery): Either<ApplicationError, ObservationsForTaxaRetrievedEvent> {
    lastQuery = query
    if (failing) return Either.Left(ApplicationError.Unexpected(message = "observation down"))
    return Either.Right(
      ObservationsForTaxaRetrievedEvent(
        query.taxonIds.associateWith { taxonId ->
          if (taxonId in query.fetchableTaxonIds) TaxonObservationsDto(ObservationsAvailability.READY, listOf(observationDto(taxonId.toLong())))
          else TaxonObservationsDto(ObservationsAvailability.UNAVAILABLE, emptyList())
        },
      ),
    )
  }
  override suspend fun getPreviewImagesForTaxa(query: GetPreviewImagesForTaxaQuery) = TODO()
  override suspend fun getImagesForTaxon(query: GetImagesForTaxonQuery) = TODO()
  override suspend fun ingestObservationsForTaxon(command: IngestObservationsForTaxonCommand) = TODO()
  override suspend fun refreshTaxonMedia(command: RefreshTaxonMediaCommand) = TODO()
  override suspend fun drawPhotosForTaxa(query: org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery): Nothing = TODO()
  override suspend fun getCachedImagesForTaxa(query: org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery) = TODO()
}

private fun observationDto(taxonId: Long) = SpeciesObservationDtoOut(
  id = taxonId * 10, image = SpeciesImageDtoOut("https://example.org/$taxonId.jpg", "Alex — CC_BY", "CC_BY", null),
  eventDate = "2021-05-21", eventTime = null, countryCode = "FR", locality = null, institutionCode = null,
)

class GetQuizDetailUseCaseTest {

  private val species = listOf(10L, 20L, 30L, 40L)

  private fun registered(visibility: QuizVisibility = QuizVisibility.GLOBAL, pinned: Map<Long, List<Long>> = emptyMap()): Quiz =
    either<ValidationErrors, Quiz> {
      val now = LocalDateTime.now()
      UserRegisteredQuiz.of(
        QuizId.generate(), "Flore".toNonEmptyString(), visibility, UserId.of(DETAIL_AUTHOR),
        species.map { QuizSpecies.of("$it", pinned[it].orEmpty()) }, now, now,
      )
    }.getOrNull()!!

  private fun editorial(): Quiz = either<ValidationErrors, Quiz> {
    val now = LocalDateTime.now()
    EditorialQuiz.of(QuizId.generate(), "Officiel".toNonEmptyString(), UserId.of("editor-0001"), species.map { QuizSpecies.of("$it", emptyList()) }, now, now)
  }.getOrNull()!!

  private fun systemGenerated(): Quiz = either<ValidationErrors, Quiz> {
    val now = LocalDateTime.now()
    SystemGeneratedQuiz.of(QuizId.generate(), "Révision".toNonEmptyString(), UserId.of(DETAIL_AUTHOR), species.map { QuizSpecies.of("$it", emptyList()) }, now, now)
  }.getOrNull()!!

  private fun detail(
    quiz: Quiz?,
    callerId: String? = null,
    friendshipApi: ReadFakeFriendshipApi = ReadFakeFriendshipApi(),
    taxonApi: TaxonApi = DetailTaxonApi(known = setOf(10L, 20L, 30L)),
    userProfileApi: UserProfileApi = DetailUserProfileApi(),
    observationApi: ObservationApi = DetailObservationApi(),
  ) = runBlocking {
    GetQuizDetailUseCase(GetQuizUseCase(DetailFindQuizPort(quiz), friendshipApi), taxonApi, userProfileApi, observationApi)
      .execute(GetQuizDetailQuery(quiz?.id?.value ?: "00000000-0000-0000-0000-000000000000", callerId))
  }

  @Test
  fun `an unknown and an unreadable quiz get the same not-found error`() {
    val unknown = (detail(null) as Either.Left).value
    val hidden = (detail(registered(QuizVisibility.PRIVATE), callerId = "stranger") as Either.Left).value

    assertThat(unknown).isInstanceOf(QuizNotFoundError::class)
    assertThat(hidden).isInstanceOf(QuizNotFoundError::class)
    assertThat(hidden.code).isEqualTo(unknown.code)
  }

  @Test
  fun `a friendship outage fails the request instead of answering not found`() {
    val result = detail(registered(QuizVisibility.FRIEND), callerId = "stranger", friendshipApi = ReadFakeFriendshipApi(failing = true))
    assertThat(result.isLeft()).isTrue()
    assertThat((result as Either.Left).value).isNotInstanceOf(QuizNotFoundError::class)
  }

  @Test
  fun `friends are not resolved for an anonymous caller or a global quiz`() {
    val friendshipApi = ReadFakeFriendshipApi()
    detail(registered(), callerId = null, friendshipApi = friendshipApi)
    detail(registered(), callerId = "stranger", friendshipApi = friendshipApi)
    detail(editorial(), callerId = "stranger", friendshipApi = friendshipApi)
    assertThat(friendshipApi.getFriendsCalls).isEqualTo(0)
  }

  @Test
  fun `species keep the quiz order with names, and only registered taxa may be fetched`() {
    val observationApi = DetailObservationApi()
    val dto = (detail(registered(), observationApi = observationApi) as Either.Right).value.detail

    assertThat(dto.species.map { it.taxonId }).containsExactly("10", "20", "30", "40")
    assertThat(dto.species.map { it.vernacularName }).containsExactly("Nom 10", "Nom 20", "Nom 30", null)
    assertThat(dto.species.map { it.observationsStatus }).containsExactly(
      ObservationsAvailability.READY, ObservationsAvailability.READY, ObservationsAvailability.READY, ObservationsAvailability.UNAVAILABLE,
    )
    assertThat(observationApi.lastQuery!!.fetchableTaxonIds).isEqualTo(setOf("10", "20", "30"))
    assertThat(observationApi.lastQuery!!.perTaxon).isEqualTo(3)
  }

  @Test
  fun `pinned observations are passed per taxon`() {
    val observationApi = DetailObservationApi()
    detail(registered(pinned = mapOf(20L to listOf(7L, 8L))), observationApi = observationApi)
    assertThat(observationApi.lastQuery!!.pinned).isEqualTo(mapOf("20" to listOf(7L, 8L)))
  }

  @Test
  fun `a failed taxon lookup leaves names empty and fetches nothing from GBIF`() {
    val observationApi = DetailObservationApi()
    val dto = (detail(registered(), taxonApi = DetailTaxonApi(emptySet(), failing = true), observationApi = observationApi) as Either.Right).value.detail

    assertThat(dto.species.map { it.scientificName }.distinct()).containsExactly(null)
    assertThat(observationApi.lastQuery!!.fetchableTaxonIds).isEqualTo(emptySet())
  }

  @Test
  fun `a failed observation lookup makes every species unavailable, still 200`() {
    val dto = (detail(registered(), observationApi = DetailObservationApi(failing = true)) as Either.Right).value.detail
    assertThat(dto.species.map { it.observationsStatus }.distinct()).containsExactly(ObservationsAvailability.UNAVAILABLE)
  }

  @Test
  fun `the author name is looked up for a community quiz only, and an outage leaves it null`() {
    val profiles = DetailUserProfileApi()
    assertThat((detail(registered(), userProfileApi = profiles) as Either.Right).value.detail.authorName).isEqualTo("name-of-$DETAIL_AUTHOR")
    assertThat((detail(editorial(), userProfileApi = profiles) as Either.Right).value.detail.authorName).isNull()
    assertThat(profiles.lookups).isEqualTo(1)
    assertThat((detail(registered(), userProfileApi = DetailUserProfileApi(failing = true)) as Either.Right).value.detail.authorName).isNull()
  }

  @Test
  fun `a community quiz carries the id of its author, with or without a known author name`() {
    val named = (detail(registered()) as Either.Right).value.detail
    assertThat(named.authorId).isEqualTo(DETAIL_AUTHOR)
    assertThat(named.authorName).isEqualTo("name-of-$DETAIL_AUTHOR")

    val unnamed = (detail(registered(), userProfileApi = DetailUserProfileApi(failing = true)) as Either.Right).value.detail
    assertThat(unnamed.authorId).isEqualTo(DETAIL_AUTHOR)
    assertThat(unnamed.authorName).isNull()
  }

  @Test
  fun `an official quiz and a system-generated quiz carry no author id`() {
    assertThat((detail(editorial()) as Either.Right).value.detail.authorId).isNull()
    // The recipient of a system-generated quiz is the only caller who may read it.
    assertThat((detail(systemGenerated(), callerId = DETAIL_AUTHOR) as Either.Right).value.detail.authorId).isNull()
  }
}
