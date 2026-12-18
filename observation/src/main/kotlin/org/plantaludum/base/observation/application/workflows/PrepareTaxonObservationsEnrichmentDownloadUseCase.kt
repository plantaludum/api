package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentBatchStorePort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDownloadPort
import org.plantaludum.base.observation.application.port.out.SpeciesEstimate
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.domain.EnrichmentReason
import java.time.Duration

/**
 * Sizes the waiting species before they are frozen into a batch. Counting happens outside the
 * database transaction because it calls GBIF; the freeze then checks eligibility again. Without an
 * account the species are still frozen, so that the submission records why they failed.
 */
internal class PrepareTaxonObservationsEnrichmentDownloadUseCase(
    private val store: TaxonObservationsEnrichmentBatchStorePort,
    private val gbif: TaxonObservationsEnrichmentDownloadPort,
    private val filter: GbifOccurrenceFilter,
    private val taxa: TaxonResolutionPort,
    private val maxRecords: Long,
) {
    suspend fun next(): BatchLease? {
        val keys = store.waiting()
        if (keys.isEmpty()) return null
        val rank = linkedMapOf<String, String?>()
        for (page in keys.chunked(500)) {
            rank.putAll(taxa.speciesOf(page).getOrNull() ?: return null)
        }
        val eligible = keys.filter { rank[it] == it }
        val estimates = linkedMapOf<String, SpeciesEstimate>()
        (keys - eligible.toSet()).forEach { estimates[it] = SpeciesEstimate.NoLongerSpecies }
        if (!gbif.accountAvailable) {
            eligible.forEach { estimates[it] = SpeciesEstimate.Count(0) }
        } else {
            for (page in eligible.chunked(50)) {
                estimate(page, estimates)
            }
            var remaining = maxRecords
            val mustPartition = estimates.values.filterIsInstance<SpeciesEstimate.Count>().any {
                if (it.value > remaining) true else {
                    remaining -= it.value
                    false
                }
            }
            if (mustPartition) {
                for (key in eligible) if (estimates[key] is SpeciesEstimate.Count) estimate(listOf(key), estimates)
            }
        }
        return store.freeze(estimates) { selected -> gbif.fingerprint(filter.copy(selection = GbifTaxonSelection.Species(selected))) }
    }

    private suspend fun estimate(keys: List<String>, estimates: MutableMap<String, SpeciesEstimate>) {
        val selection = filter.copy(selection = GbifTaxonSelection.Species(keys))
        when (val estimate = gbif.estimate(selection)) {
            is Either.Right -> {
                // A grouped count bounds every subset, so the freeze only needs individual counts if the volume requires a partition.
                estimates[keys.first()] = SpeciesEstimate.Count(estimate.value)
                keys.drop(1).forEach { estimates[it] = SpeciesEstimate.Count(0) }
            }
            is Either.Left -> {
                if (estimate.value.status in setOf(400, 404, 414)) {
                    if (keys.size > 1) {
                        keys.chunked((keys.size + 1) / 2).forEach { estimate(it, estimates) }
                    } else {
                        estimates[keys.single()] = when (val diagnosis = gbif.diagnose(selection)) {
                            is Either.Left -> SpeciesEstimate.Retry(diagnosis.value.retryAfter ?: Duration.ofMinutes(1))
                            is Either.Right -> SpeciesEstimate.Refused(
                                if (diagnosis.value) EnrichmentReason.INVALID_FILTER else EnrichmentReason.TAXON_NOT_FOUND,
                            )
                        }
                    }
                } else {
                    keys.forEach { estimates[it] = SpeciesEstimate.Retry(estimate.value.retryAfter ?: Duration.ofMinutes(1)) }
                }
            }
        }
    }
}
