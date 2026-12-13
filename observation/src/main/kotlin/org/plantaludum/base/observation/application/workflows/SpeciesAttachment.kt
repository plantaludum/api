package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError

/**
 * Sets the species of each observation from the referential before it is written, so that a read
 * by species finds the observations of its infraspecific taxa. Every writer of the cache goes
 * through this function.
 *
 * An observation whose exact taxon is unknown to the referential is attached to
 * [requestedTaxonId] when the writer fetched it for that taxon: GBIF can name a child taxon that
 * was not ingested, and the observation must still be found for the taxon it was fetched for.
 * Without a requested taxon, an unknown taxon only leaves the species empty.
 */
internal suspend fun TaxonResolutionPort.attachSpecies(
    observations: List<Observation>,
    requestedTaxonId: String? = null,
): Either<WorkflowError, List<Observation>> = either {
    if (observations.isEmpty()) return@either observations
    val species = speciesOf((observations.map { it.taxonId.value } + listOfNotNull(requestedTaxonId)).distinct()).bind()
    either<ValidationErrors, List<Observation>> {
        observations.map { observation ->
            val exact = observation.taxonId.value
            when {
                species.containsKey(exact) -> observation.withSpecies(species[exact]?.let { TaxonId.of(it) })
                requestedTaxonId != null && requestedTaxonId != exact ->
                    observation.withTaxa(TaxonId.of(requestedTaxonId), species[requestedTaxonId]?.let { TaxonId.of(it) })
                else -> observation.withSpecies(null)
            }
        }
    }.mapLeft { WorkflowValidationError(it) }.bind()
}
