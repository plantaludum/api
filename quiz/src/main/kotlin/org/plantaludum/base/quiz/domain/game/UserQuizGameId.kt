package org.plantaludum.base.quiz.domain.game

import arrow.core.raise.Raise
import org.plantaludum.common.types.UuidId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.newUuid
import org.plantaludum.common.types.uuidId

/** A recorded-game identifier. */
internal class UserQuizGameId private constructor(override val value: String) : UuidId() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): UserQuizGameId = uuidId(value, ::UserQuizGameId)

        fun generate(): UserQuizGameId = UserQuizGameId(newUuid())
    }
}
