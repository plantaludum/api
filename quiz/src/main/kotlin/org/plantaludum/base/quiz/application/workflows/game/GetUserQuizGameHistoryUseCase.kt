package org.plantaludum.base.quiz.application.workflows.game

import arrow.core.Either
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.quiz.application.mappers.toDomain
import org.plantaludum.base.quiz.application.mappers.toHistoryItem
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameHistoryRetrievedEvent
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.game.FindUserQuizGamePort
import org.plantaludum.base.quiz.application.workflows.acceptedFriendIds
import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.isReadableBy
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.toApplicationUseCaseEither
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.usecase.Command as UseCaseCommand
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.toUseCaseEither
import org.plantaludum.common.usecase.useCase
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

/**
 * Reads a page of the caller's games, with the name and a photo of each quiz that the caller can
 * still read. A game can be recorded on any existing quiz, so the read rule is applied here:
 * without it, the history would reveal the name of a private quiz.
 */
internal class GetUserQuizGameHistoryUseCase(
    private val findUserQuizGamePort: FindUserQuizGamePort,
    private val findQuizPort: FindQuizPort,
    private val friendshipApi: FriendshipApi,
    private val observationApi: ObservationApi,
) {

    private val useCase = useCase<GetGameHistoryRequest> {
        startWith { request ->
            Either.Right(GetGameHistoryState(request.userId, request.quizId, request.status, request.page))
        }
        then(LoadGameHistoryStep("load-game-history", findUserQuizGamePort, findQuizPort))
    }

    suspend fun execute(query: GetUserQuizGameHistoryQuery): Either<ApplicationError, UserQuizGameHistoryRetrievedEvent> {
        val loaded = useCase.executeProjected(
            GetGameHistoryRequest(query.userId, query.quizId, query.status?.toDomain(), query.page),
            projector = { result -> result.requireState<GameHistoryLoadedState>("load-game-history") },
        ).toApplicationUseCaseEither(::mapQuizDomainError).fold({ return Either.Left(it) }, { it })

        val readable = readableQuizzes(loaded.quizzes, query.userId).fold({ return Either.Left(it) }, { it })
        val photos = quizPhotos(readable.values)
        return Either.Right(
            UserQuizGameHistoryRetrievedEvent(
                loaded.games.map { game ->
                    val quiz = readable[game.quizId.value]
                    game.toHistoryItem(quizName = quiz?.name?.value, quizPhoto = quiz?.let { photos[it.id.value] })
                },
            ),
        )
    }

    /**
     * The friends are resolved at most once for the page, and only when a quiz needs them. A
     * failed lookup fails the request: treating it as "no friends" would hide an outage, and
     * treating it as "readable" would widen the access.
     */
    private suspend fun readableQuizzes(quizzes: List<Quiz>, callerId: String): Either<ApplicationError, Map<String, Quiz>> {
        val needsFriends = quizzes.any {
            it is UserRegisteredQuiz && it.visibility == QuizVisibility.FRIEND && it.author.value != callerId
        }
        val friendIds = if (needsFriends) {
            acceptedFriendIds(friendshipApi, callerId).fold({ return Either.Left(it) }, { it })
        } else {
            emptySet()
        }
        return Either.Right(quizzes.filter { it.isReadableBy(callerId, friendIds) }.associateBy { it.id.value })
    }

    // Best-effort like the search previews: the lookup reads the cache only, and a failure yields
    // games without a photo instead of failing the history.
    private suspend fun quizPhotos(quizzes: Collection<Quiz>): Map<String, MediaDtoOut> {
        val taxonIds = quizzes.flatMap { it.species }.map { it.taxonId.value }.distinct()
        if (taxonIds.isEmpty()) return emptyMap()
        val previews = observationApi.getPreviewImagesForTaxa(GetPreviewImagesForTaxaQuery(taxonIds))
            .fold({ emptyMap() }, { it.previews })
        return quizzes.mapNotNull { quiz ->
            quiz.species.firstNotNullOfOrNull { previews[it.taxonId.value] }?.let { quiz.id.value to it }
        }.toMap()
    }

    private class LoadGameHistoryStep(
        override val id: String,
        private val findUserQuizGamePort: FindUserQuizGamePort,
        private val findQuizPort: FindQuizPort,
    ) : UseCaseWorkflow<GetGameHistoryState, GameHistoryLoadedState>() {

        override suspend fun executeWorkflow(
            input: GetGameHistoryState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<GameHistoryLoadedState>> =
            findUserQuizGamePort.findPage(input.userId, input.quizId, input.status, input.page).toUseCaseEither().fold(
                { Either.Left(it) },
                { games ->
                    findQuizPort.findByIds(games.items.map { it.quizId.value }.toSet()).toUseCaseEither()
                        .map { quizzes -> WorkflowResult(state = GameHistoryLoadedState(games, quizzes), context = context) }
                },
            )
    }
}

private data class GetGameHistoryRequest(
    val userId: String,
    val quizId: String?,
    val status: GameStatus?,
    val page: PageQuery,
) : UseCaseCommand

private data class GetGameHistoryState(
    val userId: String,
    val quizId: String?,
    val status: GameStatus?,
    val page: PageQuery,
) : WorkflowState

private data class GameHistoryLoadedState(val games: PagedResult<UserQuizGame>, val quizzes: List<Quiz>) : WorkflowState
