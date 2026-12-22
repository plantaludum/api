package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.plantaludum.base.observation.application.port.`in`.RunTaxonObservationsEnrichment
import org.plantaludum.base.observation.application.port.out.FastFillLease
import org.plantaludum.base.observation.application.port.out.ConfirmedColSubspecies
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentFastFillStorePort
import org.plantaludum.base.observation.application.port.out.RawOccurrencePage
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.logging.withLogContext
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError

/**
 * A failed search or write ends the lane for the species instead of retrying: the batch download covers the
 * same species, and a later quiz queues the lane again.
 */
internal class FillTaxonObservationsEnrichmentUseCase(
    private val store: TaxonObservationsEnrichmentFastFillStorePort,
    private val gbif: GbifOccurrenceClientPort,
    private val taxa: TaxonResolutionPort,
    private val confirm: suspend (String, String) -> Either<DownloadFailure, ConfirmedColSubspecies?> = { _, _ -> Either.Right(null) },
) : RunTaxonObservationsEnrichment {
    private val log = structuredLogger(FillTaxonObservationsEnrichmentUseCase::class)

    override suspend fun processNext(): Boolean {
        val lease = store.claim() ?: return false
        try {
            coroutineScope {
                val process = async { withLogContext(LogFields.SPECIES to lease.species) { fillPage(lease) } }
                val heartbeat = launch {
                    while (true) {
                        delay(20_000)
                        if (!store.renew(lease)) {
                            process.cancel()
                            return@launch
                        }
                    }
                }
                try {
                    process.await()
                } finally {
                    heartbeat.cancel()
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                try {
                    store.release(lease)
                } catch (_: Exception) {
                    log.atWarn {
                        message = "Fast enrichment lease could not be released; it will expire"
                        fields(LogFields.SPECIES to lease.species)
                    }
                }
            }
            throw cancelled
        }
        return true
    }

    private suspend fun fillPage(lease: FastFillLease) {
        if (!store.needsSearch(lease)) return
        val limit = minOf(100, 100_000 - lease.offset)
        when (val page = gbif.fetchEnrichmentPage(lease.species, limit, lease.offset)) {
            is Either.Left -> {
                log.atWarn {
                    message = "Fast enrichment search failed"
                    fields(LogFields.ERROR_TYPE to page.value.problem)
                }
                store.fail(lease, page.value.retryAfter)
            }
            is Either.Right -> when (val attached = attachPage(page.value, lease.species)) {
                is Either.Left -> store.fail(lease, null)
                is Either.Right -> apply(lease, attached.value)
            }
        }
    }

    private suspend fun attachPage(page: RawOccurrencePage, requested: String): Either<WorkflowError, RawOccurrencePage> = either {
        val keys = page.observations.map { it.taxonId.value }.toSet()
        val local = taxa.speciesOf(keys).bind().toMutableMap()
        val candidates = page.observations.filter {
            it.taxonId.value in page.subspeciesIds && page.speciesHints[it.gbifRef.gbifId] == requested
        }.map { it.taxonId.value }.distinct()
        for (key in candidates) {
            if (local.containsKey(key)) continue
            val confirmed = confirm(key, requested).mapLeft { ServerError("GBIF subspecies lookup: ${it.problem}") }.bind()
            if (confirmed != null && taxa.ensureSubspecies(confirmed).bind()) local[key] = requested
        }
        val rejects = page.rejects.toMutableMap()
        val accepted = page.observations.mapNotNull { observation ->
            val exact = observation.taxonId.value
            val resolved = local[exact]
            val hint = page.speciesHints[observation.gbifRef.gbifId]
            val reason = when {
                (hint != null && hint != requested) || (resolved != null && resolved != requested) -> "TAXON_CONFLICT"
                resolved == null -> "TAXON_NOT_CONFIRMED"
                else -> null
            }
            if (reason != null) {
                rejects.merge(reason, 1, Int::plus)
                null
            } else {
                either<ValidationErrors, _> { observation.withSpecies(TaxonId.of(requested)) }
                    .mapLeft { WorkflowValidationError(it) }.bind()
            }
        }
        page.copy(observations = accepted, rejects = rejects)
    }

    private suspend fun apply(lease: FastFillLease, page: RawOccurrencePage) {
        try {
            store.apply(lease, page)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Only one species runs at a time, so a write that always fails would otherwise hold the lane.
            log.atWarn {
                message = "Fast enrichment write failed"
                fields(LogFields.ERROR_TYPE to failure.javaClass.simpleName)
            }
            store.fail(lease, null)
        }
    }
}
