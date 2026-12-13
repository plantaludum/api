package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.ObservationTaxaResolvedEvent
import org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.common.application.error.ApplicationError

/**
 * Resolves the species of the taxa an observation writer meets. The recursion runs here, at write
 * time, so that reading observations by species never walks the hierarchy. Ids that cannot be
 * taxon ids are treated as unknown.
 */
internal class ResolveObservationTaxaUseCase(
  private val findTaxonPort: FindTaxonPort,
) {
  suspend fun execute(query: ResolveObservationTaxaQuery): Either<ApplicationError, ObservationTaxaResolvedEvent> = either {
    val ids = query.taxonIds.distinct().mapNotNull { either { TaxonId.of(it) }.getOrNull() }
    val resolved = ids.chunked(BATCH_SIZE).flatMap { batch ->
      findTaxonPort.resolveSpecies(batch).mapLeft { it.toApplicationError() }.bind().entries
    }
    ObservationTaxaResolvedEvent(resolved.associate { (taxon, species) -> taxon.value to species?.value })
  }

  private companion object {
    /** Keeps the IN list of one recursive query to a size PostgreSQL plans well. */
    const val BATCH_SIZE = 5_000
  }
}
