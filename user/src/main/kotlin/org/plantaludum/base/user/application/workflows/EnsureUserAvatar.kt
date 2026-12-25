package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.base.user.application.port.out.AvatarGeneratorPort
import org.plantaludum.base.user.application.port.out.UserAvatarPort
import org.plantaludum.base.user.domain.GeneratedUserAvatar
import org.plantaludum.base.user.domain.UserAvatar
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.logging.withLogContext
import org.plantaludum.common.workflow.WorkflowError

/** Why an account has no avatar to give. */
internal sealed interface AvatarUnavailable {
    /** The avatar store could not be read, so whether the account has an avatar is not known. */
    data class ReadFailed(val cause: WorkflowError) : AvatarUnavailable

    /** The account has no avatar and generation is switched off. */
    data object GenerationOff : AvatarUnavailable

    /** The account has no avatar and the generator gave none. */
    data class GenerationFailed(val cause: WorkflowError) : AvatarUnavailable

    /** The account has no avatar and the generated one could not be kept. */
    data class NotKept(val cause: WorkflowError) : AvatarUnavailable
}

/** The address of the avatar image of an account, for the revision of the image it has. */
internal fun interface AvatarAddress {
    fun of(userId: String, revision: Int): String
}

/**
 * Gives the avatar of an account that has a profile, and generates it first when the account has
 * none. The avatar kept is never replaced.
 *
 * The seed is the id of the account, so two generations for the same account give the same image
 * and two simultaneous first reads cannot disagree. A [generator] of `null` means that generation
 * is switched off: the avatars already kept are still given.
 */
internal class EnsureUserAvatar(
    private val userAvatarPort: UserAvatarPort,
    private val generator: AvatarGeneratorPort?,
) {
    private val log = structuredLogger(EnsureUserAvatar::class)

    /** The address of the avatar of [userId], or `null` when the account has no avatar to give. */
    suspend fun address(userId: String, address: AvatarAddress): String? =
        revision(userId).fold({ null }, { address.of(userId, it) })

    suspend fun revision(userId: String): Either<AvatarUnavailable, Int> =
        ensure(userId) { userAvatarPort.findRevision(userId) }

    suspend fun avatar(userId: String): Either<AvatarUnavailable, UserAvatar> =
        ensure(userId) { userAvatarPort.find(userId) }

    private suspend fun <T : Any> ensure(
        userId: String,
        read: suspend () -> Either<WorkflowError, T?>,
    ): Either<AvatarUnavailable, T> {
        val kept = read().fold({ return storeFailed(userId, AvatarUnavailable.ReadFailed(it), it).left() }, { it })
        if (kept != null) return kept.right()
        val generator = generator ?: return AvatarUnavailable.GenerationOff.left()

        val svg = withLogContext(LogFields.USER_ID to userId) { generator.generate(seed = userId) }
            .fold({ return AvatarUnavailable.GenerationFailed(it).left() }, { it })
        userAvatarPort.insertIfAbsent(GeneratedUserAvatar(userId, seed = userId, generator.styleVersion, svg))
            .onLeft { return storeFailed(userId, AvatarUnavailable.NotKept(it), it).left() }
        // Read again instead of answering what was just generated: when another read of the same
        // account inserted first, its row is the avatar of the account.
        return read().fold(
            { storeFailed(userId, AvatarUnavailable.ReadFailed(it), it).left() },
            { it?.right() ?: AvatarNotKept().let { cause -> storeFailed(userId, AvatarUnavailable.NotKept(cause), cause).left() } },
        )
    }

    // A generator failure is logged by the generator. The class of the cause is logged, not its
    // text, because the text of a database error can quote a stored value.
    private fun storeFailed(userId: String, reason: AvatarUnavailable, cause: WorkflowError): AvatarUnavailable {
        log.atWarn {
            message = "Avatar store failed"
            fields(LogFields.USER_ID to userId, LogFields.ERROR_TYPE to cause::class.simpleName)
        }
        return reason
    }
}

/** The insert reported no error but no avatar is stored, as when the profile is deleted meanwhile. */
internal class AvatarNotKept : WorkflowError("The avatar was generated but is not stored.")
