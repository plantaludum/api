package org.plantaludum.base.feedback.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isIn
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNotNull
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
import org.plantaludum.base.feedback.application.port.out.FeedbackLease
import org.plantaludum.base.feedback.domain.pendingFeedback
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.time.Duration
import java.time.Instant

class FeedbackStoreAdapterTest {

    companion object {
        private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }
        private lateinit var jdbc: NamedParameterJdbcTemplate

        @JvmStatic
        @BeforeAll
        fun migrate() {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/feedback/db.changelog-feedback.yaml", ClassLoaderResourceAccessor(), database)
                    .update(Contexts())
            }
            jdbc = NamedParameterJdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        }
    }

    private val adapter by lazy { FeedbackStoreAdapter(jdbc) }
    private val none = emptyMap<String, Any>()

    // In the past, so that a stored feedback is due at once on the clock of the database.
    private val t0 = Instant.parse("2026-01-01T10:00:00Z")

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM feedback", none)
    }

    private fun store(id: String, contactEmail: String? = null, createdAt: Instant = t0) = runBlocking {
        val feedback = pendingFeedback(id = id, contactEmail = contactEmail, createdAt = createdAt)
        assertThat(adapter.insert(feedback)).isEqualTo(Either.Right(Unit))
        feedback
    }

    private fun claim(): FeedbackLease? = runBlocking { adapter.claim() }

    private fun row(id: String): Map<String, Any?> = jdbc.queryForMap("SELECT * FROM feedback WHERE id = :id", mapOf("id" to id))

    private fun secondsUntilNextAttempt(id: String): Long = jdbc.queryForObject(
        "SELECT round(extract(epoch FROM next_attempt_at - clock_timestamp())) FROM feedback WHERE id = :id",
        mapOf("id" to id),
        Long::class.java,
    )!!

    private fun expireLease(id: String) {
        jdbc.update("UPDATE feedback SET lease_until = clock_timestamp() - interval '1 second' WHERE id = :id", mapOf("id" to id))
    }

    private fun makeDue(id: String) {
        jdbc.update("UPDATE feedback SET next_attempt_at = clock_timestamp() WHERE id = :id", mapOf("id" to id))
    }

    @Test
    fun `a stored feedback is claimed whole, and not claimed twice`() {
        val stored = store("f-1", contactEmail = "ada@example.org")

        val lease = claim()

        assertThat(lease?.feedback).isEqualTo(stored)
        assertThat(claim()).isNull()
        assertThat(row("f-1")["status"]).isEqualTo("pending")
    }

    @Test
    fun `feedbacks are claimed in the order they are due`() {
        store("f-late", createdAt = t0.plusSeconds(60))
        store("f-early", createdAt = t0)

        assertThat(claim()?.feedback?.id).isEqualTo("f-early")
        assertThat(claim()?.feedback?.id).isEqualTo("f-late")
    }

    @Test
    fun `an expired lease is claimed again, with a new token`() {
        store("f-1")
        val first = claim()!!
        expireLease("f-1")

        val second = claim()

        assertThat(second?.feedback?.id).isEqualTo("f-1")
        assertThat(second?.token).isNotEqualTo(first.token)
    }

    @Test
    fun `a write with a lost lease changes nothing`() = runBlocking {
        store("f-1")
        val lost = claim()!!
        expireLease("f-1")
        val current = claim()!!

        assertThat(adapter.markForwarded(lost, "PLANT-1", t0)).isFalse()
        assertThat(adapter.retry(lost, null)).isNull()
        assertThat(adapter.reject(lost)).isFalse()

        val row = row("f-1")
        assertThat(row["status"]).isEqualTo("pending")
        assertThat(row["attempts"]).isEqualTo(0)
        assertThat(row["lease_token"]).isEqualTo(current.token)
    }

    @Test
    fun `a write with an expired lease that nobody took changes nothing either`() = runBlocking {
        store("f-1")
        val lease = claim()!!
        expireLease("f-1")

        assertThat(adapter.markForwarded(lease, "PLANT-1", t0)).isFalse()
        assertThat(row("f-1")["status"]).isEqualTo("pending")
    }

    @Test
    fun `a forwarded row keeps only its type, its dates and the issue identifier`() = runBlocking {
        store("f-1", contactEmail = "ada@example.org")
        val forwardedAt = Instant.parse("2026-01-01T10:00:05Z")

        assertThat(adapter.markForwarded(claim()!!, "PLANT-120", forwardedAt)).isTrue()

        val row = row("f-1")
        assertThat(row.filterValues { it != null }.keys).isEqualTo(
            setOf("id", "type", "status", "created_at", "forwarded_at", "tracker_issue_id", "attempts", "next_attempt_at"),
        )
        assertThat(row["type"]).isEqualTo("bug")
        assertThat(row["status"]).isEqualTo("forwarded")
        assertThat(row["tracker_issue_id"]).isEqualTo("PLANT-120")
        assertThat((row["created_at"] as java.sql.Timestamp).toInstant()).isEqualTo(t0)
        assertThat((row["forwarded_at"] as java.sql.Timestamp).toInstant()).isEqualTo(forwardedAt)
        assertThat(claim()).isNull()
    }

    @Test
    fun `the delay grows from 30 seconds up to one hour`() = runBlocking {
        store("f-1")
        val delays = (1..9).map { attempt ->
            assertThat(adapter.retry(claim()!!, null)).isEqualTo(attempt)
            assertThat(claim()).isNull()
            secondsUntilNextAttempt("f-1").also { makeDue("f-1") }
        }

        assertThat(delays).isEqualTo(listOf(30L, 60L, 120L, 240L, 480L, 960L, 1920L, 3600L, 3600L))
        assertThat(row("f-1")["lease_token"]).isNull()
    }

    @Test
    fun `a longer asked delay wins, a shorter one does not`() = runBlocking {
        store("f-long")
        adapter.retry(claim()!!, Duration.ofMinutes(10))
        assertThat(secondsUntilNextAttempt("f-long")).isEqualTo(600L)

        store("f-short")
        adapter.retry(claim()!!, Duration.ofSeconds(5))
        assertThat(secondsUntilNextAttempt("f-short")).isIn(29L, 30L)
    }

    @Test
    fun `a rejected row is kept whole and never claimed`() = runBlocking {
        store("f-1", contactEmail = "ada@example.org")

        assertThat(adapter.reject(claim()!!)).isTrue()

        val row = row("f-1")
        assertThat(row["status"]).isEqualTo("rejected")
        assertThat(row["message"]).isEqualTo("The search field loses its text.")
        assertThat(row["contact_email"]).isEqualTo("ada@example.org")
        assertThat(row["device_model"]).isNotNull()
        assertThat(row["lease_token"]).isNull()
        makeDue("f-1")
        assertThat(claim()).isNull()
    }
}
