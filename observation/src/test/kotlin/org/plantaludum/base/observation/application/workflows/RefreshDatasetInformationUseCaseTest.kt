package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.DatasetInformationPass
import org.plantaludum.base.observation.application.port.out.DatasetInformationStorePort
import org.plantaludum.base.observation.application.port.out.GbifDatasetReadError
import org.plantaludum.base.observation.application.port.out.GbifDatasetRecord
import org.plantaludum.base.observation.application.port.out.ReadGbifDatasetPort
import org.plantaludum.base.observation.domain.DatasetInformation
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private const val INAT = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"
private const val PLANTNET = "7a3679ef-5582-4aaa-81f0-8c2545cafc81"
private const val INAT_ORG = "28eb1a3f-1c15-4a95-931a-4af90ecb574d"

class RefreshDatasetInformationUseCaseTest {

    private class MovingClock(var now: Instant) : Clock() {
        override fun instant(): Instant = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?): Clock = this
    }

    private class Stored(var information: DatasetInformation, var readAt: Instant? = null, var nextReadAt: Instant? = null)

    private class FakeStore(vararg keys: String) : DatasetInformationStorePort {
        val datasets = keys.associateWith { Stored(DatasetInformation.neverRead(it)) }.toMutableMap()
        var marksChanged = 0
        var failure: WorkflowError? = null
        val events = mutableListOf<String>()

        private fun <T> answer(value: () -> T): Either<WorkflowError, T> = failure?.left() ?: value().right()

        override suspend fun refreshDisplayablePhotoFlags() = answer { events += "marks"; marksChanged }

        override suspend fun findDueForReading(now: Instant, limit: Int) = answer {
            events += "due"
            datasets.entries
                .filter { (_, stored) -> stored.nextReadAt.let { it == null || !it.isAfter(now) } }
                .sortedBy { (_, stored) -> stored.nextReadAt ?: Instant.MIN }
                .map { it.key }
                .take(limit)
        }

        override suspend fun storeCompleteReading(information: DatasetInformation, readAt: Instant, nextReadAt: Instant) = answer {
            datasets.getValue(information.datasetKey).let {
                it.information = information
                it.readAt = readAt
                it.nextReadAt = nextReadAt
            }
        }

        override suspend fun storeReadingWithoutPublisher(information: DatasetInformation, nextReadAt: Instant) = answer {
            datasets.getValue(information.datasetKey).let {
                it.information = DatasetInformation.of(
                    datasetKey = information.datasetKey,
                    title = information.title,
                    doi = information.doi,
                    publisherName = it.information.publisherName,
                    license = information.license,
                    citation = information.citation,
                )
                it.nextReadAt = nextReadAt
            }
        }

        override suspend fun postponeReading(datasetKey: String, nextReadAt: Instant) = answer {
            datasets.getValue(datasetKey).nextReadAt = nextReadAt
        }
    }

    private class FakeGbif : ReadGbifDatasetPort {
        val datasets = mutableMapOf<String, Either<GbifDatasetReadError, GbifDatasetRecord>>()
        val publishers = mutableMapOf<String, Either<GbifDatasetReadError, String?>>()
        val datasetCalls = mutableListOf<String>()
        val publisherCalls = mutableListOf<String>()

        override suspend fun readDataset(datasetKey: String): Either<GbifDatasetReadError, GbifDatasetRecord> {
            datasetCalls += datasetKey
            return datasets[datasetKey] ?: GbifDatasetReadError.NotFound.left()
        }

        override suspend fun readPublisherName(organizationKey: String): Either<GbifDatasetReadError, String?> {
            publisherCalls += organizationKey
            return publishers[organizationKey] ?: GbifDatasetReadError.NotFound.left()
        }
    }

    private val start: Instant = Instant.parse("2026-12-25T10:00:00Z")
    private val clock = MovingClock(start)
    private val gbif = FakeGbif()

    private fun record(title: String, organization: String? = INAT_ORG, doi: String? = "10.15468/ab3s5x") = GbifDatasetRecord(
        title = title,
        doi = doi,
        license = "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
        citation = "Citation of $title",
        publishingOrganizationKey = organization,
    )

    private fun useCase(store: FakeStore, batchSize: Int = 50) =
        RefreshDatasetInformationUseCase(store, gbif, clock, batchSize, refreshPeriod = Duration.ofDays(30), retryDelay = Duration.ofHours(1))

    private fun pass(store: FakeStore, batchSize: Int = 50): DatasetInformationPass =
        runBlocking { (useCase(store, batchSize).runPass() as Either.Right).value }

    @Test
    fun `a pass marks the datasets first, then reads a dataset never read and keeps everything GBIF gives`() {
        val store = FakeStore(INAT).apply { marksChanged = 2 }
        gbif.datasets[INAT] = record("iNaturalist Research-grade Observations").right()
        gbif.publishers[INAT_ORG] = "iNaturalist.org".right()

        val result = pass(store)

        result shouldBe DatasetInformationPass(marksChanged = 2, complete = 1, withoutPublisher = 0, failed = 0)
        store.events shouldContainExactly listOf("marks", "due")
        store.datasets.getValue(INAT).run {
            information shouldBe DatasetInformation.of(
                datasetKey = INAT,
                title = "iNaturalist Research-grade Observations",
                doi = "10.15468/ab3s5x",
                publisherName = "iNaturalist.org",
                license = "http://creativecommons.org/licenses/by-nc/4.0/legalcode",
                citation = "Citation of iNaturalist Research-grade Observations",
            )
            readAt shouldBe start
            nextReadAt shouldBe start + Duration.ofDays(30)
        }
    }

    @Test
    fun `a dataset read completely is left alone for 30 days, then read again with the title GBIF gives then`() {
        val store = FakeStore(INAT)
        gbif.datasets[INAT] = record("Old title").right()
        gbif.publishers[INAT_ORG] = "iNaturalist.org".right()
        pass(store)

        clock.now = start + Duration.ofDays(29)
        gbif.datasets[INAT] = record("New title").right()

        pass(store) shouldBe DatasetInformationPass(0, 0, 0, 0)
        store.datasets.getValue(INAT).information.title shouldBe "Old title"

        clock.now = start + Duration.ofDays(30)

        pass(store).complete shouldBe 1
        store.datasets.getValue(INAT).run {
            information.title shouldBe "New title"
            readAt shouldBe start + Duration.ofDays(30)
            nextReadAt shouldBe start + Duration.ofDays(60)
        }
    }

    @Test
    fun `a failed first reading is tried again one hour later, without a manual action`() {
        val store = FakeStore(INAT)
        gbif.datasets[INAT] = GbifDatasetReadError.Unavailable(503).left()

        pass(store) shouldBe DatasetInformationPass(0, 0, 0, failed = 1)
        store.datasets.getValue(INAT).run {
            information shouldBe DatasetInformation.neverRead(INAT)
            readAt.shouldBeNull()
            nextReadAt shouldBe start + Duration.ofHours(1)
        }

        clock.now = start + Duration.ofMinutes(30)
        gbif.datasets[INAT] = record("iNaturalist Research-grade Observations").right()
        gbif.publishers[INAT_ORG] = "iNaturalist.org".right()

        pass(store) shouldBe DatasetInformationPass(0, 0, 0, 0)

        clock.now = start + Duration.ofHours(1)

        pass(store).complete shouldBe 1
        store.datasets.getValue(INAT).information.title shouldBe "iNaturalist Research-grade Observations"
    }

    @Test
    fun `a failed refresh keeps the title known before and tries again one hour later`() {
        val store = FakeStore(INAT)
        gbif.datasets[INAT] = record("Known title").right()
        gbif.publishers[INAT_ORG] = "iNaturalist.org".right()
        pass(store)

        clock.now = start + Duration.ofDays(30)
        gbif.datasets[INAT] = GbifDatasetReadError.Unreadable.left()

        pass(store).failed shouldBe 1
        store.datasets.getValue(INAT).run {
            information.title shouldBe "Known title"
            information.publisherName shouldBe "iNaturalist.org"
            readAt shouldBe start
            nextReadAt shouldBe start + Duration.ofDays(30) + Duration.ofHours(1)
        }
    }

    @Test
    fun `a dataset read without its publisher keeps its other information and is read again one hour later`() {
        val store = FakeStore(INAT)
        gbif.datasets[INAT] = record("iNaturalist Research-grade Observations").right()
        gbif.publishers[INAT_ORG] = GbifDatasetReadError.Unavailable(500).left()

        pass(store) shouldBe DatasetInformationPass(0, complete = 0, withoutPublisher = 1, failed = 0)
        store.datasets.getValue(INAT).run {
            information.title shouldBe "iNaturalist Research-grade Observations"
            information.doi shouldBe "10.15468/ab3s5x"
            information.publisherName.shouldBeNull()
            readAt.shouldBeNull()
            nextReadAt shouldBe start + Duration.ofHours(1)
        }

        clock.now = start + Duration.ofHours(1)
        gbif.publishers[INAT_ORG] = "iNaturalist.org".right()

        pass(store).complete shouldBe 1
        store.datasets.getValue(INAT).run {
            information.publisherName shouldBe "iNaturalist.org"
            readAt shouldBe start + Duration.ofHours(1)
        }
    }

    @Test
    fun `a dataset without a DOI or without a publishing organization is a complete reading`() {
        val store = FakeStore(INAT)
        gbif.datasets[INAT] = record("Flora", organization = null, doi = null).right()

        pass(store).complete shouldBe 1
        store.datasets.getValue(INAT).run {
            information.title shouldBe "Flora"
            information.doi.shouldBeNull()
            information.publisherName.shouldBeNull()
            nextReadAt shouldBe start + Duration.ofDays(30)
        }
        gbif.publisherCalls shouldContainExactly emptyList()
    }

    @Test
    fun `a publisher shared by several datasets is read once in a pass, a failed reading included`() {
        val store = FakeStore("a", "b", "c")
        listOf("a", "b", "c").forEach { gbif.datasets[it] = record("Title $it").right() }
        gbif.publishers[INAT_ORG] = "iNaturalist.org".right()

        pass(store).complete shouldBe 3
        gbif.publisherCalls shouldContainExactly listOf(INAT_ORG)

        clock.now = start + Duration.ofDays(30)
        gbif.publishers[INAT_ORG] = GbifDatasetReadError.Unavailable().left()

        pass(store).withoutPublisher shouldBe 3
        gbif.publisherCalls shouldContainExactly listOf(INAT_ORG, INAT_ORG)
    }

    @Test
    fun `one dataset that fails does not stop the others, and a pass reads at most its batch`() {
        val store = FakeStore(INAT, PLANTNET, "third")
        gbif.datasets[INAT] = GbifDatasetReadError.Unavailable().left()
        gbif.datasets[PLANTNET] = record("pl@ntNet observations", organization = null).right()
        gbif.datasets["third"] = record("Third", organization = null).right()

        pass(store, batchSize = 2) shouldBe DatasetInformationPass(0, complete = 1, withoutPublisher = 0, failed = 1)
        gbif.datasetCalls shouldContainExactly listOf(INAT, PLANTNET)
        store.datasets.getValue("third").nextReadAt.shouldBeNull()

        pass(store, batchSize = 2).complete shouldBe 1
        store.datasets.getValue("third").information.title shouldBe "Third"
    }

    @Test
    fun `a storage failure ends the pass with an error and GBIF is not called`() {
        val store = FakeStore(INAT).apply { failure = ServerError("database down") }

        val result = runBlocking { useCase(store).runPass() }

        result shouldBe ServerError("database down").left()
        gbif.datasetCalls shouldContainExactly emptyList()
    }
}
