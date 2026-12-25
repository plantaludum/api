package org.plantaludum.base.feedback.domain

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.common.types.ValidationError

/**
 * The text of a feedback, without the whitespace at its start and at its end. Its length is
 * counted in UTF-16 code units ([String.length]), so that a client that counts the same way
 * agrees with the limit.
 */
@JvmInline
internal value class FeedbackMessage private constructor(val value: String) {
    companion object {
        const val MIN_LENGTH = 10
        const val MAX_LENGTH = 2000

        fun of(value: String?): Either<ValidationError, FeedbackMessage> {
            val trimmed = value?.trim()
            return if (trimmed != null && trimmed.length in MIN_LENGTH..MAX_LENGTH) {
                FeedbackMessage(trimmed).right()
            } else {
                ValidationError("`message` must have $MIN_LENGTH to $MAX_LENGTH characters once trimmed").left()
            }
        }
    }
}

/** One short text about the software or the device a feedback was written on, trimmed. */
@JvmInline
internal value class DeviceText private constructor(val value: String) {
    companion object {
        const val MAX_LENGTH = 100

        fun of(field: String, value: String?): Either<ValidationError, DeviceText> {
            val trimmed = value?.trim()
            return if (trimmed != null && trimmed.length in 1..MAX_LENGTH) {
                DeviceText(trimmed).right()
            } else {
                ValidationError("`$field` must have 1 to $MAX_LENGTH characters once trimmed").left()
            }
        }
    }
}
