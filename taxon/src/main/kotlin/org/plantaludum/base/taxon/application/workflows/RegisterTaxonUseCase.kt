package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonAlreadyExistError
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.domain.GbifReference
import org.plantaludum.base.taxon.domain.Lineage
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.TaxonRank
import org.plantaludum.base.taxon.domain.TaxonRef
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toErrString

internal class RegisterTaxonUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val taxonEventPort: TaxonEventPort,
  private val observationIngestionPort: ObservationIngestionPort,
) {
  private val log by LoggerDelegate()

  suspend fun execute(command: RegisterTaxonCommand): Either<ApplicationError, TaxonRegisteredEvent> =
    either {
      val dto = command.taxonDto

      // Fail fast: validate the DTO into domain value objects before touching persistence.
      either<ValidationErrors, Unit> {
        ScientificName.of(dto.scientificName.full, dto.scientificName.canonical, dto.scientificName.authorship)
        Lineage.of(dto.lineage.map { TaxonRef.of(it.key, it.name, TaxonRank.valueOf(it.rank)) })
        GbifReference.of(dto.gbifReference.usageKey, dto.gbifReference.nubKey, dto.gbifReference.parentKey, dto.gbifReference.acceptedKey)
        dto.vernacularName?.let { VernacularName.of(it) }
      }.mapLeft { ApplicationError.Validation(message = it.toErrString()) }.bind()

      // The taxon's own id IS its GBIF usage key (GBIF is Plantaludum's reference
      // taxonomy) -- so the existence check and the id assigned at registration are
      // both this same value, not a separately-generated one.
      val existing = findTaxonPort.findById(dto.gbifReference.usageKey)
        .mapLeft { it.toApplicationError() }.bind()
      if (existing != null) {
        raise(TaxonAlreadyExistError("Taxon with GBIF usageKey ${dto.gbifReference.usageKey} already exists"))
      }

      val toRegister = TaxonRegisteredEvent(taxonId = dto.gbifReference.usageKey, taxonDto = dto)
      val registered = taxonEventPort.handle(toRegister).mapLeft { it.toApplicationError() }.bind()

      // Best-effort pre-warm: a failure here must not fail taxon registration itself.
      observationIngestionPort.ingestSampleObservations(taxonId = registered.taxonId)
        .onLeft { log.warn("Failed to pre-warm observations for taxonId=${registered.taxonId}: ${it.message}") }

      registered
    }

}
