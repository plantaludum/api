package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.PreviewImagesRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoOut
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.FriendsRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserIdsFoundEvent
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
import org.plantaludum.base.user.application.port.`in`.UsernamesRetrievedEvent
import org.plantaludum.base.quiz.domain.EditorialQuiz
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDateTime

private class RecordingFindQuizPort(private val result: PagedResult<Quiz>) : FindQuizPort {
    var lastCriteria: QuizSearchCriteria? = null
    override suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>> = TODO()
    override suspend fun findById(id: String): Either<WorkflowError, Quiz?> = Either.Right(null)
    override suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>> {
        lastCriteria = criteria
        return Either.Right(result)
    }
}

// Fake FriendshipApi: only getFriends is exercised; other methods are unused in search.
private class FakeFriendshipApi(private val friends: List<FriendshipDtoOut>) : FriendshipApi {
    var getFriendsCalls = 0
    override suspend fun getFriends(query: GetFriendsQuery) =
        FriendsRetrievedEvent(friends).right()
            .also { getFriendsCalls++ }
    override suspend fun sendFriendRequest(command: SendFriendRequestCommand) = TODO()
    override suspend fun respondToFriendRequest(command: RespondToFriendRequestCommand) = TODO()
    override suspend fun cancelFriendRequest(command: CancelFriendRequestCommand) = TODO()
    override suspend fun removeFriend(command: RemoveFriendCommand) = TODO()
    override suspend fun getPendingFriendRequests(query: GetPendingFriendRequestsQuery) = TODO()
    override suspend fun areFriends(query: AreFriendsQuery) = TODO()
}

// Fake ObservationApi: only getPreviewImagesForTaxa is exercised by search.
private class FakeObservationApi(private val previews: Map<Long, MediaDtoOut>) : ObservationApi {
  override suspend fun getSearchPreviews(query: org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery) = TODO()
    var lastPreviewTaxonIds: List<Long>? = null
    override suspend fun getPreviewImagesForTaxa(query: GetPreviewImagesForTaxaQuery) =
        PreviewImagesRetrievedEvent(previews.mapKeys { it.key.toString() }.filterKeys { it in query.taxonIds }).right()
            .also { lastPreviewTaxonIds = query.taxonIds.map(String::toLong) }
    override suspend fun getImagesForTaxon(query: GetImagesForTaxonQuery) = TODO()
    override suspend fun ingestObservationsForTaxon(command: IngestObservationsForTaxonCommand) = TODO()
    override suspend fun refreshTaxonMedia(command: RefreshTaxonMediaCommand) = TODO()
    override suspend fun getObservationsForTaxa(query: org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery) = TODO()
    override suspend fun drawPhotosForTaxa(query: org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery): Nothing = TODO()
    override suspend fun getCachedImagesForTaxa(query: org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery) = TODO()
}

// Fake TaxonApi: only getTaxaWithIds is exercised by search; unknown ids are absent from the map.
private class FakeTaxonApi(private val taxa: Map<Long, TaxonDtoOut>) : TaxonApi {
    val requestedIds = mutableListOf<Long>()
    override suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery) =
        requestedIds.addAll(query.taxonIds.map(String::toLong)).let {
            Either.Right(TaxaRetrievedEvent(taxa.mapKeys { it.key.toString() }.filterKeys { id -> id in query.taxonIds }))
        }
    override suspend fun getTaxonWithId(query: GetTaxonWithIdQuery) = TODO()
  override suspend fun getTaxaByCanonicalNames(query: org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery) = TODO()
  override suspend fun getAcceptedTaxaByCanonicalNames(query: org.plantaludum.base.taxon.application.port.`in`.GetAcceptedTaxaByCanonicalNamesQuery) = TODO()
  override suspend fun resolveObservationTaxa(query: org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery) = TODO()
}

