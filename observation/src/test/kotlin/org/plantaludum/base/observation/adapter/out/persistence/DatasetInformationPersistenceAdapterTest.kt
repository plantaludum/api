package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.domain.DatasetInformation
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.common.application.pagination.PageQuery
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant

@Testcontainers
class DatasetInformationPersistenceAdapterTest {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine")

        @JvmStatic
        @BeforeAll
        fun runMigrations() {
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
                Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database)
                    .update(Contexts())
            }
        }
    }

    private val jdbcClient by lazy { JdbcClient.create(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)) }
    private val adapter by lazy { DatasetInformationPersistenceAdapter(jdbcClient) }
    private val now: Instant = Instant.parse("2026-12-25T10:00:00Z")
    private var nextGbifId = 1L

    @BeforeEach
    fun emptyTables() {
        jdbcClient.sql("TRUNCATE observation, observation_media, gbif_observation_dataset CASCADE").update()
    }

    private fun <T> Either<*, T>.value(): T = (this as Either.Right).value

    private fun addDataset(key: String) = addDatasetKey(jdbcClient, key)

    private fun addObservation(datasetKey: String): Long =
        jdbcClient.sql(
            """
            INSERT INTO observation (taxon_id, gbif_id, event_date, dataset_id)
            VALUES ('TAXON', :gbif, '2024-05-01', (SELECT id FROM gbif_observation_dataset WHERE dataset_key = :key))
            RETURNING id
            """.trimIndent(),
        ).param("gbif", nextGbifId++).param("key", datasetKey).query(Long::class.java).single()

    private fun addMedia(observationId: Long, license: String, type: String = "STILL_IMAGE"): Long =
        jdbcClient.sql(
            "INSERT INTO observation_media (observation_id, type, url, license_type) VALUES (:observation, :type, :url, :license) RETURNING id",
        ).param("observation", observationId).param("type", type).param("license", license)
            .param("url", "https://example.org/$observationId-${nextGbifId++}.jpg").query(Long::class.java).single()

    private fun flagged(): List<String> =
        jdbcClient.sql("SELECT dataset_key FROM gbif_observation_dataset WHERE has_displayable_photo ORDER BY dataset_key")
            .query { rs, _ -> rs.getString("dataset_key") }.list()

    private class Row(
        val title: String?,
        val doi: String?,
        val publisher: String?,
        val license: String?,
        val citation: String?,
        val readAt: Instant?,
        val nextReadAt: Instant?,
    )

    private fun row(key: String): Row =
        jdbcClient.sql("SELECT * FROM gbif_observation_dataset WHERE dataset_key = :key").param("key", key)
            .query { rs, _ ->
                Row(
                    rs.getString("title"), rs.getString("doi"), rs.getString("publisher_name"), rs.getString("license"),
                    rs.getString("citation"), rs.getTimestamp("metadata_read_at")?.toInstant(),
                    rs.getTimestamp("metadata_next_read_at")?.toInstant(),
                )
            }.single()

    private fun inaturalist(key: String, title: String = "iNaturalist Research-grade Observations") = DatasetInformation.of(
        datasetKey = key,
        title = title,
        doi = "10.15468/ab3s5x",
        publisherName = "iNaturalist.org",
        license = "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
        citation = "iNaturalist contributors (2026). Accessed via GBIF.org on 2026-12-25.",
    )

    @Test
    fun `a new dataset is due for a reading at once, and no longer once a complete reading is stored`(): Unit = runBlocking {
        addDataset("new")

        adapter.findDueForReading(now, 10).value() shouldContainExactly listOf("new")
        row("new").run { listOf(title, doi, publisher, license, citation, readAt, nextReadAt).forEach { it.shouldBeNull() } }

        adapter.storeCompleteReading(inaturalist("new"), readAt = now, nextReadAt = now + Duration.ofDays(30)).value()

        row("new").run {
            title shouldBe "iNaturalist Research-grade Observations"
            doi shouldBe "10.15468/ab3s5x"
            publisher shouldBe "iNaturalist.org"
            license shouldBe "http://creativecommons.org/licenses/by-nc/4.0/legalcode"
            citation shouldBe "iNaturalist contributors (2026). Accessed via GBIF.org on 2026-12-25."
            readAt shouldBe now
            nextReadAt shouldBe now + Duration.ofDays(30)
        }
        adapter.findDueForReading(now + Duration.ofDays(29), 10).value().shouldBeEmpty()
        adapter.findDueForReading(now + Duration.ofDays(30), 10).value() shouldContainExactly listOf("new")
    }

    @Test
    fun `the datasets never read come first, then the longest overdue, within the limit`(): Unit = runBlocking {
        listOf("recent", "overdue", "never", "later").forEach(::addDataset)
        adapter.postponeReading("recent", now - Duration.ofMinutes(1)).value()
        adapter.postponeReading("overdue", now - Duration.ofDays(2)).value()
        adapter.postponeReading("later", now + Duration.ofMinutes(1)).value()

        adapter.findDueForReading(now, 10).value() shouldContainExactly listOf("never", "overdue", "recent")
        adapter.findDueForReading(now, 2).value() shouldContainExactly listOf("never", "overdue")
    }

    @Test
    fun `a failed reading keeps the known values and only moves the next reading`(): Unit = runBlocking {
        addDataset("known")
        adapter.storeCompleteReading(inaturalist("known"), readAt = now, nextReadAt = now + Duration.ofDays(30)).value()
        val later = now + Duration.ofDays(31)

        adapter.postponeReading("known", later + Duration.ofHours(1)).value()

        row("known").run {
            title shouldBe "iNaturalist Research-grade Observations"
            publisher shouldBe "iNaturalist.org"
            doi shouldBe "10.15468/ab3s5x"
            readAt shouldBe now
            nextReadAt shouldBe later + Duration.ofHours(1)
        }
    }

    @Test
    fun `a reading without its publisher replaces the dataset fields and keeps the publisher name and the last complete reading`(): Unit =
        runBlocking {
            addDataset("known")
            adapter.storeCompleteReading(inaturalist("known"), readAt = now, nextReadAt = now + Duration.ofDays(30)).value()
            val later = now + Duration.ofDays(31)

            adapter.storeReadingWithoutPublisher(
                DatasetInformation.of(datasetKey = "known", title = "Renamed", license = "http://creativecommons.org/licenses/by/4.0/legalcode"),
                nextReadAt = later + Duration.ofHours(1),
            ).value()

            row("known").run {
                title shouldBe "Renamed"
                doi.shouldBeNull()
                citation.shouldBeNull()
                license shouldBe "http://creativecommons.org/licenses/by/4.0/legalcode"
                publisher shouldBe "iNaturalist.org"
                readAt shouldBe now
                nextReadAt shouldBe later + Duration.ofHours(1)
            }
        }

    @Test
    fun `a complete reading replaces what was kept, a field that GBIF no longer gives included`(): Unit = runBlocking {
        addDataset("known")
        adapter.storeCompleteReading(inaturalist("known"), readAt = now, nextReadAt = now + Duration.ofDays(30)).value()

        adapter.storeCompleteReading(
            DatasetInformation.of(datasetKey = "known", title = "New title", publisherName = "New publisher"),
            readAt = now + Duration.ofDays(30),
            nextReadAt = now + Duration.ofDays(60),
        ).value()

        row("known").run {
            title shouldBe "New title"
            publisher shouldBe "New publisher"
            listOf(doi, license, citation).forEach { it.shouldBeNull() }
            readAt shouldBe now + Duration.ofDays(30)
        }
    }

    @Test
    fun `a dataset is marked when it gains a displayable photo and unmarked when it loses its last one`(): Unit = runBlocking {
        listOf("gains", "refused", "video", "empty").forEach(::addDataset)
        val gains = addObservation("gains")
        addMedia(addObservation("refused"), "ALL_RIGHTS_RESERVED")
        addMedia(addObservation("refused"), "NO_DERIVATIVES")
        addMedia(addObservation("refused"), "UNKNOWN")
        addMedia(addObservation("video"), "CC_BY", type = "MOVING_IMAGE")

        adapter.refreshDisplayablePhotoFlags().value() shouldBe 0
        flagged().shouldBeEmpty()

        addMedia(gains, "UNKNOWN")
        val displayable = addMedia(gains, "CC_BY_NC")

        adapter.refreshDisplayablePhotoFlags().value() shouldBe 1
        flagged() shouldContainExactly listOf("gains")
        adapter.refreshDisplayablePhotoFlags().value() shouldBe 0

        jdbcClient.sql("UPDATE observation_media SET license_type = 'ALL_RIGHTS_RESERVED' WHERE id = :id").param("id", displayable).update()

        adapter.refreshDisplayablePhotoFlags().value() shouldBe 1
        flagged().shouldBeEmpty()
    }

    @Test
    fun `the mark does not change the reading dates`(): Unit = runBlocking {
        addDataset("gains")
        adapter.postponeReading("gains", now).value()
        addMedia(addObservation("gains"), "CC0")

        adapter.refreshDisplayablePhotoFlags().value()

        row("gains").nextReadAt shouldBe now
    }

    // ---- photo sources ----

    private fun markDisplayable(vararg keys: String) = keys.forEach { key ->
        jdbcClient.sql("UPDATE gbif_observation_dataset SET has_displayable_photo = true WHERE dataset_key = :key").param("key", key).update()
    }

    private fun titled(key: String, title: String) = runBlocking {
        addDataset(key)
        adapter.storeCompleteReading(inaturalist(key, title), readAt = now, nextReadAt = now + Duration.ofDays(30)).value()
    }

    @Test
    fun `the sources are ordered by title without regard to case, then by key, the sources without a title last`(): Unit = runBlocking {
        titled("k-plantnet", "pl@ntNet observations")
        titled("k-inat", "iNaturalist Research-grade Observations")
        titled("k-same-b", "Flora")
        titled("k-same-a", "flora")
        addDataset("k-untitled-b")
        addDataset("k-untitled-a")
        markDisplayable("k-plantnet", "k-inat", "k-same-a", "k-same-b", "k-untitled-a", "k-untitled-b")

        val page = adapter.findPhotoSources(PageQuery()).value()

        page.items.map { it.datasetKey } shouldContainExactly
            listOf("k-same-a", "k-same-b", "k-inat", "k-plantnet", "k-untitled-a", "k-untitled-b")
        page.totalElements shouldBe 6
    }

    @Test
    fun `a dataset without a displayable photo is not a source`(): Unit = runBlocking {
        titled("shown", "Shown")
        titled("hidden", "Hidden")
        markDisplayable("shown")

        val page = adapter.findPhotoSources(PageQuery()).value()

        page.items.map { it.datasetKey } shouldContainExactly listOf("shown")
        page.totalElements shouldBe 1
    }

    @Test
    fun `a source keeps its information, and a dataset never read is a source with its key only`(): Unit = runBlocking {
        titled("read", "iNaturalist Research-grade Observations")
        addDataset("never-read")
        markDisplayable("read", "never-read")

        val (read, neverRead) = adapter.findPhotoSources(PageQuery()).value().items

        read shouldBe inaturalist("read")
        read.licenseType shouldBe LicenseType.CC_BY_NC
        read.sourceUrl shouldBe "https://doi.org/10.15468/ab3s5x"
        neverRead shouldBe DatasetInformation.neverRead("never-read")
        neverRead.sourceUrl shouldBe "https://www.gbif.org/dataset/never-read"
    }

    @Test
    fun `no source gives an empty page and a total of 0`(): Unit = runBlocking {
        addDataset("hidden")

        val page = adapter.findPhotoSources(PageQuery()).value()

        page.items.shouldBeEmpty()
        page.totalElements shouldBe 0
        page.totalPages shouldBe 0
    }

    @Test
    fun `the pages follow the order, and a page after the last one is empty with the real total`(): Unit = runBlocking {
        ('a'..'e').forEach { titled("k-$it", "Title $it") }
        markDisplayable(*('a'..'e').map { "k-$it" }.toTypedArray())

        val second = adapter.findPhotoSources(PageQuery(page = 1, size = 2)).value()
        val last = adapter.findPhotoSources(PageQuery(page = 2, size = 2)).value()
        val after = adapter.findPhotoSources(PageQuery(page = 3, size = 2)).value()

        second.items.map { it.datasetKey } shouldContainExactly listOf("k-c", "k-d")
        last.items.map { it.datasetKey } shouldContainExactly listOf("k-e")
        after.items.shouldBeEmpty()
        after.totalElements shouldBe 5
        after.totalPages shouldBe 3
        after.page shouldBe 3
    }
}
