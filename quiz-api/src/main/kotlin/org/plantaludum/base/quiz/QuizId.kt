package org.plantaludum.base.quiz

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.persistence.UuidGenerator
import org.plantaludum.common.types.SimpleType
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.isValid
import org.valiktor.validate
import java.util.UUID

/**
 * A quiz identifier. Quizzes are minted by Plantaludum (unlike taxon/observation ids, which
 * come from GBIF), so the value is a random UUID produced by [generate]. Being the only
 * UUID-typed id so far, [QuizId] doubles as the project's "uuid id" type; extract a shared
 * common type only once a second UUID id (e.g. FriendshipId) needs the same shape.
 */
class QuizId private constructor(override val value: String) : SimpleType<String>() {

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(value: String): QuizId = ensure {
            validate(QuizId(value)) {
                validate(QuizId::value).isValid { runCatching { UUID.fromString(it) }.isSuccess }
            }
        }.bind()

        fun generate(): QuizId = QuizId(UuidGenerator.nextId())
    }
}
