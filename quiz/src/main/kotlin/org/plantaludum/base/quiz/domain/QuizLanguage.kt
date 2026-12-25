package org.plantaludum.base.quiz.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

/**
 * The language of the name of a quiz, as an ISO 639-3 code (for example `fra`). A quiz whose
 * language is not known has no [QuizLanguage]: `und` is refused, so that "unknown" has one
 * representation only.
 */
@JvmInline
internal value class QuizLanguage private constructor(val value: String) {
    companion object {
        private const val UNDETERMINED = "und"
        private val ISO_639_3 = Regex("[a-z]{3}")

        context(raise: Raise<ValidationErrors>)
        fun of(value: String): QuizLanguage {
            if (!ISO_639_3.matches(value) || value == UNDETERMINED) {
                raise.raise(nonEmptyListOf(ValidationError("'$value' is not an ISO 639-3 language code")))
            }
            return QuizLanguage(value)
        }
    }
}
