package org.plantaludum.base.observation.application.workflows

import org.plantaludum.common.logging.LogCapture
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.context
import org.plantaludum.common.logging.fields
import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.ConfirmedColSubspecies
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.FastFillLease
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentFastFillStorePort
import org.plantaludum.base.observation.application.port.out.RawOccurrencePage
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

class FillTaxonObservationsEnrichmentUseCaseTest {
    private class Store(var lease: FastFillLease?, var search: Boolean = true) : TaxonObservationsEnrichmentFastFillStorePort {
        var applied: RawOccurrencePage? = null
        var failedWith: Duration? = null
        var failed = false
        var applyFails = false
        override suspend fun claim() = lease.also { lease = null }
        override suspend fun renew(lease: FastFillLease) = true
        override suspend fun needsSearch(lease: FastFillLease) = search
        override suspend fun apply(lease: FastFillLease, page: RawOccurrencePage) {
            check(!applyFails) { "write refused" }
            applied = page
        }
        override suspend fun fail(lease: FastFillLease, retryAfter: Duration?) { failed = true; failedWith = retryAfter }
        override suspend fun release(lease: FastFillLease) = Unit
    }

    private class Gbif(val answer: Either<DownloadFailure, RawOccurrencePage>) : GbifOccurrenceClientPort {
        val requests = mutableListOf<Triple<String, Int, Int>>()
        override suspend fun fetchObservations(taxonId: String, limit: Int, offset: Int): Either<WorkflowError, List<Observation>> =
            error("the rapid lane never uses the historic list")
        override suspend fun fetchEnrichmentPage(taxonId: String, limit: Int, offset: Int): Either<DownloadFailure, RawOccurrencePage> {
            requests += Triple(taxonId, limit, offset)
            return answer
        }
    }

    private fun lease(offset: Int = 0) = FastFillLease("SP", UUID.randomUUID(), offset, 0)
    private fun observation(gbifId: Long, species: String) = either<ValidationErrors, Observation> {
        CachedObservation.of(
            0, species, GbifReference.of(gbifId, "50c9509d-22c7-4a22-a47d-8c48425ef4a7"), LocalDate.of(2025, 1, 1), Location(),
            listOf(MediaItem.of(0, species, MediaType.STILL_IMAGE, "https://example.test/$gbifId.jpg", License(LicenseType.CC_BY))),
        )
    }.getOrNull()!!

    private fun fill(store: Store, gbif: Gbif, taxa: FakeTaxonResolutionPort = FakeTaxonResolutionPort(mapOf("SP" to "SP", "OTHER" to "OTHER"))) =
        runBlocking { FillTaxonObservationsEnrichmentUseCase(store, gbif, taxa).processNext() }

    @Test
    fun `a species already at twenty media costs no request`() {
        val gbif = Gbif(Either.Right(RawOccurrencePage(emptyList(), 0, true)))
        fill(Store(lease(), search = false), gbif)
        assertThat(gbif.requests.size).isEqualTo(0)
    }

    @Test
    fun `the raw offset is resumed and the page size never crosses the 100000 ceiling`() {
        val gbif = Gbif(Either.Right(RawOccurrencePage(emptyList(), 0, false)))
        fill(Store(lease(offset = 300)), gbif)
        fill(Store(lease(offset = 99_950)), gbif)
        assertThat(gbif.requests).isEqualTo(listOf(Triple("SP", 100, 300), Triple("SP", 50, 99_950)))
    }

    @Test
    fun `a rate limit ends the attempt with its Retry-After and is not retried`() {
        val gbif = Gbif(Either.Left(DownloadFailure(DownloadProblem.QUOTA, 429, Duration.ofSeconds(90))))
        val store = Store(lease())
        fill(store, gbif)
        assertThat(gbif.requests.size).isEqualTo(1)
        assertThat(store.failedWith).isEqualTo(Duration.ofSeconds(90))
        assertThat(store.applied).isNull()
    }

    @Test
    fun `only observations resolved to the requested species are applied`() {
        val page = RawOccurrencePage(listOf(observation(1, "SP"), observation(2, "OTHER")), 2, false)
        val store = Store(lease())
        fill(store, Gbif(Either.Right(page)))
        assertThat(store.applied!!.observations.map { it.gbifRef.gbifId }).isEqualTo(listOf(1L))
        assertThat(store.applied!!.rawSize).isEqualTo(2)
    }

    @Test
    fun `a page that cannot be written ends the attempt instead of blocking the rapid lane`() {
        val store = Store(lease()).apply { applyFails = true }
        fill(store, Gbif(Either.Right(RawOccurrencePage(emptyList(), 0, true))))
        assertThat(store.failed).isEqualTo(true)
    }

    private class Referential(known: Map<String, String?>) : TaxonResolutionPort {
        val species = known.toMutableMap()
        val created = mutableListOf<String>()
        override suspend fun speciesOf(taxonIds: Collection<String>): Either<WorkflowError, Map<String, String?>> =
            Either.Right(species.filterKeys { it in taxonIds })
        override suspend fun ensureSubspecies(taxon: ConfirmedColSubspecies): Either<WorkflowError, Boolean> {
            created += taxon.key
            species[taxon.key] = taxon.speciesKey
            return Either.Right(true)
        }
    }

    @Test
    fun `a confirmed subspecies is created once and kept, while conflicting and unconfirmed ones are counted and dropped`() {
        val page = RawOccurrencePage(
            observations = listOf(observation(1, "SUB1"), observation(2, "SUB1"), observation(3, "SUB2"), observation(4, "OSUB")),
            rawSize = 4, endOfRecords = true, rejects = mapOf("NO_REUSABLE_MEDIA" to 1),
            speciesHints = mapOf(1L to "SP", 2L to "SP", 3L to "SP", 4L to "OTHER"),
            subspeciesIds = setOf("SUB1", "SUB2"),
        )
        val referential = Referential(mapOf("SP" to "SP", "OTHER" to "OTHER", "OSUB" to "OTHER"))
        val store = Store(lease())
        runBlocking {
            FillTaxonObservationsEnrichmentUseCase(store, Gbif(Either.Right(page)), referential) { key, species ->
                Either.Right(if (key == "SUB1") ConfirmedColSubspecies(key, species, "Genus species subsp. one", null) else null)
            }.processNext()
        }
        val applied = store.applied!!
        assertThat(referential.created).isEqualTo(listOf("SUB1"))
        assertThat(applied.observations.map { it.gbifRef.gbifId }).isEqualTo(listOf(1L, 2L))
        assertThat(applied.observations.map { it.speciesTaxonId?.value }).isEqualTo(listOf("SP", "SP"))
        assertThat(applied.rejects).isEqualTo(mapOf("NO_REUSABLE_MEDIA" to 1, "TAXON_NOT_CONFIRMED" to 1, "TAXON_CONFLICT" to 1))
    }

    @Test
    fun `a failed search is logged with the species as context and the problem as a field`() {
        LogCapture(FillTaxonObservationsEnrichmentUseCase::class.java.name).use { capture ->
            fill(Store(lease()), Gbif(Either.Left(DownloadFailure(DownloadProblem.QUOTA, 429, Duration.ofSeconds(90)))))

            val record = capture.record("Fast enrichment search failed")
            assertThat(record.context[LogFields.SPECIES]).isEqualTo("SP")
            assertThat(record.fields).isEqualTo(mapOf<String, Any?>(LogFields.ERROR_TYPE to DownloadProblem.QUOTA))
        }
    }
}
