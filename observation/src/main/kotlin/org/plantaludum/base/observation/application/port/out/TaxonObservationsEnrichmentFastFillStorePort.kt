package org.plantaludum.base.observation.application.port.out

import org.plantaludum.base.observation.domain.Observation
import java.time.Duration
import java.util.UUID

internal data class FastFillLease(val species: String, val token: UUID, val offset: Int, val mediaRevision: Long)

internal enum class FastFillOutcome { READY, REACHED, EXHAUSTED, LIMITED, FAILED }

internal data class RawOccurrencePage(
    val observations: List<Observation>, val rawSize: Int, val endOfRecords: Boolean,
    val rawStatuses: Map<String, Int> = emptyMap(),
    val rejects: Map<String, Int> = emptyMap(),
    val speciesHints: Map<Long, String> = emptyMap(),
    val subspeciesIds: Set<String> = emptySet(),
)

internal interface TaxonObservationsEnrichmentFastFillStorePort {
    suspend fun claim(): FastFillLease?
    suspend fun renew(lease: FastFillLease): Boolean
    suspend fun needsSearch(lease: FastFillLease): Boolean
    suspend fun apply(lease: FastFillLease, page: RawOccurrencePage)
    suspend fun fail(lease: FastFillLease, retryAfter: Duration?)
    suspend fun release(lease: FastFillLease)
}
