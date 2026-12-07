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
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection

/** Stub base so the test only overrides [searchQuizzes]; the other members are unused here. */
private abstract class StubQuizApi : QuizApi {
    override suspend fun getQuizWithId(query: GetQuizWithIdQuery): Either<ApplicationError, QuizRetrievedEvent> = TODO()
    override suspend fun createQuiz(command: CreateQuizCommand): Either<ApplicationError, QuizCreatedEvent> = TODO()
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
                taxonId = 42L, createdAfter = null, createdBefore = null,
                sort = QuizSortField.NAME, direction = SortDirection.ASC,
                page = 1, size = 500, includeTaxonPreview = true, includeTaxon = true,
            )

            assertThat(captured!!.callerId).isEqualTo(null)
            assertThat(captured!!.name).isEqualTo("flore")
            assertThat(captured!!.taxonId).isEqualTo(42L)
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

    // --- EXP-02C -------------------------------------------------------------------------------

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
}
