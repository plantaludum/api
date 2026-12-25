package org.plantaludum.base.feedback.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.Command

/**
 * The fields are the raw values of the request, checked by the use case. It carries the email
 * stated by the token of the caller and no other identity: without the account id, the use case
 * can neither store it nor log it.
 */
data class SubmitFeedbackCommand(
    val type: String?,
    val message: String?,
    val contactAllowed: Boolean?,
    val appVersion: String?,
    val platform: String?,
    val osVersion: String?,
    val deviceModel: String?,
    val language: String?,
    val environment: String?,
    /** Null for a caller without a token. */
    val callerEmail: String?,
) : Command {
    // The generated text would hold the message and the email, which must not reach a log record.
    override fun toString(): String = "SubmitFeedbackCommand(type=$type)"
}

@Schema(description = "A feedback about the software. Every field is required.")
data class SubmitFeedbackDtoIn(
    @get:Schema(description = "Kind of feedback.", allowableValues = ["improvement", "idea", "bug", "other"], example = "bug")
    val type: String,
    @get:Schema(
        description = "Text of the feedback. 10 to 2000 characters once the whitespace at its start and at its end " +
            "is removed, counted in UTF-16 code units.",
        example = "The search field loses its text when the screen rotates.",
    )
    val message: String,
    @get:Schema(
        description = "Whether the author agrees to be contacted about this feedback. Must be a JSON boolean. " +
            "When true and the request carries a bearer token, the email of the token is kept with the feedback. " +
            "Without a token, true is handled as false.",
        example = "false",
    )
    val contactAllowed: Boolean,
    @get:Schema(description = "Version of the software the feedback is about. 1 to 100 characters.", example = "1.3.0")
    val appVersion: String,
    @get:Schema(description = "Platform the software runs on.", allowableValues = ["android", "ios"], example = "android")
    val platform: String,
    @get:Schema(description = "Version of the operating system. 1 to 100 characters.", example = "16")
    val osVersion: String,
    @get:Schema(description = "Model of the device. 1 to 100 characters.", example = "Google Pixel 9")
    val deviceModel: String,
    @get:Schema(description = "Language the software is shown in. 1 to 100 characters.", example = "fr")
    val language: String,
    @get:Schema(description = "Environment of the build.", allowableValues = ["dev", "prod"], example = "prod")
    val environment: String,
)

/**
 * Lives in the `feedback` module, without a `feedback-api` module: no other module sends or reads
 * a feedback. Public only so that the public web adapter can receive it by injection.
 */
interface FeedbackApi {
    /** Succeeds once the feedback is stored. It does not wait for the issue tracker. */
    suspend fun submit(command: SubmitFeedbackCommand): Either<ApplicationError, Unit>
}
