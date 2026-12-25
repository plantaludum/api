package org.plantaludum.base.feed.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.feed.adapter.`in`.web.V1FeedPaths
import org.plantaludum.base.feed.application.mappers.toPageDtoOut
import org.plantaludum.base.feed.application.port.`in`.FeedApi
import org.plantaludum.base.feed.application.port.`in`.FeedPageDtoOut
import org.plantaludum.base.feed.application.port.`in`.GetFeedQuery
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.security.auth.CurrentUser
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.web.ACCEPT_LANGUAGE_DESCRIPTION
import org.plantaludum.common.web.ACCEPT_LANGUAGE_HEADER
import org.plantaludum.common.web.varyByLanguage
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "feed", description = "The user's content discovery feed.")
@RestController
class FeedController(
  private val feedApi: FeedApi,
) {

  @Operation(
    operationId = "getFeed",
    summary = "Get the user's feed",
    description = "Returns a page of feed items. v1 returns quizzes in three language ranks: " +
      "first the quizzes whose language is one of the languages of `Accept-Language`, then the " +
      "quizzes in English, then every other quiz, a quiz without a language included. Inside a " +
      "rank the newest quiz comes first, then the lower id. No quiz is left out because of its " +
      "language. English counts as requested only when the header names it; without a usable " +
      "header no language is requested. Bounded by visibility: GLOBAL to anyone, plus the " +
      "caller's own and friend-visible quizzes. Reachable anonymously (GLOBAL only).",
  )
  @ApiResponse(
    responseCode = "200",
    description = "A page of feed items.",
    content = [Content(schema = Schema(implementation = FeedPageDtoOut::class))],
  )
  @GetMapping(V1FeedPaths.GET_FEED)
  suspend fun getFeed(
    @CurrentUser user: AuthenticatedUser?,
    @Parameter(description = "Zero-based page index.")
    @RequestParam(required = false, defaultValue = "0") page: Int,
    @Parameter(description = "Page size (clamped to 100).")
    @RequestParam(required = false, defaultValue = "20") size: Int,
    @Parameter(description = "Attach taxon details per quiz species (best-effort; unregistered taxa are skipped).")
    @RequestParam(required = false, defaultValue = "false") includeTaxon: Boolean,
    @Parameter(description = "Attach one cached preview image per quiz species (cache-only, best-effort, no GBIF fetch).")
    @RequestParam(required = false, defaultValue = "false") includeTaxonPreview: Boolean,
    @Parameter(
      description = "Attach the author's username (`authorName`) to each quiz. Default false. " +
        "Only community (USER_REGISTERED) quizzes whose author is known get a name; it stays null " +
        "for official and system quizzes and for unknown authors.",
    )
    @RequestParam(required = false, defaultValue = "false") includeAuthor: Boolean = false,
    @Parameter(
      description = ACCEPT_LANGUAGE_DESCRIPTION + " The same languages, at most 3 besides English, " +
        "set the language ranks of the feed.",
    )
    @RequestHeader(ACCEPT_LANGUAGE_HEADER, required = false) acceptLanguage: String? = null,
  ): ResponseEntity<*> =
    feedApi.getFeed(
      GetFeedQuery(
        callerId = user?.id,
        page = PageQuery(page = page, size = size),
        includeTaxon = includeTaxon,
        includeTaxonPreview = includeTaxonPreview,
        includeAuthor = includeAuthor,
        language = LanguagePreference.fromAcceptLanguage(acceptLanguage),
      ),
    ).fold({ it.toErrorResponse() }, { ResponseEntity.ok().varyByLanguage().body(it.result.toPageDtoOut()) })
}
