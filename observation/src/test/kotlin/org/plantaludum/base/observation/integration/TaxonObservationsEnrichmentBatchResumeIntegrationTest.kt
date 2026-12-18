package org.plantaludum.base.observation.integration

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.adapter.out.persistence.TaxonObservationsEnrichmentBatchStoreAdapter
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.workflows.FakeTaxonResolutionPort
import org.plantaludum.base.observation.application.workflows.PrepareTaxonObservationsEnrichmentDownloadUseCase
import org.plantaludum.base.observation.application.workflows.ProcessTaxonObservationsEnrichmentDownloadUseCase
import org.plantaludum.base.observation.application.workflows.QUIZ_FILTER
import org.plantaludum.base.observation.application.workflows.ScriptedGbif
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.support.JdbcTransactionManager
import org.testcontainers.containers.PostgreSQLContainer
import java.time.Clock
import java.util.UUID

/** A GBIF outage longer than the suspension threshold, on the real batch store and a scripted GBIF. */
class TaxonObservationsEnrichmentBatchResumeIntegrationTest {
    private val postgres = PostgreSQLContainer("postgres:17-alpine").apply { start() }
    private val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password).also { source ->
        source.connection.use {
            val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(it))
            Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database).update(Contexts())
        }
    }
    private val jdbc = JdbcTemplate(dataSource)

    /** A new store and use case each time, as after a restart: the backoff only survives if it is in the database. */
    private fun pass(gbif: ScriptedGbif): Boolean {
        val store = TaxonObservationsEnrichmentBatchStoreAdapter(JdbcClient.create(dataSource), JdbcTransactionManager(dataSource), 100, 1_000, 3_000_000, "slot")
        val prepare = PrepareTaxonObservationsEnrichmentDownloadUseCase(store, gbif, QUIZ_FILTER, FakeTaxonResolutionPort(), 3_000_000)
        return runBlocking { ProcessTaxonObservationsEnrichmentDownloadUseCase(store, prepare, gbif, QUIZ_FILTER, Clock.systemUTC(), 3_000_000).processNext() }
    }

    private fun row() = jdbc.queryForObject("SELECT state || ':' || attempts || ':' || coalesce(error,'-') FROM gbif_batch", String::class.java)
    private fun waitMinutes() = jdbc.queryForObject(
        "SELECT round(extract(epoch FROM next_action_at - clock_timestamp()) / 60) FROM gbif_batch", Long::class.java,
    )

    private fun makeDue() {
        jdbc.update("UPDATE gbif_batch SET next_action_at = clock_timestamp()")
    }

    @Test
    fun `an outage costs one read per due time and ends without any new request to create`() {
        jdbc.update(
            "INSERT INTO gbif_batch(id,species_ids,filter_sha256,observation_threshold,observation_target,account_slot,state,download_key) " +
                "VALUES (?,ARRAY['SP'],repeat('a',64),100,1000,'slot','POLLING','KEY')",
            UUID.randomUUID(),
        )
        val gbif = ScriptedGbif().apply { pollResult = Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE, 503)) }
        val waits = (1..10).map {
            makeDue()
            assertThat(pass(gbif)).isEqualTo(true)
            repeat(3) { assertThat(pass(gbif)).isEqualTo(false) }
            waitMinutes()
        }
        assertThat(waits).isEqualTo(listOf<Long>(1, 2, 4, 8, 15, 30, 60, 60, 60, 60))
        assertThat(row()).isEqualTo("SUSPENDED:10:POLL_UNAVAILABLE")
        assertThat(gbif.pollKeys).isEqualTo(List(10) { "KEY" })

        gbif.pollResult = Either.Right(GbifDownloadStatus("KEY", "SUCCEEDED", 10, 100, "https://api.gbif.org/k.zip", "10.15468/x"))
        makeDue()
        assertThat(pass(gbif)).isEqualTo(true)
        assertThat(row()).isEqualTo("READY_TO_SAVE:0:-")
        assertThat(gbif.pollKeys).isEqualTo(List(11) { "KEY" })
        assertThat(gbif.submits).isEqualTo(0)
    }
}
