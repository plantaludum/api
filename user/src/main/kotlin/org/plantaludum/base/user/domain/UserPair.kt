package org.plantaludum.base.user.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

/**
 * Canonical identity of an unordered couple of users: the two ids are sorted into [lower]/[upper]
 * so `(A, B)` and `(B, A)` produce the same pair, preventing duplicate friendships. [of] raises
 * if the two users are the same, making self-pairing (and therefore self-friendship)
 * unrepresentable.
 *
 * Equality is by-instance via [UserId] (a [org.plantaludum.common.types.SimpleType]); compare on
 * [lower]/[upper] `.value` rather than on whole pairs.
 */
internal data class UserPair private constructor(val lower: UserId, val upper: UserId) {
    companion object {
        context(raise: Raise<ValidationErrors>)
        fun of(a: UserId, b: UserId): UserPair {
            raise.ensure(a.value != b.value) {
                nonEmptyListOf(ValidationError("A user pair requires two distinct users"))
            }
            return if (a.value <= b.value) UserPair(a, b) else UserPair(b, a)
        }
    }

    fun contains(userId: UserId): Boolean = userId.value == lower.value || userId.value == upper.value
}
