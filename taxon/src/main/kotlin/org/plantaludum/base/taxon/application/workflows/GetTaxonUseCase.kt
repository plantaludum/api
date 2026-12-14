package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.base.taxon.application.port.`in`.TaxonRetrievedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.common.application.error.ApplicationError

internal class GetTaxonUseCase(
  private val findTaxonPort: FindTaxonPort,
) {
  suspend fun execute(query: GetTaxonWithIdQuery): Either<ApplicationError, TaxonRetrievedEvent> =
    either {
      // An id that cannot be a taxon id cannot be registered either: answer like an unknown id.
      val id = either { TaxonId.of(query.taxonId) }.getOrNull()
        ?: raise(TaxonNotFoundError("No taxon found for id ${query.taxonId}"))
      val taxon = findTaxonPort.findById(id, query.language).mapLeft { it.toApplicationError() }.bind()
        ?: raise(TaxonNotFoundError("No taxon found for id ${query.taxonId}"))
      TaxonRetrievedEvent(taxonDto = taxon.toDtoOut(query.language))
    }

  // Batch: a single IN-query lookup; unknown or malformed ids are simply absent from the returned
  // map, the same as for an unregistered id (callers such as quizzes tolerate unknown ids).
  suspend fun executeBatch(query: GetTaxaWithIdsQuery): Either<ApplicationError, TaxaRetrievedEvent> =
    either {
      val ids = query.taxonIds.distinct().mapNotNull { either { TaxonId.of(it) }.getOrNull() }
      val taxa = findTaxonPort.findByIds(ids, query.language).mapLeft { it.toApplicationError() }.bind()
      TaxaRetrievedEvent(taxa = taxa.associate { it.id.value to it.toDtoOut(query.language) })
    }
}