// `failSearch`/`failLookup` simulate a mirror outage.
private class FakeUserProfileApi(
    private val usernames: Map<String, String> = emptyMap(),
    private val nameMatches: Map<String, List<String>> = emptyMap(),
) : UserProfileApi {
    var findCalls = 0
    var lookups = mutableListOf<Set<String>>()
    var failSearch = false
    var failLookup = false
    var truncated = false
    override suspend fun getUsernames(query: GetUsernamesQuery) = run {
        lookups += query.userIds
        if (failLookup) Either.Left(UserProfileLookupFailedError("down"))
        else Either.Right(UsernamesRetrievedEvent(usernames.filterKeys { it in query.userIds }))
    }
    override suspend fun findUserIdsByName(query: FindUserIdsByNameQuery) = run {
        findCalls++
        if (failSearch) Either.Left(UserProfileLookupFailedError("down"))
        else Either.Right(UserIdsFoundEvent(nameMatches[query.term].orEmpty(), truncated))
    }
}

/** Four-argument construction for tests that do not exercise author names: the mirror knows nobody. */
private fun SearchQuizzesUseCase(
    port: FindQuizPort,
    friendshipApi: FriendshipApi,
    observationApi: ObservationApi,
    taxonApi: TaxonApi,
) = SearchQuizzesUseCase(port, friendshipApi, observationApi, taxonApi, FakeUserProfileApi())

private fun taxon(id: Long, vernacularName: String? = null) = TaxonDtoOut(
    id = id.toString(), scientificName = "Taxon $id",
    classification = ClassificationDtoOut(
        kingdom = "Plantae", phylum = null, clazz = null, order = null, family = "Asteraceae", genus = "Bellis",
    ),
    vernacularName = vernacularName,
)

private fun media(url: String) = MediaDtoOut(
    url = url, type = "StillImage", attributionText = "© x", licenseType = "CC_BY_4_0", allowsReuse = true,
)

private fun friendship(userA: String, userB: String, status: FriendshipStatusDto) = FriendshipDtoOut(
    id = "f", userA = userA, userB = userB, requestedBy = userA, status = status,
    createdAt = LocalDateTime.now(), respondedAt = null,
)

class SearchQuizzesUseCaseTest {

    private val emptyPage = PagedResult<Quiz>(emptyList(), page = 0, size = 20, totalElements = 0L)

    private fun quizWithTaxa(vararg taxonIds: Long): Quiz = either<ValidationErrors, UserRegisteredQuiz> {
        val now = LocalDateTime.now()
        UserRegisteredQuiz.of(
            id = QuizId.generate(),
            name = "Flore des prés".toNonEmptyString(),
            visibility = QuizVisibility.GLOBAL,
            author = UserId.of("author-1"),
            species = taxonIds.map { QuizSpecies.of("$it", emptyList()) },
            createdAt = now,
            updatedAt = now,
        )
    }.getOrNull()!!

