package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull
import org.plantaludum.base.observation.application.mappers.toSpeciesObservationDtoOut
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.ObservationsForTaxaRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsDto
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.base.observation.domain.selectForDisplay
import org.plantaludum.common.application.error.ApplicationError
import java.time.Duration

/**
 * Observations to show for the species of a quiz detail, with a GBIF read-through for taxa that
 * have nothing to show yet.
 *
 * 1. Reads the cache (and the pinned observations) for every taxon in two queries.
 * 2. A fetchable taxon with fewer than [Settings.topUpBelow] observations to show gets a fill
 *    ticket, for at most [Settings.maxTaxaPerRequest] taxa; the others stay PENDING without a
 *    ticket, and a later read asks for them.
 * 3. Waits for the tickets at most [Settings.waitBudget]. Waiting less never cancels a fill: the
 *    scheduler owns it, and the next read of the same quiz finds its result in the cache.
 * 4. Reads again the taxa whose fill ended, and derives one status per requested taxon.
 */
internal class GetObservationsForTaxaUseCase(
    private val findObservationPort: FindObservationPort,
    private val mediaFillPort: MediaFillPort,
    private val settings: Settings,
) {

    data class Settings(
        val enabled: Boolean,
        val topUpBelow: Int,
        val maxTaxaPerRequest: Int,
        val waitBudget: Duration,
    )

    suspend fun execute(query: GetObservationsForTaxaQuery): Either<ApplicationError, ObservationsForTaxaRetrievedEvent> = either {
        val taxonIds = query.taxonIds.distinct()
        val selected = select(taxonIds, query).bind()

        val needFill = if (!settings.enabled) emptyList() else taxonIds.filter { taxonId ->
            taxonId in query.fetchableTaxonIds && selected[taxonId].orEmpty().size < settings.topUpBelow
        }
        val ticketed = needFill.take(settings.maxTaxaPerRequest)
        val deferred = needFill.drop(settings.maxTaxaPerRequest).toSet()
        val tickets: Map<String, Deferred<MediaFillResult>> =
            if (ticketed.isEmpty()) emptyMap() else mediaFillPort.request(ticketed, FillLane.Detail)
        if (tickets.values.any { !it.isCompleted }) {
            withTimeoutOrNull(settings.waitBudget.toMillis()) { tickets.values.forEach { it.join() } }
        }

        val filled = tickets.filterValues { it.isCompleted }.keys.toList()
        val final = if (filled.isEmpty()) selected else selected + select(filled, query).bind()

        ObservationsForTaxaRetrievedEvent(
            taxonIds.associateWith { taxonId ->
                val observations = final[taxonId].orEmpty()
                val status = when {
                    observations.isNotEmpty() -> ObservationsAvailability.READY
                    taxonId in deferred -> ObservationsAvailability.PENDING
                    tickets[taxonId]?.isCompleted == false -> ObservationsAvailability.PENDING
                    else -> ObservationsAvailability.UNAVAILABLE
                }
                TaxonObservationsDto(status, observations.mapNotNull { it.toSpeciesObservationDtoOut() })
            },
        )
    }

    private suspend fun select(taxonIds: List<String>, query: GetObservationsForTaxaQuery): Either<ApplicationError, Map<String, List<Observation>>> =
        either {
            if (taxonIds.isEmpty()) return@either emptyMap()
            val cached = findObservationPort.findDisplayCandidates(taxonIds, query.perTaxon).mapLeft { it.toApplicationError() }.bind()
            val pinnedIds = taxonIds.flatMap { query.pinned[it].orEmpty() }.distinct()
            val pinned = if (pinnedIds.isEmpty()) emptyMap() else
                findObservationPort.findByIds(pinnedIds).mapLeft { it.toApplicationError() }.bind().associateBy { it.id.value }
            taxonIds.associateWith { taxonId ->
                selectForDisplay(taxonId, query.pinned[taxonId].orEmpty(), pinned, cached[taxonId].orEmpty(), query.perTaxon)
            }
        }
}
