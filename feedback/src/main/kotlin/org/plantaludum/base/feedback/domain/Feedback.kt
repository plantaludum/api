package org.plantaludum.base.feedback.domain

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import java.time.Instant

/** What a feedback says and where it was written. Holds nothing about its author. */
internal data class FeedbackContent(
    val type: FeedbackType,
    val message: FeedbackMessage,
    val appVersion: DeviceText,
    val platform: Platform,
    val osVersion: DeviceText,
    val deviceModel: DeviceText,
    val language: DeviceText,
    val environment: Environment,
)

/** A feedback as its author sent it: its content and whether the author agrees to be contacted. */
internal data class Feedback(
    val content: FeedbackContent,
    val contactAllowed: Boolean,
) {
    companion object {
        /** Checks every field and reports all the refused ones together, each by its name. */
        fun of(
            type: String?,
            message: String?,
            contactAllowed: Boolean?,
            appVersion: String?,
            platform: String?,
            osVersion: String?,
            deviceModel: String?,
            language: String?,
            environment: String?,
        ): Either<ValidationErrors, Feedback> = Either.zipOrAccumulate(
            FeedbackType.of(type),
            FeedbackMessage.of(message),
            contactAllowed?.right() ?: ValidationError("`contactAllowed` must be a JSON boolean").left(),
            DeviceText.of("appVersion", appVersion),
            Platform.of(platform),
            DeviceText.of("osVersion", osVersion),
            DeviceText.of("deviceModel", deviceModel),
            DeviceText.of("language", language),
            Environment.of(environment),
        ) { validType, validMessage, validContact, validAppVersion, validPlatform, validOsVersion, validModel, validLanguage, validEnvironment ->
            Feedback(
                FeedbackContent(
                    validType, validMessage, validAppVersion, validPlatform, validOsVersion, validModel, validLanguage,
                    validEnvironment,
                ),
                validContact,
            )
        }
    }
}

/**
 * A feedback that is stored and not forwarded yet. [contactEmail] is the only identity a feedback
 * can hold, and only for an author who agreed to be contacted.
 */
internal data class PendingFeedback(
    val id: String,
    val content: FeedbackContent,
    val contactEmail: String?,
    val createdAt: Instant,
)
