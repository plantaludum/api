package org.plantaludum.base.quiz.application.mappers

import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.quiz.application.port.`in`.GameErrorReasonDto
import org.plantaludum.base.quiz.application.port.`in`.GameLevelDto
import org.plantaludum.base.quiz.application.port.`in`.GameNamesDto
import org.plantaludum.base.quiz.application.port.`in`.GameSettingsDto
import org.plantaludum.base.quiz.application.port.`in`.GameStatusDto
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameErrorDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameHistoryItemDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionDtoOut
import org.plantaludum.base.quiz.domain.game.GameErrorReason
import org.plantaludum.base.quiz.domain.game.GameLevel
import org.plantaludum.base.quiz.domain.game.GameNames
import org.plantaludum.base.quiz.domain.game.GameSettings
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.answeredTaxonId
import org.plantaludum.base.quiz.domain.game.reason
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

internal fun GameLevel.toDto(): GameLevelDto = when (this) {
    GameLevel.DISCOVERY -> GameLevelDto.DISCOVERY
    GameLevel.INTERMEDIATE -> GameLevelDto.INTERMEDIATE
    GameLevel.EXPERT -> GameLevelDto.EXPERT
    GameLevel.CUSTOM -> GameLevelDto.CUSTOM
}

internal fun GameLevelDto.toDomain(): GameLevel = when (this) {
    GameLevelDto.DISCOVERY -> GameLevel.DISCOVERY
    GameLevelDto.INTERMEDIATE -> GameLevel.INTERMEDIATE
    GameLevelDto.EXPERT -> GameLevel.EXPERT
    GameLevelDto.CUSTOM -> GameLevel.CUSTOM
}

internal fun GameNames.toDto(): GameNamesDto = when (this) {
    GameNames.BOTH -> GameNamesDto.BOTH
    GameNames.COMMON -> GameNamesDto.COMMON
    GameNames.SCIENTIFIC -> GameNamesDto.SCIENTIFIC
}

internal fun GameNamesDto.toDomain(): GameNames = when (this) {
    GameNamesDto.BOTH -> GameNames.BOTH
    GameNamesDto.COMMON -> GameNames.COMMON
    GameNamesDto.SCIENTIFIC -> GameNames.SCIENTIFIC
}

internal fun GameErrorReason.toDto(): GameErrorReasonDto = when (this) {
    GameErrorReason.WRONG_ANSWER -> GameErrorReasonDto.WRONG_ANSWER
    GameErrorReason.SKIPPED -> GameErrorReasonDto.SKIPPED
    GameErrorReason.TIME_UP -> GameErrorReasonDto.TIME_UP
}

internal fun GameErrorReasonDto.toDomain(): GameErrorReason = when (this) {
    GameErrorReasonDto.WRONG_ANSWER -> GameErrorReason.WRONG_ANSWER
    GameErrorReasonDto.SKIPPED -> GameErrorReason.SKIPPED
    GameErrorReasonDto.TIME_UP -> GameErrorReason.TIME_UP
}

internal fun GameSettings.toDto(): GameSettingsDto = GameSettingsDto(
    level = level.toDto(),
    plantCount = plantCount,
    photosPerQuestion = photosPerQuestion,
    names = names.toDto(),
    timeLimitSeconds = timeLimitSeconds,
)

internal fun UserQuizGameError.toDtoOut(): UserQuizGameErrorDtoOut = UserQuizGameErrorDtoOut(
    correctTaxonId = correctTaxonId.value,
    reason = reason.toDto(),
    answeredTaxonId = answeredTaxonId?.value,
)

internal fun UserQuizGame.toDtoOut(): UserQuizGameDtoOut = UserQuizGameDtoOut(
    id = id.value,
    userId = userId.value,
    quizId = quizId.value,
    status = status.toDto(),
    settings = settings.toDto(),
    questionCount = questionCount,
    rightAnswerCount = rightAnswerCount,
    durationSeconds = durationSeconds,
    startedAt = startedAt,
    finishedAt = finishedAt,
    errors = errors.map { it.toDtoOut() },
)

internal fun UserQuizGame.toHistoryItem(quizName: String?, quizPhoto: MediaDtoOut?): UserQuizGameHistoryItemDtoOut =
    UserQuizGameHistoryItemDtoOut(
        id = id.value,
        userId = userId.value,
        quizId = quizId.value,
        status = status.toDto(),
        settings = settings.toDto(),
        questionCount = questionCount,
        rightAnswerCount = rightAnswerCount,
        durationSeconds = durationSeconds,
        startedAt = startedAt,
        finishedAt = finishedAt,
        errors = errors.map { it.toDtoOut() },
        quizName = quizName,
        quizPhoto = quizPhoto,
    )

internal fun UserQuizProgression.toDtoOut(): UserQuizProgressionDtoOut = UserQuizProgressionDtoOut(
    id = id.value,
    userId = userId.value,
    quizId = quizId.value,
    timesPlayed = timesPlayed,
    lastPlayedAt = lastPlayedAt,
)
