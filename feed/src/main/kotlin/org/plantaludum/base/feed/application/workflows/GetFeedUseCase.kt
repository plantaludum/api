package org.plantaludum.base.feed.application.workflows

import arrow.core.Either
import org.plantaludum.base.feed.application.port.`in`.FeedItemDtoOut
import org.plantaludum.base.feed.application.port.`in`.FeedItemType
import org.plantaludum.base.feed.application.port.`in`.FeedRetrievedEvent
import org.plantaludum.base.feed.application.port.`in`.GetFeedQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.quiz.application.port.`in`.QuizDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizSortField
import org.plantaludum.base.quiz.application.port.`in`.SearchQuizzesQuery
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.toApplicationUseCaseEither
import org.plantaludum.common.application.error.toUseCaseApplicationEither
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.application.pagination.SortDirection
import org.plantaludum.common.usecase.Command as UseCaseCommand
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.useCase
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

// v1 feed = read-through over quiz search, ranked by the languages the request asks for, then
// latest first. No own domain/persistence; the seat for the recommendation algorithm (extra
// sources + ranking) is reserved by this module's boundary.
internal class GetFeedUseCase(
  private val quizApi: QuizApi,
) {

  private val useCase = useCase<GetFeedRequest> {
    startWith { request -> Either.Right(GetFeedState(request.query)) }
    then(FetchLatestQuizzesStep("fetch-latest-quizzes", quizApi))
    then(BuildFeedStep("build-feed"))
  }

  suspend fun execute(query: GetFeedQuery): Either<ApplicationError, FeedRetrievedEvent> =
    useCase.executeProjected(
      GetFeedRequest(query),
      projector = { result ->
        result.requireState<FeedBuiltState>("build-feed").fold(
          { Either.Left(it) },
          { state -> Either.Right(state.event) },
        )
      },
    ).toApplicationUseCaseEither()

  private class FetchLatestQuizzesStep(
    override val id: String,
    private val quizApi: QuizApi,
  ) : UseCaseWorkflow<GetFeedState, FetchedQuizzesState>() {

    override suspend fun executeWorkflow(
      input: GetFeedState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<FetchedQuizzesState>> {
      val query = input.query
      return quizApi.searchQuizzes(
        SearchQuizzesQuery(
          callerId = query.callerId,
          sort = QuizSortField.CREATED_AT,
          direction = SortDirection.DESC,
          page = query.page,
          includeTaxon = query.includeTaxon,
          includeTaxonPreview = query.includeTaxonPreview,
          includeAuthor = query.includeAuthor,
          language = query.language,
          languageRanking = query.language.requested,
        ),
      )
        .toUseCaseApplicationEither()
        .map { event -> WorkflowResult(state = FetchedQuizzesState(event.result), context = context) }
    }
  }

  private class BuildFeedStep(
    override val id: String,
  ) : UseCaseWorkflow<FetchedQuizzesState, FeedBuiltState>() {

    override suspend fun executeWorkflow(
      input: FetchedQuizzesState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<FeedBuiltState>> =
      Either.Right(
        WorkflowResult(
          state = FeedBuiltState(
            FeedRetrievedEvent(input.quizzes.map { FeedItemDtoOut(FeedItemType.QUIZ, quiz = it) }),
          ),
          context = context,
        ),
      )
  }
}

private data class GetFeedRequest(
  val query: GetFeedQuery,
) : UseCaseCommand

private data class GetFeedState(
  val query: GetFeedQuery,
) : WorkflowState

private data class FetchedQuizzesState(
  val quizzes: PagedResult<QuizDtoOut>,
) : WorkflowState

private data class FeedBuiltState(
  val event: FeedRetrievedEvent,
) : WorkflowState