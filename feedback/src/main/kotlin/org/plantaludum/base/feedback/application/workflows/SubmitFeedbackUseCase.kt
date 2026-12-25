package org.plantaludum.base.feedback.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.feedback.application.port.`in`.SubmitFeedbackCommand
import org.plantaludum.base.feedback.application.port.out.FeedbackStorePort
import org.plantaludum.base.feedback.domain.Feedback
import org.plantaludum.base.feedback.domain.PendingFeedback
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.toErrStrings
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.util.UUID

internal class SubmitFeedbackUseCase(
    private val store: FeedbackStorePort,
    private val clock: Clock = Clock.systemUTC(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun execute(command: SubmitFeedbackCommand): Either<ApplicationError, Unit> = either {
        val feedback = with(command) {
            Feedback.of(type, message, contactAllowed, appVersion, platform, osVersion, deviceModel, language, environment)
        }.mapLeft { errors -> ApplicationError.Validation(message = errors.toErrStrings().joinToString("; ")) }.bind()

        // An agreement to be contacted without a usable email keeps no identity instead of being
        // refused: the feedback itself is still worth keeping.
        val contactEmail = command.callerEmail
            ?.takeIf { feedback.contactAllowed && it.isNotBlank() && it.length <= MAX_EMAIL_LENGTH }

        store.insert(PendingFeedback(newId(), feedback.content, contactEmail, clock.instant()))
            .mapLeft(::storageError)
            .bind()
    }

    private companion object {
        /** Longest email address the store accepts. */
        const val MAX_EMAIL_LENGTH = 320
    }
}

// The message of a storage error can quote stored values, so only its class is exposed.
private fun storageError(error: WorkflowError): ApplicationError =
    ApplicationError.Unexpected(message = "The feedback store failed: ${error.javaClass.simpleName}")
