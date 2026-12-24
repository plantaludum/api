package org.plantaludum.base.user.application.workflows

import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.fields
import arrow.core.Either
import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UsageStatisticsConsent
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class SyncUserProfilesUseCaseTest {

    private val t0 = Instant.parse("2026-12-07T10:00:00Z")
    private val alice = "aaaaaaaa-0000-0000-0000-000000000001"
    private val bob = "bbbbbbbb-0000-0000-0000-000000000002"
    private val seed = "cccccccc-0000-0000-0000-000000000003"

    private class MutableClock(var now: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }

    private val clock = MutableClock(t0)
    private val directory = FakeKeycloakDirectory()
    private val profiles = FakeUserProfilePort()
    private val consents = FakeUsageStatisticsConsentPort()
    private val state = FakeSyncStatePort()
    private val sync = SyncUserProfilesUseCase(
        directory, profiles, consents, state, eventsOverlap = Duration.ofMinutes(2), clock = clock, scanPageSize = 2,
    )

    @Test
    fun `a third-party rename is applied from the re-read state, not the event`() = runBlocking {
        profiles.rows[alice] = FakeUserProfilePort.Row("alice", ProfileSource.JWT, t0.minusSeconds(3600))
        state.state = state.state.copy(eventsCursor = t0)
        clock.now = t0.plusSeconds(5)
        directory.rename(alice, "alice-renamed", t0.plusSeconds(5))
        clock.now = t0.plusSeconds(15) // next poll, one interval later

        val report = (sync.catchUpOnce() as Either.Right).value

        assertThat(profiles.rows[alice]?.username).isEqualTo("alice-renamed")
        assertThat(profiles.rows[alice]?.source).isEqualTo(ProfileSource.KEYCLOAK)
        assertThat(report.written).isEqualTo(1)
        // Read from cursor − overlap; the cursor moves to the poll start.
        assertThat(directory.lastSince).isEqualTo(t0.minus(Duration.ofMinutes(2)))
        assertThat(state.state.eventsCursor).isEqualTo(t0.plusSeconds(15))
    }

    @Test
    fun `the catch-up writes the registration date of an account whose username did not change`() = runBlocking {
        val registeredAt = Instant.parse("2026-03-14T09:30:00Z")
        profiles.rows[alice] = FakeUserProfilePort.Row("alice", ProfileSource.JWT, t0.minusSeconds(3600))
        directory.users[alice] = "alice"
        directory.registrations[alice] = registeredAt
        state.state = state.state.copy(eventsCursor = t0)
        directory.touched += t0.plusSeconds(1) to alice
        clock.now = t0.plusSeconds(15)

        val report = (sync.catchUpOnce() as Either.Right).value

        assertThat(profiles.rows[alice]?.registeredAt).isEqualTo(registeredAt)
        assertThat(profiles.rows[alice]?.username).isEqualTo("alice")
        assertThat(report.written).isEqualTo(1)
    }

    @Test
    fun `the reconciliation writes the registration date of every account, and a rename keeps it`() = runBlocking {
        val registeredAt = Instant.parse("2026-03-14T09:30:00Z")
        profiles.rows[alice] = FakeUserProfilePort.Row("alice", ProfileSource.JWT, t0.minusSeconds(3600))
        directory.users[alice] = "alice"
        directory.users[bob] = "bob"
        directory.registrations[alice] = registeredAt
        directory.registrations[bob] = registeredAt.plusSeconds(86_400)

        val first = (sync.reconcileOnce() as Either.Right).value

        assertThat(first.written).isEqualTo(2)
        assertThat(profiles.rows[alice]?.registeredAt).isEqualTo(registeredAt)
        assertThat(profiles.rows[bob]?.registeredAt).isEqualTo(registeredAt.plusSeconds(86_400))

        clock.now = t0.plusSeconds(60)
        directory.users[alice] = "alice-renamed"
        val second = (sync.reconcileOnce() as Either.Right).value

        assertThat(second.written).isEqualTo(1)
        assertThat(profiles.rows[alice]?.username).isEqualTo("alice-renamed")
        assertThat(profiles.rows[alice]?.registeredAt).isEqualTo(registeredAt)
    }

    @Test
    fun `a deleted account is removed, a SEED row never`() = runBlocking {
        profiles.rows[bob] = FakeUserProfilePort.Row("bob", ProfileSource.KEYCLOAK, t0)
        profiles.rows[seed] = FakeUserProfilePort.Row("instelce", ProfileSource.SEED, Instant.EPOCH)
        state.state = state.state.copy(eventsCursor = t0)
        directory.touched += t0.plusSeconds(1) to bob
        directory.touched += t0.plusSeconds(1) to seed // unknown to Keycloak (demo author)
        clock.now = t0.plusSeconds(15)

        val report = (sync.catchUpOnce() as Either.Right).value

        assertThat(profiles.rows[bob]).isNull()
        assertThat(profiles.rows[seed]?.username).isEqualTo("instelce")
        assertThat(report.deleted).isEqualTo(1)
    }

    @Test
    fun `duplicates and arbitrary order converge to the current state`() = runBlocking {
        state.state = state.state.copy(eventsCursor = t0)
        directory.rename(alice, "a1", t0.plusSeconds(1))
        directory.rename(alice, "a2", t0.plusSeconds(2))
        directory.touched += t0.plusSeconds(1) to alice
        clock.now = t0.plusSeconds(15)
        sync.catchUpOnce()
        sync.catchUpOnce()
        assertThat(profiles.rows[alice]?.username).isEqualTo("a2")
    }

    @Test
    fun `the cursor advances on an empty poll and never on a failed one`() = runBlocking {
        state.state = state.state.copy(eventsCursor = t0)
        clock.now = t0.plusSeconds(15)
        sync.catchUpOnce()
        assertThat(state.state.eventsCursor).isEqualTo(t0.plusSeconds(15))

        directory.failEvents = true
        clock.now = t0.plusSeconds(30)
        assertThat(sync.catchUpOnce().isLeft()).isTrue()
        assertThat(state.state.eventsCursor).isEqualTo(t0.plusSeconds(15))
    }

    @Test
    fun `the cursor is monotonic`() = runBlocking {
        state.state = state.state.copy(eventsCursor = t0.plusSeconds(100))
        clock.now = t0.plusSeconds(50) // another instance already went further
        sync.catchUpOnce()
        assertThat(state.state.eventsCursor).isEqualTo(t0.plusSeconds(100))
    }

    @Test
    fun `reconciliation inserts missing accounts, fixes divergent names and deletes vanished ones`() = runBlocking {
        directory.users[alice] = "alice"
        directory.users[bob] = "bob-new"
        directory.users["dddddddd-0000-0000-0000-000000000004"] = "dora"
        profiles.rows[bob] = FakeUserProfilePort.Row("bob-old", ProfileSource.JWT, t0.minusSeconds(60))
        profiles.rows["eeeeeeee-0000-0000-0000-000000000005"] = FakeUserProfilePort.Row("gone", ProfileSource.JWT, t0.minusSeconds(60))
        profiles.rows[seed] = FakeUserProfilePort.Row("instelce", ProfileSource.SEED, Instant.EPOCH)

        val report = (sync.reconcileOnce() as Either.Right).value

        assertThat(profiles.rows.keys).containsOnly(alice, bob, "dddddddd-0000-0000-0000-000000000004", seed)
        assertThat(profiles.rows[bob]?.username).isEqualTo("bob-new")
        assertThat(report.seen).isEqualTo(3)
        assertThat(report.deleted).isEqualTo(1)
        assertThat(report.deletionSkipped).isFalse()
        assertThat(state.state.lastFullScanAt).isEqualTo(t0)
    }

    @Test
    fun `an interrupted scan deletes nothing`() = runBlocking {
        directory.users[alice] = "alice"
        directory.users[bob] = "bob"
        directory.users["dddddddd-0000-0000-0000-000000000004"] = "dora"
        directory.failListAtOffset = 2 // the second page fails
        profiles.rows["eeeeeeee-0000-0000-0000-000000000005"] = FakeUserProfilePort.Row("gone", ProfileSource.JWT, t0)

        val report = (sync.reconcileOnce() as Either.Right).value

        assertThat(profiles.rows.containsKey("eeeeeeee-0000-0000-0000-000000000005")).isTrue()
        assertThat(report.deletionSkipped).isTrue()
        assertThat(state.state.lastFullScanAt).isNull()
    }

    @Test
    fun `the 50 percent guard blocks a massive deletion`() = runBlocking {
        directory.users[alice] = "alice"
        (1..3).forEach { profiles.rows["ffffffff-0000-0000-0000-00000000000$it"] = FakeUserProfilePort.Row("u$it", ProfileSource.JWT, t0) }
        profiles.rows[alice] = FakeUserProfilePort.Row("alice", ProfileSource.JWT, t0)

        val report = (sync.reconcileOnce() as Either.Right).value

        assertThat(profiles.rows.size).isEqualTo(4) // 3 of 4 would go: over 50 %, nothing deleted
        assertThat(report.deletionSkipped).isTrue()
    }

    @Test
    fun `the consent of an account deleted in the directory is removed with its profile`() = runBlocking {
        profiles.rows[bob] = FakeUserProfilePort.Row("bob", ProfileSource.KEYCLOAK, t0)
        profiles.rows[alice] = FakeUserProfilePort.Row("alice", ProfileSource.KEYCLOAK, t0)
        directory.users[alice] = "alice"
        consents.answers[bob] = UsageStatisticsConsent.Accepted(t0)
        consents.answers[alice] = UsageStatisticsConsent.Refused(t0)
        state.state = state.state.copy(eventsCursor = t0)
        directory.delete(bob, t0.plusSeconds(1))
        directory.touched += t0.plusSeconds(1) to alice
        clock.now = t0.plusSeconds(15)

        sync.catchUpOnce()

        assertThat(consents.answers.keys).containsOnly(alice)
    }

    @Test
    fun `the consent of a deleted account without a profile row is removed too`() = runBlocking {
        consents.answers[bob] = UsageStatisticsConsent.Accepted(t0)
        state.state = state.state.copy(eventsCursor = t0)
        directory.delete(bob, t0.plusSeconds(1))
        clock.now = t0.plusSeconds(15)

        val report = (sync.catchUpOnce() as Either.Right).value

        assertThat(consents.answers.containsKey(bob)).isFalse()
        assertThat(report.deleted).isEqualTo(0)
    }

    @Test
    fun `reconciliation removes the consent of the accounts it deletes, and of no other`() = runBlocking {
        val gone = "eeeeeeee-0000-0000-0000-000000000005"
        directory.users[alice] = "alice"
        directory.users[bob] = "bob"
        profiles.rows[alice] = FakeUserProfilePort.Row("alice", ProfileSource.JWT, t0)
        profiles.rows[bob] = FakeUserProfilePort.Row("bob", ProfileSource.JWT, t0)
        profiles.rows[gone] = FakeUserProfilePort.Row("gone", ProfileSource.JWT, t0)
        consents.answers[alice] = UsageStatisticsConsent.Accepted(t0)
        consents.answers[gone] = UsageStatisticsConsent.Accepted(t0)

        sync.reconcileOnce()

        assertThat(consents.answers.keys).containsOnly(alice)
    }

    @Test
    fun `a guarded reconciliation keeps the consents`() = runBlocking {
        directory.users[alice] = "alice"
        profiles.rows[alice] = FakeUserProfilePort.Row("alice", ProfileSource.JWT, t0)
        (1..3).forEach {
            val id = "ffffffff-0000-0000-0000-00000000000$it"
            profiles.rows[id] = FakeUserProfilePort.Row("u$it", ProfileSource.JWT, t0)
            consents.answers[id] = UsageStatisticsConsent.Refused(t0)
        }

        sync.reconcileOnce()

        assertThat(consents.answers.size).isEqualTo(3)
    }

    @Test
    fun `a record about a user carries its identifier and neither its name nor an e-mail address`() = runBlocking {
        LogCapture(SyncUserProfilesUseCase::class.java.name).use { capture ->
            // Longer than a user name may be, so the user is skipped and logged.
            val invalidName = "Jean Dupont <jean.dupont@example.org> ".repeat(8)
            directory.users[alice] = invalidName
            directory.users[bob] = "bob"

            sync.reconcile()

            val skipped = capture.record("Profile sync skipped a Keycloak user with invalid identity data")
            assertThat(skipped.fields[LogFields.USER_ID]).isEqualTo(alice)
            val done = capture.record("Profile sync full reconciliation done")
            assertThat(done.fields["seen"]).isEqualTo(2)
            val rendered = capture.records.joinToString { "${it.formattedMessage} ${it.fields} ${it.context}" }
            listOf("Jean", "Dupont", "example.org", "bob").forEach { assertThat(rendered.contains(it)).isEqualTo(false) }
        }
    }
}
