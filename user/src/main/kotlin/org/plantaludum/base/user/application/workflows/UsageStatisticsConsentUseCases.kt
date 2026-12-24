package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.GetUsageStatisticsConsentQuery
import org.plantaludum.base.user.application.port.`in`.RecordUsageStatisticsConsentCommand
import org.plantaludum.base.user.application.port.`in`.UsageStatisticsConsentDtoOut
import org.plantaludum.base.user.application.port.`in`.UsageStatisticsConsentStatus
import org.plantaludum.base.user.application.port.out.UsageStatisticsConsentPort
import org.plantaludum.base.user.domain.UsageStatisticsConsent
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock

internal class GetUsageStatisticsConsentUseCase(private val consents: UsageStatisticsConsentPort) {
    suspend fun execute(query: GetUsageStatisticsConsentQuery): Either<ApplicationError, UsageStatisticsConsentDtoOut> =
        either {
            val userId = userIdOf(query.userId).bind()
            consents.find(userId).mapLeft(::storageError).bind().toDtoOut()
        }
}

/**
 * Recording is an upsert: the same answer sent twice succeeds twice, and only moves the time of
 * the answer. The time comes from the server clock, never from the caller.
 */
internal class RecordUsageStatisticsConsentUseCase(
    private val consents: UsageStatisticsConsentPort,
    private val clock: Clock = Clock.systemUTC(),
) {
    suspend fun execute(command: RecordUsageStatisticsConsentCommand): Either<ApplicationError, UsageStatisticsConsentDtoOut> =
        either {
            val userId = userIdOf(command.userId).bind()
            consents.record(userId, command.accepted, clock.instant()).mapLeft(::storageError).bind().toDtoOut()
        }
}

private fun userIdOf(value: String): Either<ApplicationError, UserId> =
    either<ValidationErrors, UserId> { UserId.of(value) }
        // The text of a validation error quotes the rejected id, so the message stays constant.
        .mapLeft { ApplicationError.Validation(message = "The user id is not valid") }

// The message of a storage error can quote stored values, so only its class is exposed.
private fun storageError(error: WorkflowError): ApplicationError =
    ApplicationError.Unexpected(message = "The usage statistics consent store failed: ${error.javaClass.simpleName}")

private fun UsageStatisticsConsent.toDtoOut(): UsageStatisticsConsentDtoOut = when (this) {
    UsageStatisticsConsent.NotAnswered -> UsageStatisticsConsentDtoOut(UsageStatisticsConsentStatus.NOT_ANSWERED, null)
    is UsageStatisticsConsent.Accepted -> UsageStatisticsConsentDtoOut(UsageStatisticsConsentStatus.ACCEPTED, answeredAt)
    is UsageStatisticsConsent.Refused -> UsageStatisticsConsentDtoOut(UsageStatisticsConsentStatus.REFUSED, answeredAt)
}
