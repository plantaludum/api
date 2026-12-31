package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import org.plantaludum.base.taxon.application.port.`in`.AcceptedTaxaByCanonicalNameRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.GetAcceptedTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaByCanonicalNameRetrievedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.LanguagePreference

internal class FindTaxaByCanonicalNamesUseCase(
  private val findTaxonPort: FindTaxonPort,
) {
  suspend fun execute(query: GetTaxaByCanonicalNamesQuery): Either<ApplicationError, TaxaByCanonicalNameRetrievedEvent> =
    findTaxonPort.findSpeciesByCanonicalNames(query.names)
      .mapLeft { it.toApplicationError() }
      .map { taxa ->
        val byName = taxa.groupBy { it.scientificName.canonical.value }
        TaxaByCanonicalNameRetrievedEvent(query.names.distinct().associateWith { name -> byName[name].orEmpty().map { it.toDtoOut(LanguagePreference.DEFAULT) } })
      }

  suspend fun executeAnyRank(query: GetAcceptedTaxaByCanonicalNamesQuery): Either<ApplicationError, AcceptedTaxaByCanonicalNameRetrievedEvent> =
    findTaxonPort.findAcceptedByCanonicalNames(query.names)
      .mapLeft { it.toApplicationError() }
      .map { taxa ->
        val byName = taxa.groupBy { it.scientificName.canonical.value }
        AcceptedTaxaByCanonicalNameRetrievedEvent(query.names.distinct().associateWith { name -> byName[name].orEmpty().map { it.toDtoOut(LanguagePreference.DEFAULT) } })
      }
}
