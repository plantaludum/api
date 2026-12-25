package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.port.out.AvatarGeneratorPort
import org.plantaludum.base.user.application.port.out.DirectoryUser
import org.plantaludum.base.user.application.port.out.KeycloakDirectoryPort
import org.plantaludum.base.user.application.port.out.MatchedUserIds
import org.plantaludum.base.user.application.port.out.ProfileSyncState
import org.plantaludum.base.user.application.port.out.ProfileSyncStatePort
import org.plantaludum.base.user.application.port.out.UsageStatisticsConsentPort
import org.plantaludum.base.user.application.port.out.UserAvatarPort
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.domain.GeneratedUserAvatar
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.RecordedUserProfile
import org.plantaludum.base.user.domain.UsageStatisticsConsent
import org.plantaludum.base.user.domain.UserAvatar
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

/** In-memory mirror with the same conditional-upsert semantics as the SQL adapter. */
internal class FakeUserProfilePort : UserProfilePort {
    data class Row(
        val username: String,
        val source: ProfileSource,
        val asOf: Instant,
        val registeredAt: Instant? = null,
        val createdAt: Instant = asOf,
    )

    val rows = linkedMapOf<String, Row>()
    var upsertCalls = 0
    var failWith: WorkflowError? = null

    override suspend fun findUsernames(ids: Set<String>): Either<WorkflowError, Map<String, String>> =
        failWith?.let { Either.Left(it) } ?: Either.Right(ids.mapNotNull { id -> rows[id]?.let { id to it.username } }.toMap())

    override suspend fun findIdsByName(term: String, limit: Int): Either<WorkflowError, MatchedUserIds> =
        failWith?.let { Either.Left(it) } ?: run {
            val ids = rows.filter { it.value.username.contains(term, ignoreCase = true) }.keys.sorted()
            Either.Right(MatchedUserIds(ids.take(limit), ids.size > limit))
        }

    override suspend fun findRecorded(id: String): Either<WorkflowError, RecordedUserProfile?> =
        failWith?.let { Either.Left(it) }
            ?: Either.Right(rows[id]?.let { RecordedUserProfile(id, it.username, it.createdAt, it.registeredAt) })

    override suspend fun upsert(
        profile: UserProfile,
        source: ProfileSource,
        asOf: Instant,
        registeredAt: Instant?,
    ): Either<WorkflowError, Boolean> {
        upsertCalls++
        failWith?.let { return Either.Left(it) }
        val id = profile.id.value
        val current = rows[id]
        val renamed = current == null || (current.username != profile.username.value && !current.asOf.isAfter(asOf))
        if (renamed) {
            rows[id] = Row(profile.username.value, source, asOf, current?.registeredAt, current?.createdAt ?: asOf)
        }
        val dated = registeredAt != null && rows.getValue(id).registeredAt != registeredAt
        if (dated) rows[id] = rows.getValue(id).copy(registeredAt = registeredAt)
        return Either.Right(renamed || dated)
    }

    override suspend fun deleteUnlessSeed(id: String): Either<WorkflowError, Boolean> {
        failWith?.let { return Either.Left(it) }
        val row = rows[id] ?: return Either.Right(false)
        if (row.source == ProfileSource.SEED) return Either.Right(false)
        rows.remove(id)
        return Either.Right(true)
    }

    override suspend fun findNonSeedIds(): Either<WorkflowError, Set<String>> =
        Either.Right(rows.filterValues { it.source != ProfileSource.SEED }.keys.toSet())
}

/** Simulated Keycloak: a user table, a list of "touched" ids, call counters and failure switches. */
internal class FakeKeycloakDirectory : KeycloakDirectoryPort {
    val users = linkedMapOf<String, String>()
    val registrations = mutableMapOf<String, Instant>()
    val touched = mutableListOf<Pair<Instant, String>>()
    var calls = 0
    var failEvents = false
    var failListAtOffset: Int? = null
    var lastSince: Instant? = null

    fun rename(id: String, username: String, at: Instant) { users[id] = username; touched += at to id }
    fun delete(id: String, at: Instant) { users.remove(id); touched += at to id }

