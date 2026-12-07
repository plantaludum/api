package org.plantaludum.base.feed.adapter.`in`.web.api.v1

import arrow.core.right
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.feed.application.port.`in`.FeedApi
import org.plantaludum.base.feed.application.port.`in`.FeedItemDtoOut
import org.plantaludum.base.feed.application.port.`in`.FeedItemType
import org.plantaludum.base.feed.application.port.`in`.FeedPageDtoOut
import org.plantaludum.base.feed.application.port.`in`.FeedRetrievedEvent
import org.plantaludum.base.feed.application.port.`in`.GetFeedQuery
import org.plantaludum.common.application.pagination.PagedResult

/**
 * The controller relays the workflow's page into the concrete [FeedPageDtoOut]: the announced
 * OpenAPI schema must be the envelope actually served, with the clamped request values.
 */
class FeedControllerTest {

    private class RecordingFeedApi(private val total: Long) : FeedApi {
        var lastQuery: GetFeedQuery? = null
        override suspend fun getFeed(query: GetFeedQuery) = FeedRetrievedEvent(
            PagedResult.of(
                items = listOf(FeedItemDtoOut(FeedItemType.QUIZ, quiz = null)),
                query = query.page,
                total = total,
            ),
        ).right().also { lastQuery = query }
    }

    @Test
    fun `getFeed returns the concrete envelope with clamped page and size`() {
        runBlocking {
            val api = RecordingFeedApi(total = 250L)
            val controller = FeedController(api)

            val response = controller.getFeed(
                user = null, page = 1, size = 500, includeTaxon = true, includeTaxonPreview = false,
            )

            // The requested values are forwarded, still clamped by PageQuery.
            assertThat(api.lastQuery!!.page.safeSize).isEqualTo(100)
            assertThat(api.lastQuery!!.includeTaxon).isEqualTo(true)

            val body: Any = requireNotNull(response.body)
            assertThat(body).isInstanceOf(FeedPageDtoOut::class)
            val page = body as FeedPageDtoOut
            assertThat(page.page).isEqualTo(1)
            assertThat(page.size).isEqualTo(100) // clamped, not the requested 500
            assertThat(page.totalElements).isEqualTo(250L)
            assertThat(page.totalPages).isEqualTo(3) // ceil(250 / 100)
            assertThat(page.items).isEqualTo(listOf(FeedItemDtoOut(FeedItemType.QUIZ, quiz = null)))
        }
    }

    @Test
    fun `getFeed clamps a negative page request to page 0`() {
        runBlocking {
            val controller = FeedController(RecordingFeedApi(total = 0L))

            val page = controller.getFeed(
                user = null, page = -2, size = 0, includeTaxon = false, includeTaxonPreview = false,
            ).body as FeedPageDtoOut

            assertThat(page.page).isEqualTo(0)
            assertThat(page.size).isEqualTo(1)
            assertThat(page.totalPages).isEqualTo(0)
        }
    }

    @Test
    fun `includeAuthor defaults to false and is relayed when true`() {
        runBlocking {
            val api = RecordingFeedApi(total = 0L)
            val controller = FeedController(api)

            controller.getFeed(user = null, page = 0, size = 20, includeTaxon = false, includeTaxonPreview = false)
            assertThat(api.lastQuery!!.includeAuthor).isEqualTo(false)

            controller.getFeed(user = null, page = 0, size = 20, includeTaxon = false, includeTaxonPreview = false, includeAuthor = true)
            assertThat(api.lastQuery!!.includeAuthor).isEqualTo(true)
        }
    }
}
