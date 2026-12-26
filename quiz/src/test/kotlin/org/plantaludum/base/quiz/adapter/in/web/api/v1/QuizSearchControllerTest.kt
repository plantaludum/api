package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import arrow.core.Either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizSearchPageDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.QuizzesSearchedEvent
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection

/** Stub base so the test only overrides [searchQuizzes]; the other members are unused here. */
private abstract class StubQuizApi : QuizApi {
    override suspend fun getQuizWithId(query: GetQuizWithIdQuery): Either<ApplicationError, QuizRetrievedEvent> = TODO()
    override suspend fun createQuiz(command: CreateQuizCommand): Either<ApplicationError, QuizCreatedEvent> = TODO()
    override suspend fun updateQuiz(command: org.plantaludum.base.quiz.application.port.`in`.UpdateQuizCommand) = TODO()
    override suspend fun deleteQuiz(command: org.plantaludum.base.quiz.application.port.`in`.DeleteQuizCommand) = TODO()
    override suspend fun getQuizDetail(query: org.plantaludum.base.quiz.application.port.`in`.GetQuizDetailQuery) = TODO()
    override suspend fun getQuizGamePhotos(query: org.plantaludum.base.quiz.application.port.`in`.GetQuizGamePhotosQuery) = TODO()
}

class QuizSearchControllerTest {

    @Test
    fun `search maps request params into the query and returns the paged envelope`() {
        runBlocking {
            var captured: SearchQuizzesQuery? = null
            val api = object : StubQuizApi() {
                // Mirror the real workflow: the page reflects the clamped request.
                override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
                    QuizzesSearchedEvent(PagedResult.of(emptyList(), query.page, total = 250L))
                        .right()
                        .also { captured = query }
            }
            val controller = QuizController(api)

            val response = controller.search(
                user = null, name = "flore", visibility = "GLOBAL", type = null, author = null,
                taxonId = "42", createdAfter = null, createdBefore = null,
                sort = QuizSortField.NAME, direction = SortDirection.ASC,
                page = 1, size = 500, includeTaxonPreview = true, includeTaxon = true,
            )

            assertThat(captured!!.callerId).isEqualTo(null)
            assertThat(captured!!.name).isEqualTo("flore")
            assertThat(captured!!.taxonId).isEqualTo("42")
            assertThat(captured!!.includeTaxonPreview).isEqualTo(true)
            assertThat(captured!!.includeTaxon).isEqualTo(true)
            assertThat(captured!!.page.safeSize).isEqualTo(100) // clamped
            assertThat(captured!!.page.safePage).isEqualTo(1)

            // The announced contract is the concrete page, and it relays all five fields.
            val body: Any = requireNotNull(response.body)
            assertThat(body).isInstanceOf(QuizSearchPageDtoOut::class)
            val page = body as QuizSearchPageDtoOut
            assertThat(page.page).isEqualTo(1)
            assertThat(page.size).isEqualTo(100) // clamped, not the requested 500
            assertThat(page.totalElements).isEqualTo(250L)
            assertThat(page.totalPages).isEqualTo(3) // ceil(250 / 100)
            assertThat(page.items).isEqualTo(emptyList())
        }
    }

    @Test
    fun `search passes an absent sort through as null`() {
        runBlocking {
            var captured: SearchQuizzesQuery? = null
            val api = object : StubQuizApi() {
                override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
                    QuizzesSearchedEvent(PagedResult.of(emptyList(), query.page, total = 0L))
                        .right()
                        .also { captured = query }
            }
            val controller = QuizController(api)

            controller.search(
                user = null, name = "fleur", visibility = null, type = null, author = null,
                taxonId = null, createdAfter = null, createdBefore = null,
                sort = null, direction = SortDirection.DESC,
                page = 0, size = 20, includeTaxonPreview = false, includeTaxon = false,
            )

            assertThat(captured!!.sort).isEqualTo(null)
        }
    }

    @Test
    fun `search clamps a negative page request to page 0`() {
        runBlocking {
            val api = object : StubQuizApi() {
                override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
                    QuizzesSearchedEvent(PagedResult.of(emptyList(), query.page, total = 0L)).right()
            }
            val controller = QuizController(api)

            val response = controller.search(
                user = null, name = null, visibility = null, type = null, author = null,
                taxonId = null, createdAfter = null, createdBefore = null,
                sort = QuizSortField.CREATED_AT, direction = SortDirection.DESC,
                page = -3, size = 0, includeTaxonPreview = false, includeTaxon = false,
            )

            val page = response.body as QuizSearchPageDtoOut
            assertThat(page.page).isEqualTo(0)
            assertThat(page.size).isEqualTo(1) // clamped to the 1..100 window
            assertThat(page.totalPages).isEqualTo(0)
        }
    }

