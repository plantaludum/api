package org.plantaludum.base.quiz.adapter.`in`.web.api.v1

import arrow.core.Either
import arrow.core.right
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizRetrievedEvent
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
                override suspend fun searchQuizzes(query: SearchQuizzesQuery) =
                    QuizzesSearchedEvent(PagedResult(emptyList(), 0, 20, 0L))
                        .right()
                        .also { captured = query }
            }
            val controller = QuizController(api)

            controller.search(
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
        }
    }
}
