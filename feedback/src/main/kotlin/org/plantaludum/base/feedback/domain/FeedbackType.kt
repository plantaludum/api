package org.plantaludum.base.feedback.domain

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.common.types.ValidationError

/** [code] is the value exchanged with callers and stored. */
internal enum class FeedbackType(val code: String) {
    IMPROVEMENT("improvement"),
    IDEA("idea"),
    BUG("bug"),
    OTHER("other");

    companion object {
        fun of(value: String?): Either<ValidationError, FeedbackType> = oneOf("type", value, entries) { it.code }
    }
}

internal enum class Platform(val code: String) {
    ANDROID("android"),
    IOS("ios");

    companion object {
        fun of(value: String?): Either<ValidationError, Platform> = oneOf("platform", value, entries) { it.code }
    }
}

internal enum class Environment(val code: String) {
    DEV("dev"),
    PROD("prod");

    companion object {
        fun of(value: String?): Either<ValidationError, Environment> = oneOf("environment", value, entries) { it.code }
    }
}

// The error names the field and the allowed codes, never the refused value: the text of a
// validation error reaches the response and can reach a log record.
private fun <T> oneOf(field: String, value: String?, allowed: List<T>, code: (T) -> String): Either<ValidationError, T> =
    allowed.firstOrNull { code(it) == value }?.right()
        ?: ValidationError("`$field` must be one of ${allowed.joinToString(", ") { code(it) }}").left()