    private fun capturing(sink: (SearchQuizzesQuery) -> Unit) = object : StubQuizApi() {
        override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
            QuizzesSearchedEvent(PagedResult.of(emptyList(), query.page, total = 0L)).right().also { sink(query) }
    }

    @Test
    fun `includeAuthor defaults to false`() {
        runBlocking {
            var captured: SearchQuizzesQuery? = null
            QuizController(capturing { captured = it }).search(
                user = null, name = "instelce", visibility = null, type = null, author = null,
                taxonId = null, createdAfter = null, createdBefore = null,
                sort = null, direction = SortDirection.DESC,
                page = 0, size = 20, includeTaxonPreview = false, includeTaxon = false,
            )
            assertThat(captured!!.includeAuthor).isEqualTo(false)
        }
    }

    @Test
    fun `includeAuthor=true is relayed to the query`() {
        runBlocking {
            var captured: SearchQuizzesQuery? = null
            QuizController(capturing { captured = it }).search(
                user = null, name = null, visibility = null, type = null, author = null,
                taxonId = null, createdAfter = null, createdBefore = null,
                sort = null, direction = SortDirection.DESC,
                page = 0, size = 20, includeTaxonPreview = false, includeTaxon = false, includeAuthor = true,
            )
            assertThat(captured!!.includeAuthor).isEqualTo(true)
        }
    }

    private val caller = AuthenticatedUser(
        id = "caller-0001", email = "c@example.org", emailVerified = true, username = "caller",
        givenName = "C", familyName = "D", roles = emptySet(),
    )

    private suspend fun searchLiked(
        user: AuthenticatedUser?,
        liked: Boolean,
        sort: QuizSortField?,
        api: QuizApi,
    ) = QuizController(api).search(
        user = user, name = null, visibility = null, type = null, author = null,
        taxonId = null, createdAfter = null, createdBefore = null,
        sort = sort, direction = SortDirection.DESC,
        page = 0, size = 20, includeTaxonPreview = false, includeTaxon = false, liked = liked,
    )

    @Test
    fun `liked and LIKED_AT are relayed for an authenticated caller`() {
        runBlocking {
            var captured: SearchQuizzesQuery? = null
            val response = searchLiked(caller, liked = true, sort = QuizSortField.LIKED_AT, api = capturing { captured = it })
            assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
            assertThat(captured!!.liked).isEqualTo(true)
            assertThat(captured!!.sort).isEqualTo(QuizSortField.LIKED_AT)
            assertThat(captured!!.callerId).isEqualTo("caller-0001")
        }
    }

    @Test
    fun `liked defaults to false`() {
        runBlocking {
            var captured: SearchQuizzesQuery? = null
            QuizController(capturing { captured = it }).search(
                user = null, name = null, visibility = null, type = null, author = null,
                taxonId = null, createdAfter = null, createdBefore = null,
                sort = null, direction = SortDirection.DESC,
                page = 0, size = 20, includeTaxonPreview = false, includeTaxon = false,
            )
            assertThat(captured!!.liked).isEqualTo(false)
        }
    }

    @Test
    fun `anonymous liked or LIKED_AT gets 401 without calling the module`() {
        runBlocking {
            var calls = 0
            listOf(true to null, true to QuizSortField.LIKED_AT, false to QuizSortField.LIKED_AT).forEach { (liked, sort) ->
                val response = searchLiked(null, liked, sort, capturing { calls++ })
                assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
                assertThat(response.headers.getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer")
                assertThat(requireNotNull(response.body) as Any).isInstanceOf(ApplicationError.Unauthorized::class)
            }
            assertThat(calls).isEqualTo(0)
        }
    }

    @Test
    fun `LIKED_AT without liked gets 400 for an authenticated caller without calling the module`() {
        runBlocking {
            var calls = 0
            val response = searchLiked(caller, liked = false, sort = QuizSortField.LIKED_AT, api = capturing { calls++ })
            assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
            assertThat(requireNotNull(response.body) as Any).isInstanceOf(ApplicationError.Validation::class)
            assertThat(calls).isEqualTo(0)
        }
    }
}

