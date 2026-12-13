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
 * through this function. A taxon unknown to the referential leaves the species empty: the
 * observation is still found by its exact taxon.
 */
internal suspend fun TaxonResolutionPort.attachSpecies(observations: List<Observation>): Either<WorkflowError, List<Observation>> = either {
    if (observations.isEmpty()) return@either observations
    val species = speciesOf(observations.map { it.taxonId.value }.distinct()).bind()
    either<ValidationErrors, List<Observation>> {
        observations.map { observation -> observation.withSpecies(species[observation.taxonId.value]?.let { TaxonId.of(it) }) }
    }.mapLeft { WorkflowValidationError(it) }.bind()
}
