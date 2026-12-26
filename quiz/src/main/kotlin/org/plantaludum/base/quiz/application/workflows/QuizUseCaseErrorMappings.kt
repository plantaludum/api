package org.plantaludum.base.quiz.application.workflows

import org.plantaludum.base.quiz.application.port.`in`.GameIdConflictError
import org.plantaludum.base.quiz.application.port.`in`.InvalidGameError
import org.plantaludum.base.quiz.application.port.`in`.InvalidGameErrorsError
import org.plantaludum.base.quiz.application.port.`in`.QuizAlreadyLikedError
import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.base.quiz.application.port.`in`.UnknownQuizSpeciesError
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeNotFoundError
import org.plantaludum.common.application.error.ApplicationError
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

internal const val QUIZ_NOT_FOUND_CODE = "QUIZ_NOT_FOUND"
internal const val QUIZ_NOT_OWNED_CODE = "QUIZ_NOT_OWNED"
internal const val QUIZ_ALREADY_LIKED_CODE = "QUIZ_ALREADY_LIKED"
internal const val QUIZ_LIKE_NOT_FOUND_CODE = "QUIZ_LIKE_NOT_FOUND"
internal const val INVALID_GAME_CODE = "INVALID_GAME"
internal const val INVALID_GAME_ERRORS_CODE = "INVALID_GAME_ERRORS"
internal const val UNKNOWN_QUIZ_SPECIES_CODE = "UNKNOWN_QUIZ_SPECIES"
internal const val GAME_ID_CONFLICT_CODE = "GAME_ID_CONFLICT"

/** Maps quiz domain-error codes (authoring + play slices) to typed application errors. */
internal fun mapQuizDomainError(domainError: UseCaseError.DomainError): ApplicationError? =
  when (domainError.code) {
    QUIZ_NOT_FOUND_CODE -> QuizNotFoundError(domainError.message)
    QUIZ_NOT_OWNED_CODE -> ApplicationError.Forbidden(message = domainError.message)
    QUIZ_ALREADY_LIKED_CODE -> QuizAlreadyLikedError(domainError.message)
    QUIZ_LIKE_NOT_FOUND_CODE -> UserQuizLikeNotFoundError(domainError.message)
    INVALID_GAME_CODE -> InvalidGameError(domainError.message)
    INVALID_GAME_ERRORS_CODE -> InvalidGameErrorsError(domainError.message)
    UNKNOWN_QUIZ_SPECIES_CODE -> UnknownQuizSpeciesError(domainError.message)
    GAME_ID_CONFLICT_CODE -> GameIdConflictError(domainError.message)
    else -> null
  }
