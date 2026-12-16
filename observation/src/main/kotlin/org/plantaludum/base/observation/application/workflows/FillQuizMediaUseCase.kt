package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.plantaludum.base.observation.application.port.`in`.RunQuizEnrichment
import org.plantaludum.base.observation.application.port.out.FastFillLease
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.QuizMediaFillStorePort
import org.plantaludum.base.observation.application.port.out.RawOccurrencePage
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.common.logging.LoggerDelegate

/**
 * A failed search or write ends the lane for the species instead of retrying: the batch download covers the
 * same species, and a later quiz queues the lane again.
 */
internal class FillQuizMediaUseCase(
    private val store: QuizMediaFillStorePort,
    private val gbif: GbifOccurrenceClientPort,
    private val taxa: TaxonResolutionPort,
) : RunQuizEnrichment {
    private val log by LoggerDelegate()

    override suspend fun processNext(): Boolean {
        val lease = store.claim() ?: return false
        try {
            coroutineScope {
                val process = async { fillPage(lease) }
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
                    log.warn("Fast quiz media lease could not be released; it will expire")
                }
            }
            throw cancelled
        }
        return true
    }

    private suspend fun fillPage(lease: FastFillLease) {
        if (!store.needsSearch(lease)) return
        val limit = minOf(100, 100_000 - lease.offset)
        when (val page = gbif.fetchQuizPage(lease.species, limit, lease.offset)) {
            is Either.Left -> {
                log.warn("Fast quiz media search failed for species {}: {}", lease.species, page.value.problem)
                store.fail(lease, page.value.retryAfter)
            }
            is Either.Right -> when (val attached = taxa.attachSpecies(page.value.observations, lease.species)) {
                is Either.Left -> store.fail(lease, null)
                is Either.Right -> apply(
                    lease, page.value.copy(observations = attached.value.filter { it.speciesTaxonId?.value == lease.species }),
                )
            }
        }
    }

    private suspend fun apply(lease: FastFillLease, page: RawOccurrencePage) {
        try {
            store.apply(lease, page)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Only one species runs at a time, so a write that always fails would otherwise hold the lane.
            log.warn("Fast quiz media write failed for species {}: {}", lease.species, failure.javaClass.simpleName)
            store.fail(lease, null)
        }
    }
}
