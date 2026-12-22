package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.runBlocking
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.RecordSeenUser
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.base.user.domain.Username
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import java.time.Instant
import java.util.Collections

/**
 * JWT path of the profile mirror: immediate, no external dependency.
 *
 * A bounded LRU memory of the last username written per id avoids any database access when the
 * caller's username did not change (the common case: one `get` per authenticated request). On a
 * change, a conditional upsert runs; its `source_as_of <= iat` guard keeps a still-valid token
 * issued *before* a rename already in the mirror from writing the old name back.
 *
 * Best-effort by contract: invalid claims, a database error or a missing table (API deployed
 * before `liquibase:update`) are logged and swallowed, so that authentication never fails because
 * of the mirror. The memory is only fed after a successful call, so the next request retries.
 *
 * Blocking on purpose: it runs inside the (synchronous) JWT conversion, on a virtual thread.
 */
internal class RecordSeenUserUseCase(
    private val userProfilePort: UserProfilePort,
    capacity: Int = DEFAULT_CAPACITY,
) : RecordSeenUser {

    private val log = structuredLogger(RecordSeenUserUseCase::class)

    private val lastWritten: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > capacity
        },
    )

    override fun record(id: String, username: String, asOf: Instant) {
        if (lastWritten[id] == username) return

        val profile = either { UserProfile(UserId.of(id), Username.of(username)) }.fold(
            { errors ->
                // Only the number of errors: the text of a validation error quotes the rejected name.
                log.atWarn {
                    message = "Profile sync ignored the claims of a token"
                    fields(LogFields.USER_ID to id, "validation_errors" to errors.size)
                }
                return
            },
            { it },
        )

        val outcome: Either<String, Boolean> = try {
            runBlocking { userProfilePort.upsert(profile, ProfileSource.JWT, asOf) }.mapLeft { it.javaClass.simpleName }
        } catch (ex: Exception) {
            // The class only: the text of a database error can quote the user name.
            Either.Left(ex.javaClass.simpleName)
        }
        outcome.fold(
            { cause ->
                log.atWarn {
                    message = "Profile sync could not store a profile from its token"
                    fields(LogFields.USER_ID to id, LogFields.ERROR_TYPE to cause)
                }
            },
            { written ->
                if (written) {
                    log.atDebug {
                        message = "Profile sync stored a profile from its token"
                        fields(LogFields.USER_ID to id)
                    }
                }
                lastWritten[id] = username
            },
        )
    }

    companion object {
        const val DEFAULT_CAPACITY = 10_000
    }
}
