package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.mappers.toQuizTaxonDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizTaxonDtoOut
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.quiz.application.port.`in`.QuizzesSearchedEvent
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizSearchCriteria
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.toApplicationUseCaseEither
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.usecase.Command as UseCaseCommand
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.toUseCaseEither
import org.plantaludum.common.usecase.useCase
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

internal class SearchQuizzesUseCase(
  private val findQuizPort: FindQuizPort,
  private val friendshipApi: FriendshipApi,
  private val observationApi: ObservationApi,
  private val taxonApi: TaxonApi,
  private val userProfileApi: UserProfileApi,
) {

  private val log by LoggerDelegate()

  private val useCase = useCase<SearchQuizzesRequest> {
    startWith { request -> Either.Right(SearchQuizzesState(request.criteria)) }
    then(SearchStep("search", findQuizPort))
  }

  suspend fun execute(query: SearchQuizzesQuery): Either<ApplicationError, QuizzesSearchedEvent> {
    val friendIds = resolveFriendIds(query.callerId).fold({ return Either.Left(it) }, { it })
    val nameAuthors = resolveAuthorsMatchingName(query.name).fold({ return Either.Left(it) }, { it })
    val criteria = query.toCriteria(friendIds, nameAuthors)
    val page = useCase.executeProjected(
      SearchQuizzesRequest(criteria),
      projector = { result -> result.requireState<SearchResultState>("search").map { it.page } },
    ).toApplicationUseCaseEither(::mapQuizDomainError).fold({ return Either.Left(it) }, { it })

    val previews = if (query.includeTaxonPreview) fetchTaxonPreviews(page) else emptyMap()
    val taxa = if (query.includeTaxon) fetchTaxa(page) else emptyMap()
    val authorNames = if (query.includeAuthor) fetchAuthorNames(page) else emptyMap()
    return Either.Right(QuizzesSearchedEvent(page.map { it.toDtoOut(previews, taxa, authorNames) }))
  }

  /**
   * EXP-02C (Q1=A): a name search also matches authors by username. The matching author ids are
   * resolved once on the profile mirror (through `user-api` only) and OR-ed inside the full-text
   * clause by the adapter, which keeps the authorization group ANDed — visibility is never widened.
   *
   * A failing resolution fails the search (C10): it shares the main query's database, so silently
   * falling back to titles only would hide an outage behind a partial result.
   */
  private suspend fun resolveAuthorsMatchingName(name: String?): Either<ApplicationError, Set<String>> {
    if (name == null) return Either.Right(emptySet())
    return userProfileApi.findUserIdsByName(FindUserIdsByNameQuery(name)).map { found ->
      if (found.truncated) {
        log.warn("author name search capped at {} ids for term '{}'", FindUserIdsByNameQuery.DEFAULT_LIMIT, name)
      }
      found.userIds.toSet()
    }
  }

  // Best-effort enrichment (motif fetchTaxa): one batch per page; a failure yields no names.
  // Only community quizzes are looked up — the editorial author has no account (Q5=B).
  private suspend fun fetchAuthorNames(page: PagedResult<Quiz>): Map<String, String> {
    val authorIds = page.items.filterIsInstance<UserRegisteredQuiz>().map { it.author.value }.toSet()
    if (authorIds.isEmpty()) return emptyMap()
    return userProfileApi.getUsernames(GetUsernamesQuery(authorIds)).fold({ emptyMap() }, { it.usernames })
  }

  // Best-effort like previews: a failed lookup yields no taxa rather than failing the search, and
  // unregistered taxa are simply absent from the batch result.
  private suspend fun fetchTaxa(page: PagedResult<Quiz>): Map<Long, QuizTaxonDtoOut> {
    val taxonIds = page.items.flatMap { it.species }.map { it.taxonId.value }.distinct()
    if (taxonIds.isEmpty()) return emptyMap()
    return taxonApi.getTaxaWithIds(GetTaxaWithIdsQuery(taxonIds))
      .fold({ emptyMap() }, { event -> event.taxa.mapValues { it.value.toQuizTaxonDtoOut() } })
  }

  // Best-effort: previews are cache-only and never block a search — a failed lookup just yields
  // no previews rather than failing the whole query.
  private suspend fun fetchTaxonPreviews(page: PagedResult<Quiz>): Map<Long, MediaDtoOut> {
    val taxonIds = page.items.flatMap { it.species }.map { it.taxonId.value }.distinct()
    if (taxonIds.isEmpty()) return emptyMap()
    return observationApi.getPreviewImagesForTaxa(GetPreviewImagesForTaxaQuery(taxonIds))
      .fold({ emptyMap() }, { it.previews })
  }

  private suspend fun resolveFriendIds(callerId: String?): Either<ApplicationError, Set<String>> {
    if (callerId == null) return Either.Right(emptySet())
    return friendshipApi.getFriends(GetFriendsQuery(callerId)).map { event ->
      event.friends
        .filter { it.status == FriendshipStatusDto.ACCEPTED }
        .map { if (it.userA == callerId) it.userB else it.userA }
        .toSet()
    }
  }

  private fun SearchQuizzesQuery.toCriteria(friendIds: Set<String>, nameAuthors: Set<String>) = QuizSearchCriteria(
    callerId = callerId, friendIds = friendIds, name = name, visibility = visibility,
    type = type, authorId = authorId, taxonId = taxonId, createdAfter = createdAfter,
    createdBefore = createdBefore, sort = sort, direction = direction, page = page,
    authorIdsMatchingName = nameAuthors,
  )

  private class SearchStep(
    override val id: String,
    private val findQuizPort: FindQuizPort,
  ) : UseCaseWorkflow<SearchQuizzesState, SearchResultState>() {

    override suspend fun executeWorkflow(
      input: SearchQuizzesState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<SearchResultState>> =
      findQuizPort.search(input.criteria)
        .toUseCaseEither()
        .map { page -> WorkflowResult(state = SearchResultState(page), context = context) }
  }
}

private data class SearchQuizzesRequest(
  val criteria: QuizSearchCriteria,
) : UseCaseCommand

private data class SearchQuizzesState(
  val criteria: QuizSearchCriteria,
) : WorkflowState

private data class SearchResultState(
  val page: PagedResult<Quiz>,
) : WorkflowState
