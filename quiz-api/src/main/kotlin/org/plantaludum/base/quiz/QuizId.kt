package org.plantaludum.base.quiz

import arrow.core.raise.Raise
import org.plantaludum.common.types.UuidId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.newUuid
import org.plantaludum.common.types.uuidId

/**
 * A quiz identifier. Quizzes are minted by Plantaludum (unlike taxon/observation ids, which come
 * from GBIF), so [generate] produces a random UUID. Shares its UUID validation and generation with
 * every other UUID id through [UuidId].
 */
class QuizId private constructor(override val value: String) : UuidId() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): QuizId = uuidId(value, ::QuizId)

        fun generate(): QuizId = QuizId(newUuid())
    }
}
