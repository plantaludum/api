package org.plantaludum.common.types

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.common.persistence.UuidGenerator
import java.util.UUID

/**
 * Base for identifiers whose value is a canonical UUID string. Concrete ids stay distinct nominal
 * types (so a `QuizId` can never be passed where a `FriendshipId` is expected); this base only
 * centralizes the shared UUID validation and generation so each id no longer duplicates it.
 *
 * Typical concrete id:
 * ```
 * class QuizId private constructor(override val value: String) : UuidId() {
 *   companion object {
 *     context(_: Raise<ValidationErrors>)
 *     fun of(value: String): QuizId = uuidId(value, ::QuizId)
 *     fun generate(): QuizId = QuizId(newUuid())
 *   }
 * }
 * ```
 */
abstract class UuidId : SimpleType<String>()

/**
 * Validates [value] is a canonical UUID string and builds the id via [ctor], raising a
 * [ValidationErrors] naming the concrete type otherwise. [ctor] is normally the private
 * constructor reference (e.g. `::QuizId`), reachable from the id's own companion.
 */
context(raise: Raise<ValidationErrors>)
inline fun <reified T : UuidId> uuidId(value: String, ctor: (String) -> T): T {
  if (runCatching { UUID.fromString(value) }.isFailure) {
    raise.raise(nonEmptyListOf(ValidationError("'$value' is not a valid ${T::class.simpleName} (expected a UUID)")))
  }
  return ctor(value)
}

/** A freshly minted UUID string for a new id's `generate()`. */
fun newUuid(): String = UuidGenerator.nextId()
