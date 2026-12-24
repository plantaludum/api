package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.workflows.FakeKeycloakDirectory
import org.plantaludum.base.user.application.workflows.SyncUserProfilesUseCase
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UsageStatisticsConsent
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.base.user.domain.Username
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.time.Duration
import java.time.Instant

class UsageStatisticsConsentPersistenceAdapterTest {

    companion object {
        private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
        private lateinit var jdbc: NamedParameterJdbcTemplate

        @JvmStatic
        @BeforeAll
        fun migrate() {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/user/db.changelog-user.yaml", ClassLoaderResourceAccessor(), database).update(Contexts())
            }
            jdbc = NamedParameterJdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        }
    }

    private val adapter by lazy { UsageStatisticsConsentPersistenceAdapter(jdbc) }
    private val t0 = Instant.parse("2026-12-23T10:00:00Z")
    private val alice = "aaaaaaaa-0000-0000-0000-000000000001"
    private val bob = "bbbbbbbb-0000-0000-0000-000000000002"

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM usage_statistics_consent", emptyMap<String, Any>())
        jdbc.update("DELETE FROM user_profile", emptyMap<String, Any>())
        jdbc.update("UPDATE user_profile_sync_state SET events_cursor = NULL, last_full_scan_at = NULL", emptyMap<String, Any>())
    }

    private fun userId(value: String) = (either { UserId.of(value) } as Either.Right).value

    private fun find(id: String): UsageStatisticsConsent =
        runBlocking { (adapter.find(userId(id)) as Either.Right).value }

    private fun record(id: String, accepted: Boolean, at: Instant): UsageStatisticsConsent.Answered =
        runBlocking { (adapter.record(userId(id), accepted, at) as Either.Right).value }

    private fun delete(id: String): Boolean = runBlocking { (adapter.delete(id) as Either.Right).value }

    private fun rows(): Int =
        jdbc.queryForObject("SELECT count(*) FROM usage_statistics_consent", emptyMap<String, Any>(), Int::class.java)!!

    @Test
    fun `no row reads as not answered`() {
        assertThat(find(alice)).isEqualTo(UsageStatisticsConsent.NotAnswered)
    }

    @Test
    fun `a recorded answer is read back equal to what the write returned`() {
        // Nanoseconds that PostgreSQL does not keep: the write must answer what a read answers.
        val at = t0.plusNanos(123_456_789)

        val stored = record(alice, accepted = true, at = at)

        assertThat(stored).isEqualTo(UsageStatisticsConsent.Accepted(t0.plusNanos(123_457_000)))
        assertThat(find(alice)).isEqualTo(stored)
    }

    @Test
    fun `an upsert replaces the row and moves the time`() {
        record(alice, accepted = true, at = t0)

        val changed = record(alice, accepted = false, at = t0.plusSeconds(60))
        assertThat(changed).isEqualTo(UsageStatisticsConsent.Refused(t0.plusSeconds(60)))
        assertThat(find(alice)).isEqualTo(changed)

        val same = record(alice, accepted = false, at = t0.plusSeconds(120))
        assertThat(same).isEqualTo(UsageStatisticsConsent.Refused(t0.plusSeconds(120)))
        assertThat(rows()).isEqualTo(1)
    }

    @Test
    fun `the answer of an account does not reach another account`() {
        record(alice, accepted = true, at = t0)

        assertThat(find(bob)).isEqualTo(UsageStatisticsConsent.NotAnswered)
    }

    @Test
    fun `a delete removes the row of that account only, and tells whether one was removed`() {
        record(alice, accepted = true, at = t0)
        record(bob, accepted = false, at = t0)

        assertThat(delete(alice)).isTrue()
        assertThat(delete(alice)).isFalse()

        assertThat(find(alice)).isEqualTo(UsageStatisticsConsent.NotAnswered)
        assertThat(find(bob)).isEqualTo(UsageStatisticsConsent.Refused(t0))
    }

    @Test
    fun `an answer is stored for an account without a profile row`() {
        val profiles = jdbc.queryForObject("SELECT count(*) FROM user_profile", emptyMap<String, Any>(), Int::class.java)
        assertThat(profiles).isEqualTo(0)

        assertThat(record(alice, accepted = true, at = t0)).isEqualTo(UsageStatisticsConsent.Accepted(t0))
    }

    @Test
    fun `after the deletion of the account in the directory and a check, no answer remains`() = runBlocking {
        val profiles = UserProfilePersistenceAdapter(jdbc)
        val keycloak = FakeKeycloakDirectory()
        val sync = SyncUserProfilesUseCase(
            keycloak, profiles, adapter, ProfileSyncStateAdapter(jdbc), eventsOverlap = Duration.ofMinutes(2),
        )
        listOf(alice to "alice", bob to "bob").forEach { (id, name) ->
            keycloak.users[id] = name
            val profile = (either { UserProfile(userId(id), Username.of(name)) } as Either.Right).value
            profiles.upsert(profile, ProfileSource.KEYCLOAK, t0)
        }
        record(alice, accepted = true, at = t0)
        record(bob, accepted = true, at = t0)
        sync.catchUpOnce() // the first check sets the cursor

        keycloak.delete(alice, Instant.now())
        sync.catchUpOnce()

        assertThat(find(alice)).isEqualTo(UsageStatisticsConsent.NotAnswered)
        assertThat((profiles.findUsernames(setOf(alice)) as Either.Right).value[alice]).isNull()
        assertThat(find(bob)).isEqualTo(UsageStatisticsConsent.Accepted(t0))
    }
}
