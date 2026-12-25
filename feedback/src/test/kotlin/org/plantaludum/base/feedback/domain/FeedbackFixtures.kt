package org.plantaludum.base.feedback.domain

import arrow.core.Either
import java.time.Instant

internal fun validFeedback(
    type: String? = "bug",
    message: String? = "The search field loses its text.",
    contactAllowed: Boolean? = false,
    appVersion: String? = "1.3.0",
    platform: String? = "ios",
    osVersion: String? = "18.2",
    deviceModel: String? = "iPhone15,2",
    language: String? = "fr",
    environment: String? = "prod",
) = Feedback.of(type, message, contactAllowed, appVersion, platform, osVersion, deviceModel, language, environment)

internal fun pendingFeedback(
    id: String = "feedback-1",
    type: String = "bug",
    message: String = "The search field loses its text.",
    contactEmail: String? = null,
    createdAt: Instant = Instant.parse("2026-12-24T10:00:00Z"),
): PendingFeedback = PendingFeedback(
    id,
    (validFeedback(type = type, message = message) as Either.Right).value.content,
    contactEmail,
    createdAt,
)
