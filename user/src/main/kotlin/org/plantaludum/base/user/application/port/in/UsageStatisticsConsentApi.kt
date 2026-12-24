package org.plantaludum.base.user.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query
import java.time.Instant

data class GetUsageStatisticsConsentQuery(val userId: String) : Query

data class RecordUsageStatisticsConsentCommand(val userId: String, val accepted: Boolean) : Command

enum class UsageStatisticsConsentStatus { ACCEPTED, REFUSED, NOT_ANSWERED }

@Schema(description = "Request body to record the answer of the account to the usage statistics consent.")
data class RecordUsageStatisticsConsentDtoIn(
    @get:Schema(description = "true to accept, false to refuse. Must be a JSON boolean.", example = "true")
    val accepted: Boolean,
)

@Schema(description = "The answer of an account to the usage statistics consent.")
data class UsageStatisticsConsentDtoOut(
    @get:Schema(description = "ACCEPTED or REFUSED for the last recorded answer, NOT_ANSWERED when none was recorded.")
    val status: UsageStatisticsConsentStatus,
    @get:Schema(description = "When the last answer was recorded, set by the server. Null when the status is NOT_ANSWERED.")
    val answeredAt: Instant?,
)

/**
 * Lives in the `user` module, not in `user-api`: no other module reads or writes the answer of an
 * account. Public only so that the public web adapter can receive it by injection.
 */
interface UsageStatisticsConsentApi {
    suspend fun get(query: GetUsageStatisticsConsentQuery): Either<ApplicationError, UsageStatisticsConsentDtoOut>
    suspend fun record(command: RecordUsageStatisticsConsentCommand): Either<ApplicationError, UsageStatisticsConsentDtoOut>
}
