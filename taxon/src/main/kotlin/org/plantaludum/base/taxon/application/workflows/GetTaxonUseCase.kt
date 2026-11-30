package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoOut
import org.plantaludum.base.taxon.application.port.`in`.GbifReferenceDtoOut
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.base.taxon.application.port.`in`.TaxonRetrievedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.VernacularNameTopUp
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.preferredFrench
import org.plantaludum.common.application.error.ApplicationError

internal class GetTaxonUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val vernacularNameTopUp: VernacularNameTopUp,
) {
  suspend fun execute(query: GetTaxonWithIdQuery): Either<ApplicationError, TaxonRetrievedEvent> =
    either {
      val taxon = findTaxonPort.findById(query.taxonId).mapLeft { it.toApplicationError() }.bind()
        ?: raise(TaxonNotFoundError("No taxon found for id ${query.taxonId}"))
      TaxonRetrievedEvent(taxonDto = taxon.toDtoOut())
    }

  // Batch: a single IN-query lookup; unknown ids are simply absent from the returned map.
  suspend fun executeBatch(query: GetTaxaWithIdsQuery): Either<ApplicationError, TaxaRetrievedEvent> =
    either {
      val taxa = findTaxonPort.findByIds(query.taxonIds.distinct()).mapLeft { it.toApplicationError() }.bind()
      val event = TaxaRetrievedEvent(taxa = taxa.associate { it.id.value to it.toDtoOut() })
      // Read-path top-up (bounded, fire-and-forget): the response is already built, and the call
      // returns immediately. Only taxa without a French name are proposed; the refresh use case's
      // guard still decides whether GBIF is asked.
      vernacularNameTopUp.requestRefresh(
        taxa.filter { it.vernacularNames.preferredFrench() == null }.map { it.id.value }
      )
      event
    }

  private fun Taxon.toDtoOut(): TaxonDtoOut = TaxonDtoOut(
    id = id.value,
    scientificName = scientificName.full.value,
    classification = ClassificationDtoOut(
      kingdom = lineage.kingdom?.name?.value,
      phylum = lineage.phylum?.name?.value,
      clazz = lineage.clazz?.name?.value,
      order = lineage.order?.name?.value,
      family = lineage.family?.name?.value,
      genus = lineage.genus?.name?.value,
    ),
    gbifReference = GbifReferenceDtoOut(
      usageKey = gbifReference.usageKey,
      nubKey = gbifReference.nubKey,
      parentKey = gbifReference.parentKey,
      acceptedKey = gbifReference.acceptedKey,
    ),
    vernacularName = vernacularNames.preferredFrench()?.name?.value,
  )
}
