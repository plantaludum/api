package org.plantaludum.base.quiz.domain.progression

import arrow.core.raise.Raise
import org.plantaludum.common.types.UuidId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.newUuid
import org.plantaludum.common.types.uuidId

/** A per-(user, quiz) progression identifier. */
internal class UserQuizProgressionId private constructor(override val value: String) : UuidId() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): UserQuizProgressionId = uuidId(value, ::UserQuizProgressionId)

        fun generate(): UserQuizProgressionId = UserQuizProgressionId(newUuid())
    }
}
