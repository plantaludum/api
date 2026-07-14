package org.plantaludum.base.feed.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

/** Kind of content a [FeedItemDtoOut] carries. SPECIES is reserved for a later iteration. */
@Schema(description = "Kind of content carried by a feed item.")
enum class FeedItemType { QUIZ, SPECIES }

// The item is discriminated from day one so adding species (or other types) later is additive:
// only the matching payload field is populated for a given [type].
@Schema(description = "A single entry in a user's feed. The populated payload matches `type`.")
data class FeedItemDtoOut(
    val type: FeedItemType,
    @get:Schema(description = "Quiz payload; set when type == QUIZ.", nullable = true)
    val quiz: QuizDtoOut? = null,
)

// In
/**
 * Fetch a page of the caller's feed. v1 returns the latest quizzes, newest first, bounded by the
 * same visibility rules as quiz search. [callerId] is null for anonymous callers (GLOBAL only).
 */
data class GetFeedQuery(
    val callerId: String?,
    val page: PageQuery = PageQuery(),
    /** Attach taxon details per quiz species (best-effort; unregistered taxa are skipped). */
    val includeTaxon: Boolean = false,
    /** Attach one cached preview image per quiz species (cache-only, best-effort, no GBIF fetch). */
    val includeTaxonPreview: Boolean = false,
) : Query

// Events
data class FeedRetrievedEvent(
    val result: PagedResult<FeedItemDtoOut>,
) : AppEvent()
