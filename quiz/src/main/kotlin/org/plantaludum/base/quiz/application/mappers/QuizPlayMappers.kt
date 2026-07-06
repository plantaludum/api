package org.plantaludum.base.quiz.application.mappers

import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameErrorDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionDtoOut
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.like.UserQuizLike
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression

internal fun UserQuizLike.toDtoOut(): UserQuizLikeDtoOut = UserQuizLikeDtoOut(
    id = id.value,
    userId = userId.value,
    quizId = quizId.value,
    likedAt = likedAt,
)

internal fun GameStatus.toDto(): GameStatusDto = when (this) {
    GameStatus.COMPLETED -> GameStatusDto.COMPLETED
    GameStatus.ABANDONED -> GameStatusDto.ABANDONED
}

internal fun GameStatusDto.toDomain(): GameStatus = when (this) {
    GameStatusDto.COMPLETED -> GameStatus.COMPLETED
    GameStatusDto.ABANDONED -> GameStatus.ABANDONED
}

internal fun UserQuizGame.toDtoOut(): UserQuizGameDtoOut = UserQuizGameDtoOut(
    id = id.value,
    userId = userId.value,
    quizId = quizId.value,
    status = status.toDto(),
    score = score,
    durationSeconds = durationSeconds,
    startedAt = startedAt,
    finishedAt = finishedAt,
    errors = errors.map { UserQuizGameErrorDtoOut(it.correctTaxonId.value, it.answeredTaxonId.value) },
)

internal fun UserQuizProgression.toDtoOut(): UserQuizProgressionDtoOut = UserQuizProgressionDtoOut(
    id = id.value,
    userId = userId.value,
    quizId = quizId.value,
    bestScore = bestScore,
    timesPlayed = timesPlayed,
    lastPlayedAt = lastPlayedAt,
)