    @Test
    fun `includeTaxonPreview attaches one cache-only preview per taxon, deduping across quizzes`() {
        runBlocking {
            val page = PagedResult(listOf(quizWithTaxa(1, 2, 3, 4), quizWithTaxa(2, 5, 6, 7)), 0, 20, 2)
            val port = RecordingFindQuizPort(page)
            val observationApi = FakeObservationApi(mapOf(1L to media("u1"), 2L to media("u2")))
            val useCase = SearchQuizzesUseCase(port, FakeFriendshipApi(emptyList()), observationApi, FakeTaxonApi(emptyMap()))

            val result = useCase.execute(SearchQuizzesQuery(callerId = null, includeTaxonPreview = true))

            val quizzes = result.getOrNull()!!.result.items
            // Distinct taxon ids requested exactly once each.
            assertThat(observationApi.lastPreviewTaxonIds!!).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L, 7L)
            // Taxa with a cached preview get one; taxa without stay null.
            assertThat(quizzes[0].species.first { it.taxonId == "1" }.preview?.url).isEqualTo("u1")
            assertThat(quizzes[0].species.first { it.taxonId == "3" }.preview).isNull()
            assertThat(quizzes[1].species.first { it.taxonId == "2" }.preview?.url).isEqualTo("u2")
        }
    }

    @Test
    fun `preview lookup is skipped when includeTaxonPreview is false`() {
        runBlocking {
            val port = RecordingFindQuizPort(PagedResult(listOf(quizWithTaxa(1, 2, 3, 4)), 0, 20, 1))
            val observationApi = FakeObservationApi(mapOf(1L to media("u1")))
            val useCase = SearchQuizzesUseCase(port, FakeFriendshipApi(emptyList()), observationApi, FakeTaxonApi(emptyMap()))

            val result = useCase.execute(SearchQuizzesQuery(callerId = null))

            assertThat(observationApi.lastPreviewTaxonIds).isNull()
            assertThat(result.getOrNull()!!.result.items[0].species.first().preview).isNull()
        }
    }

    @Test
    fun `includeTaxon attaches taxon details per species, deduping and skipping unregistered taxa`() {
        runBlocking {
            val page = PagedResult(listOf(quizWithTaxa(1, 2, 3, 4), quizWithTaxa(2, 4, 5, 6)), 0, 20, 2)
            val port = RecordingFindQuizPort(page)
            // taxon 3 is unregistered (absent from the map) -> skipped, stays null.
            val taxonApi = FakeTaxonApi(mapOf(1L to taxon(1), 2L to taxon(2), 4L to taxon(4), 5L to taxon(5), 6L to taxon(6)))
            val useCase = SearchQuizzesUseCase(
                port, FakeFriendshipApi(emptyList()), FakeObservationApi(emptyMap()), taxonApi,
            )

            val result = useCase.execute(SearchQuizzesQuery(callerId = null, includeTaxon = true))

            val quizzes = result.getOrNull()!!.result.items
            // Each distinct taxon id resolved exactly once (deduped across quizzes).
            assertThat(taxonApi.requestedIds).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L)
            assertThat(quizzes[0].species.first { it.taxonId == "1" }.taxon?.scientificName).isEqualTo("Taxon 1")
            assertThat(quizzes[0].species.first { it.taxonId == "3" }.taxon).isNull()
            assertThat(quizzes[1].species.first { it.taxonId == "2" }.taxon?.classification?.family).isEqualTo("Asteraceae")
        }
    }

    @Test
    fun `includeTaxon propagates the French vernacular name and leaves it null when unknown`() {
        runBlocking {
            val page = PagedResult(listOf(quizWithTaxa(1, 2, 3, 4)), 0, 20, 1)
            val taxonApi = FakeTaxonApi(
                mapOf(
                    1L to taxon(1, vernacularName = "Coquelicot"),
                    2L to taxon(2),
                    3L to taxon(3),
                    4L to taxon(4),
                ),
            )
            val useCase = SearchQuizzesUseCase(
                RecordingFindQuizPort(page), FakeFriendshipApi(emptyList()), FakeObservationApi(emptyMap()), taxonApi,
            )

            val result = useCase.execute(SearchQuizzesQuery(callerId = null, includeTaxon = true))

            val taxa = result.getOrNull()!!.result.items[0].species.map { it.taxon }
            assertThat(taxa.first { it?.id == "1" }?.vernacularName).isEqualTo("Coquelicot")
            assertThat(taxa.first { it?.id == "2" }?.vernacularName).isNull()
        }
    }

    @Test
    fun `taxon lookup is skipped when includeTaxon is false`() {
        runBlocking {
            val port = RecordingFindQuizPort(PagedResult(listOf(quizWithTaxa(1, 2, 3, 4)), 0, 20, 1))
            val taxonApi = FakeTaxonApi(mapOf(1L to taxon(1)))
            val useCase = SearchQuizzesUseCase(
                port, FakeFriendshipApi(emptyList()), FakeObservationApi(emptyMap()), taxonApi,
            )

            val result = useCase.execute(SearchQuizzesQuery(callerId = null))

            assertThat(taxonApi.requestedIds).isEqualTo(emptyList<Long>())
            assertThat(result.getOrNull()!!.result.items[0].species.first().taxon).isNull()
        }
    }

    @Test
    fun `anonymous caller does not resolve friends and passes empty friend set`() {
        runBlocking {
            val port = RecordingFindQuizPort(emptyPage)
            val friendshipApi = FakeFriendshipApi(emptyList())
            val useCase = SearchQuizzesUseCase(port, friendshipApi, FakeObservationApi(emptyMap()), FakeTaxonApi(emptyMap()))

            val result = useCase.execute(SearchQuizzesQuery(callerId = null, name = "flore"))

            assertThat(result.isRight()).isTrue()
            assertThat(friendshipApi.getFriendsCalls).isEqualTo(0)
            assertThat(port.lastCriteria!!.friendIds).isEqualTo(emptySet())
            assertThat(port.lastCriteria!!.name).isEqualTo("flore")
        }
    }

    @Test
    fun `authenticated caller resolves accepted friends as the other user id`() {
        runBlocking {
            val caller = "caller-1"
            val port = RecordingFindQuizPort(emptyPage)
            val friendshipApi = FakeFriendshipApi(
                listOf(
                    friendship(userA = caller, userB = "friend-a", status = FriendshipStatusDto.ACCEPTED),
                    friendship(userA = "friend-b", userB = caller, status = FriendshipStatusDto.ACCEPTED),
                    friendship(userA = caller, userB = "pending-c", status = FriendshipStatusDto.PENDING),
                ),
            )
            val useCase = SearchQuizzesUseCase(port, friendshipApi, FakeObservationApi(emptyMap()), FakeTaxonApi(emptyMap()))

            useCase.execute(SearchQuizzesQuery(callerId = caller))

            assertThat(friendshipApi.getFriendsCalls).isEqualTo(1)
            assertThat(port.lastCriteria!!.friendIds.toList())
                .containsExactlyInAnyOrder("friend-a", "friend-b")
        }
    }

    private fun quizBy(author: String): Quiz = either<ValidationErrors, UserRegisteredQuiz> {
        val now = LocalDateTime.now()
        UserRegisteredQuiz.of(
            id = QuizId.generate(), name = "Quiz".toNonEmptyString(), visibility = QuizVisibility.GLOBAL,
            author = UserId.of(author), species = (1L..4L).map { QuizSpecies.of("$it", emptyList()) }, createdAt = now, updatedAt = now,
        )
    }.getOrNull()!!

    private fun editorial(): Quiz = either<ValidationErrors, EditorialQuiz> {
        val now = LocalDateTime.now()
        EditorialQuiz.of(
            id = QuizId.generate(), name = "Officiel".toNonEmptyString(),
            author = UserId.of("438bc830-df5e-3c75-baad-be64b1f08d1e"),
            species = (1L..4L).map { QuizSpecies.of("$it", emptyList()) }, createdAt = now, updatedAt = now,
        )
    }.getOrNull()!!

    private fun useCase(port: FindQuizPort, profiles: FakeUserProfileApi) = SearchQuizzesUseCase(
        port, FakeFriendshipApi(emptyList()), FakeObservationApi(emptyMap()), FakeTaxonApi(emptyMap()), profiles,
    )

    @Test
    fun `a name search resolves matching authors and hands them to the adapter`() = runBlocking {
        val port = RecordingFindQuizPort(emptyPage)
        val profiles = FakeUserProfileApi(nameMatches = mapOf("instelce" to listOf("author-1", "author-2")))
        useCase(port, profiles).execute(SearchQuizzesQuery(callerId = null, name = "instelce"))
        assertThat(profiles.findCalls).isEqualTo(1)
        assertThat(port.lastCriteria!!.authorIdsMatchingName).isEqualTo(setOf("author-1", "author-2"))
    }

    @Test
    fun `the language ranking is handed to the adapter`() = runBlocking {
        val port = RecordingFindQuizPort(emptyPage)
        useCase(port, FakeUserProfileApi())
            .execute(SearchQuizzesQuery(callerId = null, languageRanking = listOf("fra", "deu")))
        assertThat(port.lastCriteria!!.languageRanking).isEqualTo(listOf("fra", "deu"))
    }

    @Test
    fun `the languages of the names do not rank the search`() = runBlocking {
        val port = RecordingFindQuizPort(emptyPage)
        useCase(port, FakeUserProfileApi())
            .execute(SearchQuizzesQuery(callerId = null, language = LanguagePreference.of("fra", "deu")))
        assertThat(port.lastCriteria!!.languageRanking).isNull()
    }

    @Test
    fun `without a name the mirror is never searched`() = runBlocking {
        val port = RecordingFindQuizPort(emptyPage)
        val profiles = FakeUserProfileApi()
        useCase(port, profiles).execute(SearchQuizzesQuery(callerId = null))
        assertThat(profiles.findCalls).isEqualTo(0)
        assertThat(port.lastCriteria!!.authorIdsMatchingName).isEqualTo(emptySet())
    }

    @Test
    fun `a failing author resolution fails the search instead of hiding authors`() = runBlocking {
        val port = RecordingFindQuizPort(emptyPage)
        val profiles = FakeUserProfileApi().apply { failSearch = true }
        val result = useCase(port, profiles).execute(SearchQuizzesQuery(callerId = null, name = "x"))
        assertThat(result.isLeft()).isTrue()
        assertThat(port.lastCriteria).isNull()
    }

    @Test
    fun `a truncated author resolution still serves the search`() = runBlocking {
        val port = RecordingFindQuizPort(emptyPage)
        val profiles = FakeUserProfileApi(nameMatches = mapOf("a" to listOf("author-1"))).apply { truncated = true }
        val result = useCase(port, profiles).execute(SearchQuizzesQuery(callerId = null, name = "a"))
        assertThat(result.isRight()).isTrue()
        assertThat(port.lastCriteria!!.authorIdsMatchingName).isEqualTo(setOf("author-1"))
    }

    @Test
    fun `includeAuthor resolves community names in one batch and leaves editorial quizzes nameless`() = runBlocking {
        val page = PagedResult(listOf(quizBy("author-1"), quizBy("author-2"), quizBy("author-1"), editorial()), 0, 20, 4)
        val profiles = FakeUserProfileApi(usernames = mapOf("author-1" to "instelce", "438bc830-df5e-3c75-baad-be64b1f08d1e" to "never"))
        val items = useCase(RecordingFindQuizPort(page), profiles)
            .execute(SearchQuizzesQuery(callerId = null, includeAuthor = true)).getOrNull()!!.result.items
        assertThat(profiles.lookups).isEqualTo(mutableListOf(setOf("author-1", "author-2")))
        assertThat(items.map { it.authorName }).isEqualTo(listOf("instelce", null, "instelce", null))
        assertThat(items[3].author).isEqualTo("438bc830-df5e-3c75-baad-be64b1f08d1e")
    }

    @Test
    fun `without includeAuthor the mirror is not read and names stay null`() = runBlocking {
        val page = PagedResult(listOf(quizBy("author-1")), 0, 20, 1)
        val profiles = FakeUserProfileApi(usernames = mapOf("author-1" to "instelce"))
        val items = useCase(RecordingFindQuizPort(page), profiles)
            .execute(SearchQuizzesQuery(callerId = null)).getOrNull()!!.result.items
        assertThat(profiles.lookups).isEqualTo(mutableListOf())
        assertThat(items[0].authorName).isNull()
    }

    @Test
    fun `a failing name lookup is best-effort`() = runBlocking {
        val page = PagedResult(listOf(quizBy("author-1")), 0, 20, 1)
        val profiles = FakeUserProfileApi(usernames = mapOf("author-1" to "instelce")).apply { failLookup = true }
        val result = useCase(RecordingFindQuizPort(page), profiles).execute(SearchQuizzesQuery(callerId = null, includeAuthor = true))
        assertThat(result.getOrNull()!!.result.items[0].authorName).isNull()
    }
}
