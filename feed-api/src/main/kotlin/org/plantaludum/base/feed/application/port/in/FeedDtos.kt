package org.plantaludum.base.feed.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.LanguagePreference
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

/**
 * Concrete page envelope returned by `GET /api/v1/feed`. Same five fields as the runtime's
 * `PagedResult`, so the published contract and the generated SDK describe the page, not the item.
 */
@Schema(description = "A page of feed items; `totalPages` derives from `totalElements` and `size`.")
data class FeedPageDtoOut(
    @get:Schema(description = "Feed items of this page, by language rank, then newest first.")
    val items: List<FeedItemDtoOut>,
    @get:Schema(description = "Zero-based page index actually served (clamped to >= 0).", example = "0")
    val page: Int,
    @get:Schema(description = "Page size actually served (clamped to 1..100).", example = "20")
    val size: Int,
    @get:Schema(description = "Number of feed items across all pages.", example = "42")
    val totalElements: Long,
    @get:Schema(description = "Number of pages for this size; 0 when `size` is 0.", example = "3")
    val totalPages: Int,
)

// In
/**
 * Fetch a page of the caller's feed. v1 returns the quizzes ranked by [language], then newest
 * first, bounded by the same visibility rules as quiz search. [callerId] is null for anonymous
 * callers (GLOBAL only).
 */
data class GetFeedQuery(
    val callerId: String?,
    val page: PageQuery = PageQuery(),
    /** Attach taxon details per quiz species (best-effort; unregistered taxa are skipped). */
    val includeTaxon: Boolean = false,
    /** Attach one cached preview image per quiz species (cache-only, best-effort, no GBIF fetch). */
    val includeTaxonPreview: Boolean = false,
    /** Attach the author's username to each community quiz (relayed to quiz search). */
    val includeAuthor: Boolean = false,
    /**
     * Languages of the vernacular names attached with [includeTaxon] (relayed to quiz search). The
     * languages it requests also rank the quizzes.
     */
    val language: LanguagePreference = LanguagePreference.DEFAULT,
) : Query

// Events
data class FeedRetrievedEvent(
    val result: PagedResult<FeedItemDtoOut>,
) : AppEvent()
