package org.plantaludum.base.quiz.application.port.out.game

import arrow.core.Either
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.common.workflow.WorkflowError

internal sealed interface GameRecording {
    data class Created(val game: UserQuizGame) : GameRecording

    /** The id was already recorded by the same user. [game] is the stored game, and nothing was written. */
    data class AlreadyRecorded(val game: UserQuizGame) : GameRecording

    data object IdOwnedByAnotherUser : GameRecording
}

internal interface RecordUserQuizGamePort {
    /**
     * Records [game], its mistakes and, for a COMPLETED game, the progression of its user on its
     * quiz, all together or not at all. The id of the game is recorded once.
     */
    suspend fun record(game: UserQuizGame): Either<WorkflowError, GameRecording>
}
