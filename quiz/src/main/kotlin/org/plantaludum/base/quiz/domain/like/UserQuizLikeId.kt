package org.plantaludum.base.quiz.domain.like

import arrow.core.raise.Raise
import org.plantaludum.common.types.UuidId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.newUuid
import org.plantaludum.common.types.uuidId

/** A quiz-like identifier. */
internal class UserQuizLikeId private constructor(override val value: String) : UuidId() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): UserQuizLikeId = uuidId(value, ::UserQuizLikeId)

        fun generate(): UserQuizLikeId = UserQuizLikeId(newUuid())
    }
}
