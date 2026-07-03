package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonAlreadyExistError
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.TaxonRank
import org.plantaludum.base.taxon.domain.TaxonRef
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toErrString

internal class RegisterTaxonUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val taxonEventPort: TaxonEventPort,
) {
  suspend fun execute(command: RegisterTaxonCommand): Either<ApplicationError, TaxonRegisteredEvent> =
    either {
      val dto = command.taxonDto

      // Fail fast: validate the DTO into domain value objects before touching persistence.
      either<ValidationErrors, Unit> {
        ScientificName.of(dto.scientificName.full, dto.scientificName.canonical, dto.scientificName.authorship)
        Lineage.of(dto.lineage.map { TaxonRef.of(it.key, it.name, TaxonRank.valueOf(it.rank)) })
        GbifReference.of(dto.gbifReference.usageKey, dto.gbifReference.nubKey, dto.gbifReference.parentKey, dto.gbifReference.acceptedKey)
      }.mapLeft { ApplicationError.Validation(message = it.toErrString()) }.bind()

      val existing = findTaxonPort.findByGbifUsageKey(dto.gbifReference.usageKey)
        .mapLeft { it.toApplicationError() }.bind()
      if (existing != null) {
        raise(TaxonAlreadyExistError("Taxon with GBIF usageKey ${dto.gbifReference.usageKey} already exists"))
      }

      val placeholder = TaxonRegisteredEvent(taxonId = 0L, taxonDto = dto)
      taxonEventPort.handle(placeholder).mapLeft { it.toApplicationError() }.bind()
    }
}
