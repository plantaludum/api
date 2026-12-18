package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/**
 * The species of the taxa an observation writer meets, resolved by the taxon module. Taxa unknown
 * to the referential are absent from the map; a known taxon above the species rank maps to null.
 */
internal interface TaxonResolutionPort {
    suspend fun ensureSubspecies(taxon: ConfirmedColSubspecies): Either<WorkflowError, Boolean> = Either.Right(false)
    suspend fun speciesOf(taxonIds: Collection<String>): Either<WorkflowError, Map<String, String?>>
}
