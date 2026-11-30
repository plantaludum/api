package org.plantaludum.base.taxon.adapter.out.async

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameRefreshedEvent
import org.plantaludum.base.taxon.application.port.out.VernacularNameTopUp
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded, single-flight, fire-and-forget vernacular top-up for read paths.
 *
 * - **Bounded**: at most [maxTaxa] taxa are scheduled per request, and the scope runs at most two
 *   refreshes concurrently, so a burst of searches cannot fan out into a GBIF storm.
 * - **Single-flight**: a taxon already being refreshed is not scheduled again.
 * - **Non-blocking**: [requestRefresh] only launches coroutines; the caller's response is already
 *   built and never waits for GBIF.
 * - **Silent failures**: any error is logged and swallowed; a read path must never fail because an
 *   opportunistic enrichment did.
 * - **Guard-aware**: the refresh use case is called without `force`, so the 7-day / 1-hour TTLs
 *   still decide whether GBIF is asked at all.
 */
internal class VernacularNameTopUpAdapter(
    private val refresh: suspend (Long) -> Either<ApplicationError, TaxonVernacularNameRefreshedEvent>,
    private val enabled: Boolean,
    private val maxTaxa: Int,
) : VernacularNameTopUp, AutoCloseable {

    private val log by LoggerDelegate()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO.limitedParallelism(MAX_CONCURRENT_REFRESHES) +
            CoroutineName("vernacular-top-up"),
    )
    private val inFlight: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    override fun requestRefresh(taxonIds: List<Long>) {
        if (!enabled || maxTaxa <= 0) return
        taxonIds.asSequence()
            .filter { it > 0 }
            .distinct()
            .take(maxTaxa)
            .forEach(::schedule)
    }

    private fun schedule(taxonId: Long) {
        if (!inFlight.add(taxonId)) return
        scope.launch {
            try {
                refresh(taxonId).onLeft { error ->
                    log.warn("Vernacular top-up failed for taxonId=$taxonId: ${error.message}")
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                log.warn("Vernacular top-up crashed for taxonId=$taxonId: ${ex.message}")
            } finally {
                inFlight.remove(taxonId)
            }
        }
    }

    override fun close() {
        scope.cancel()
    }

    private companion object {
        const val MAX_CONCURRENT_REFRESHES = 2
    }
}
