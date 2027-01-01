package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonVernacularNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNamesDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNamesPort
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNamesRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.VernacularNameDtoOut
import org.plantaludum.base.taxon.application.port.`in`.VernacularNameGroupDtoOut
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.domain.groupedFor
import org.plantaludum.common.application.error.ApplicationError

internal class GetTaxonVernacularNamesUseCase(
  private val findTaxonPort: FindTaxonPort,
) : TaxonVernacularNamesPort {

  override suspend fun getVernacularNames(
    query: GetTaxonVernacularNamesQuery,
  ): Either<ApplicationError, TaxonVernacularNamesRetrievedEvent> = either {
    // An id that cannot be a taxon id cannot be registered either: answer like an unknown id.
    val id = either { TaxonId.of(query.taxonId) }.getOrNull()
      ?: raise(TaxonNotFoundError("No taxon found for id ${query.taxonId}"))
    // The names alone cannot tell a taxon without a name from an unknown id.
    findTaxonPort.findById(id).mapLeft { it.toApplicationError() }.bind()
      ?: raise(TaxonNotFoundError("No taxon found for id ${query.taxonId}"))
    val names = findTaxonPort.findVernacularNames(id).mapLeft { it.toApplicationError() }.bind()
    TaxonVernacularNamesRetrievedEvent(
      TaxonVernacularNamesDtoOut(
        taxonId = id.value,
        groups = names.groupedFor(query.language).map { group ->
          VernacularNameGroupDtoOut(
            language = group.language,
            names = group.names.map { VernacularNameDtoOut(name = it.name.value, preferred = it.preferred) },
          )
        },
      ),
    )
  }
}
