package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isLessThanOrEqualTo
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
import org.plantaludum.base.user.application.port.out.MatchedUserIds
import org.plantaludum.base.user.application.workflows.FakeKeycloakDirectory
import org.plantaludum.base.user.application.workflows.SyncUserProfilesUseCase
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.base.user.domain.Username
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.time.Duration
import java.time.Instant

class UserProfilePersistenceAdapterArrowContractTest {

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

    private val adapter by lazy { UserProfilePersistenceAdapter(jdbc) }
    private val syncState by lazy { ProfileSyncStateAdapter(jdbc) }
    private val t0 = Instant.parse("2026-12-07T10:00:00Z")

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM user_profile", emptyMap<String, Any>())
        jdbc.update("UPDATE user_profile_sync_state SET events_cursor = NULL, last_full_scan_at = NULL", emptyMap<String, Any>())
    }

    private fun profile(id: String, username: String) =
        (either { UserProfile(UserId.of(id), Username.of(username)) } as Either.Right).value

    private fun id(n: Int) = "00000000-0000-0000-0000-%012d".format(n)

    private fun upsert(n: Int, username: String, asOf: Instant = t0, source: ProfileSource = ProfileSource.JWT) =
        runBlocking { (adapter.upsert(profile(id(n), username), source, asOf) as Either.Right).value }

    private fun search(term: String, limit: Int = 500): MatchedUserIds =
        runBlocking { (adapter.findIdsByName(term, limit) as Either.Right).value }

    @Test
    fun `the conditional upsert writes new and changed values only, never an older one`() {
        assertThat(upsert(1, "instelce")).isTrue()
        assertThat(upsert(1, "instelce", t0.plusSeconds(60))).isFalse() // unchanged: no write
        assertThat(upsert(1, "renamed", t0.plusSeconds(120))).isTrue()
        assertThat(upsert(1, "stale", t0.plusSeconds(30))).isFalse() // older token: guarded
        val names = runBlocking { (adapter.findUsernames(setOf(id(1))) as Either.Right).value }
        assertThat(names).isEqualTo(mapOf(id(1) to "renamed"))
    }

    private fun recorded(n: Int) = runBlocking { (adapter.findRecorded(id(n)) as Either.Right).value }

    @Test
    fun `a row gets its registration date even when its username is unchanged or fresher`() {
        val registeredAt = Instant.parse("2026-03-14T09:30:00Z")
        upsert(1, "instelce", t0)
        assertThat(recorded(1)?.registeredAt).isNull()

        val sameName = runBlocking {
            (adapter.upsert(profile(id(1), "instelce"), ProfileSource.KEYCLOAK, t0.plusSeconds(60), registeredAt) as Either.Right).value
        }
        assertThat(sameName).isTrue()
        assertThat(recorded(1)?.registeredAt).isEqualTo(registeredAt)
        assertThat(recorded(1)?.memberSince).isEqualTo(registeredAt)

        val again = runBlocking {
            (adapter.upsert(profile(id(1), "instelce"), ProfileSource.KEYCLOAK, t0.plusSeconds(120), registeredAt) as Either.Right).value
        }
        assertThat(again).isFalse()

        upsert(2, "newer", t0.plusSeconds(600))
        val olderRead = runBlocking {
            (adapter.upsert(profile(id(2), "older"), ProfileSource.KEYCLOAK, t0, registeredAt) as Either.Right).value
        }
        assertThat(olderRead).isTrue()
        assertThat(recorded(2)?.username).isEqualTo("newer")
        assertThat(recorded(2)?.registeredAt).isEqualTo(registeredAt)
    }

    @Test
    fun `a rename keeps the registration date, and a write without a date never erases it`() {
        val registeredAt = Instant.parse("2026-03-14T09:30:00Z")
        runBlocking { adapter.upsert(profile(id(1), "instelce"), ProfileSource.KEYCLOAK, t0, registeredAt) }
        assertThat(recorded(1)?.registeredAt).isEqualTo(registeredAt)

        assertThat(upsert(1, "renamed", t0.plusSeconds(60))).isTrue()

        assertThat(recorded(1)?.username).isEqualTo("renamed")
        assertThat(recorded(1)?.registeredAt).isEqualTo(registeredAt)
    }

    @Test
    fun `a row never read from Keycloak is a member since it was first recorded`() {
        upsert(1, "instelce")
        val row = recorded(1)!!
        assertThat(row.registeredAt).isNull()
        assertThat(row.memberSince).isEqualTo(row.firstRecordedAt)
        assertThat(recorded(9)).isNull()
    }

    @Test
    fun `separators accents and case are tokenized like the query`() {
        upsert(1, "jane.doe"); upsert(2, "marc_dupont"); upsert(3, "lea-fleurs"); upsert(4, "Élodie"); upsert(5, "instelce")
        listOf("jane", "doe", "jane doe", "jane.doe", "JANE", "ja").forEach { assertThat(search(it).ids, it).containsExactly(id(1)) }
        listOf("marc", "dupont", "marc_dupont").forEach { assertThat(search(it).ids, it).containsExactly(id(2)) }
        listOf("lea", "fleurs", "léa fleurs").forEach { assertThat(search(it).ids, it).containsExactly(id(3)) }
        listOf("elodie", "ELODIE", "élo").forEach { assertThat(search(it).ids, it).containsExactly(id(4)) }
        assertThat(search("instel").ids).containsExactly(id(5))
    }

    @Test
    fun `every word must match within the username`() {
        upsert(1, "jane.doe"); upsert(2, "jane.smith")
        assertThat(search("jane doe").ids).containsExactly(id(1))
        assertThat(search("jane").ids).containsExactly(id(1), id(2))
    }

    @Test
    fun `wildcards punctuation and blank terms match nobody`() {
        upsert(1, "instelce")
        listOf("%", "_", "!", "   ", "&|").forEach { assertThat(search(it).ids, it).isEmpty() }
    }

    @Test
    fun `results are ordered by username then id and capped with a truncation flag`() {
        upsert(3, "camille"); upsert(1, "camille"); upsert(2, "cam")
        val all = search("cam")
        assertThat(all.ids).containsExactly(id(2), id(1), id(3))
        assertThat(all.truncated).isFalse()
        val capped = search("cam", limit = 2)
        assertThat(capped.ids).containsExactly(id(2), id(1))
        assertThat(capped.truncated).isTrue()
    }

    @Test
    fun `usernames are looked up in one batch, unknown ids are absent`() {
        upsert(1, "a1"); upsert(2, "b2")
        val names = runBlocking { (adapter.findUsernames(setOf(id(1), id(2), id(9))) as Either.Right).value }
        assertThat(names).isEqualTo(mapOf(id(1) to "a1", id(2) to "b2"))
    }

    @Test
    fun `seed rows survive deletion and are excluded from the non-seed ids`() {
        upsert(1, "seeded", Instant.EPOCH, ProfileSource.SEED); upsert(2, "real")
        runBlocking {
            assertThat((adapter.deleteUnlessSeed(id(1)) as Either.Right).value).isFalse()
            assertThat((adapter.findNonSeedIds() as Either.Right).value).isEqualTo(setOf(id(2)))
            assertThat((adapter.deleteUnlessSeed(id(2)) as Either.Right).value).isTrue()
        }
    }

    @Test
    fun `the events cursor only moves forward`() = runBlocking {
        syncState.advanceEventsCursor(t0.plusSeconds(100))
        syncState.advanceEventsCursor(t0)
        assertThat((syncState.read() as Either.Right).value.eventsCursor).isEqualTo(t0.plusSeconds(100))
        syncState.markFullScan(t0)
        assertThat((syncState.read() as Either.Right).value.lastFullScanAt).isEqualTo(t0)
    }

    @Test
    fun `a third-party rename reaches the mirror within one poll interval`() = runBlocking {
        val interval = Duration.ofSeconds(15)
        val keycloak = FakeKeycloakDirectory()
        val sync = SyncUserProfilesUseCase(keycloak, adapter, UsageStatisticsConsentPersistenceAdapter(jdbc), syncState, eventsOverlap = Duration.ofMinutes(2))
        upsert(1, "before")
        keycloak.users[id(1)] = "before"
        sync.catchUpOnce() // first poll sets the cursor

        val renamedAt = Instant.now()
        keycloak.rename(id(1), "after", renamedAt)
        sync.catchUpOnce() // the next scheduled poll

        val names = (adapter.findUsernames(setOf(id(1))) as Either.Right).value
        assertThat(names[id(1)]).isEqualTo("after")
        assertThat(Duration.between(renamedAt, Instant.now())).isLessThanOrEqualTo(interval)
        val source = jdbc.queryForObject("SELECT source FROM user_profile WHERE id = :id", mapOf("id" to id(1)), String::class.java)
        assertThat(source).isEqualTo("KEYCLOAK")
    }
}