    override suspend fun changedUserIdsSince(since: Instant): Either<WorkflowError, Set<String>> {
        calls++
        lastSince = since
        if (failEvents) return Either.Left(ServerError("events down"))
        return Either.Right(touched.filter { !it.first.isBefore(since) }.map { it.second }.toSet())
    }

    override suspend fun findUser(id: String): Either<WorkflowError, DirectoryUser?> {
        calls++
        return Either.Right(users[id]?.let { DirectoryUser(id, it, registrations[id]) })
    }

    override suspend fun listUsers(first: Int, max: Int): Either<WorkflowError, List<DirectoryUser>> {
        calls++
        if (failListAtOffset != null && first >= failListAtOffset!!) return Either.Left(ServerError("scan down"))
        return Either.Right(users.entries.drop(first).take(max).map { DirectoryUser(it.key, it.value, registrations[it.key]) })
    }
}

internal class FakeSyncStatePort : ProfileSyncStatePort {
    var state = ProfileSyncState(null, null)

    override suspend fun read(): Either<WorkflowError, ProfileSyncState> = Either.Right(state)

    override suspend fun advanceEventsCursor(to: Instant): Either<WorkflowError, Unit> {
        if (state.eventsCursor == null || state.eventsCursor!!.isBefore(to)) state = state.copy(eventsCursor = to)
        return Either.Right(Unit)
    }

    override suspend fun markFullScan(at: Instant): Either<WorkflowError, Unit> {
        state = state.copy(lastFullScanAt = at)
        return Either.Right(Unit)
    }
}

internal class FakeUsageStatisticsConsentPort : UsageStatisticsConsentPort {
    val answers = linkedMapOf<String, UsageStatisticsConsent.Answered>()
    var failWith: WorkflowError? = null

    override suspend fun find(userId: UserId): Either<WorkflowError, UsageStatisticsConsent> =
        failWith?.let { Either.Left(it) } ?: Either.Right(answers[userId.value] ?: UsageStatisticsConsent.NotAnswered)

    override suspend fun record(userId: UserId, accepted: Boolean, at: Instant): Either<WorkflowError, UsageStatisticsConsent.Answered> {
        failWith?.let { return Either.Left(it) }
        val answer = UsageStatisticsConsent.answered(accepted, at)
        answers[userId.value] = answer
        return Either.Right(answer)
    }

    override suspend fun delete(userId: String): Either<WorkflowError, Boolean> =
        failWith?.let { Either.Left(it) } ?: Either.Right(answers.remove(userId) != null)
}

/** In-memory avatar store that, like the SQL adapter, never replaces a kept avatar. */
internal class FakeUserAvatarPort : UserAvatarPort {
    val kept = linkedMapOf<String, GeneratedUserAvatar>()
    var failReadsWith: WorkflowError? = null
    var failInsertWith: WorkflowError? = null

    /** Runs right before an insert, to play another caller that inserts first. */
    var beforeInsert: () -> Unit = {}

    /** When false, an insert reports no error and keeps nothing. */
    var keepsInserts = true

    override suspend fun findRevision(userId: String): Either<WorkflowError, Int?> =
        failReadsWith?.let { Either.Left(it) } ?: Either.Right(kept[userId]?.let { 1 })

    override suspend fun find(userId: String): Either<WorkflowError, UserAvatar?> =
        failReadsWith?.let { Either.Left(it) } ?: Either.Right(kept[userId]?.let { UserAvatar(userId, it.svg, 1) })

    override suspend fun insertIfAbsent(avatar: GeneratedUserAvatar): Either<WorkflowError, Unit> {
        beforeInsert()
        failInsertWith?.let { return Either.Left(it) }
        if (keepsInserts) kept.putIfAbsent(avatar.userId, avatar)
        return Either.Right(Unit)
    }
}

internal class FakeAvatarGenerator(override val styleVersion: String = "0.1.0") : AvatarGeneratorPort {
    val seeds = mutableListOf<String>()
    var failWith: WorkflowError? = null

    override suspend fun generate(seed: String): Either<WorkflowError, String> {
        seeds += seed
        return failWith?.let { Either.Left(it) } ?: Either.Right(svgOf(seed))
    }

    companion object {
        fun svgOf(seed: String) = "<svg data-seed=\"$seed\"/>"
    }
}
