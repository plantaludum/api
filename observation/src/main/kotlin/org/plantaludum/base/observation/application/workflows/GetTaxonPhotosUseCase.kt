package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.withTimeoutOrNull
import org.plantaludum.base.observation.application.mappers.toSpeciesObservationDtoOut
import org.plantaludum.base.observation.application.port.`in`.GetTaxonPhotosPort
import org.plantaludum.base.observation.application.port.`in`.GetTaxonPhotosQuery
import org.plantaludum.base.observation.application.port.`in`.TaxonPhotoPageDtoOut
import org.plantaludum.base.observation.application.port.`in`.TaxonPhotosRetrievedEvent
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.FindTaxonPhotosPort
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshGuard
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration

/**
 * One page of the stored photos of a taxon, with a guarded GBIF fetch for a species that has few.
 *
 * 1. Reads the page and the total from the storage.
 * 2. The first page of a registered species with fewer than [Settings.topUpBelow] displayable
 *    observations, whose last fetch is old enough for the anti-retry guard, gets a fetch ticket.
 *    Any other read queues nothing.
 * 3. A species with at least one displayable observation is answered at once. A species with none
 *    waits for its ticket at most [Settings.waitBudget], then the storage is read again. Waiting
 *    less never cancels the fetch: the scheduler owns it, and a later read finds its result.
 * 4. The page says whether a fetch of the taxon is still waiting or running.
 *
 * A failure of the species lookup or of the guard read queues nothing and still serves the page.
 */
internal class GetTaxonPhotosUseCase(
    private val findTaxonPhotosPort: FindTaxonPhotosPort,
    private val taxonResolutionPort: TaxonResolutionPort,
    private val mediaRefreshStatePort: MediaRefreshStatePort,
    private val mediaFillPort: MediaFillPort,
    private val settings: Settings,
    private val clock: Clock,
) : GetTaxonPhotosPort {

    data class Settings(
        val enabled: Boolean,
        val topUpBelow: Int,
        val waitBudget: Duration,
        val guardTtl: Duration,
        val failedRetryTtl: Duration,
    )

    private val log = structuredLogger(GetTaxonPhotosUseCase::class)

    override suspend fun getTaxonPhotos(query: GetTaxonPhotosQuery): Either<ApplicationError, TaxonPhotosRetrievedEvent> = either {
        val taxonId = query.taxonId
        // The queue is read before the storage: a fetch that ends between the two reads is then
        // pending and found by the next read, instead of an empty page that nothing follows.
        val inFlight = mediaFillPort.isInFlight(taxonId)
        val stored = findTaxonPhotosPort.findDisplayablePage(taxonId, query.page).mapLeft { it.toApplicationError() }.bind()

        val ticket = if (mayFetch(query, stored.totalElements)) mediaFillPort.request(listOf(taxonId), FillLane.Photos)[taxonId] else null
        val waits = ticket != null && !ticket.isCompleted && stored.totalElements == 0L
        if (waits) withTimeoutOrNull(settings.waitBudget.toMillis()) { ticket.join() }
        val pending = if (ticket != null) !ticket.isCompleted else inFlight
        val page = if (waits) findTaxonPhotosPort.findDisplayablePage(taxonId, query.page).mapLeft { it.toApplicationError() }.bind() else stored

        TaxonPhotosRetrievedEvent(
            TaxonPhotoPageDtoOut(
                items = page.items.mapNotNull { it.toSpeciesObservationDtoOut() },
                page = page.page,
                size = page.size,
                totalElements = page.totalElements,
                totalPages = page.totalPages,
                pending = pending,
            ),
        )
    }

    private suspend fun mayFetch(query: GetTaxonPhotosQuery, displayable: Long): Boolean =
        settings.enabled &&
            query.page.safePage == 0 &&
            displayable < settings.topUpBelow &&
            isRegisteredSpecies(query.taxonId) &&
            isDue(query.taxonId)

    private suspend fun isRegisteredSpecies(taxonId: String): Boolean =
        taxonResolutionPort.speciesOf(listOf(taxonId)).fold({ notQueued(taxonId, it) }, { it[taxonId] == taxonId })

    private suspend fun isDue(taxonId: String): Boolean =
        mediaRefreshStatePort.find(taxonId).fold(
            { notQueued(taxonId, it) },
            { RefreshGuard.isDue(it, clock.instant(), settings.guardTtl, settings.failedRetryTtl) },
        )

    private fun notQueued(taxonId: String, error: WorkflowError): Boolean {
        log.atWarn {
            message = "Photos fetch not queued"
            fields(LogFields.TAXON_ID to taxonId, LogFields.ERROR_TYPE to error::class.simpleName)
        }
        return false
    }
}
