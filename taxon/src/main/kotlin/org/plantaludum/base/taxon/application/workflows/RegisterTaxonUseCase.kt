package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoIn
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonAlreadyExistError
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.domain.Classification
import org.plantaludum.base.taxon.domain.Rank
import org.plantaludum.base.taxon.domain.RegisteredTaxon
import org.plantaludum.base.taxon.domain.ScientificName
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toErrString

/**
 * Registers one taxon outside of the referential ingestion (admin endpoint). The taxon is built
 * as a domain object first, so the stored row is normalized the same way as an ingested one: the
 * rank is lowercased and the classification column of the taxon's own rank holds its name.
 */
internal class RegisterTaxonUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val taxonEventPort: TaxonEventPort,
  private val observationIngestionPort: ObservationIngestionPort,
) {
  private val log by LoggerDelegate()

  suspend fun execute(command: RegisterTaxonCommand): Either<ApplicationError, TaxonRegisteredEvent> =
    either {
      val dto = command.taxonDto

      val taxon = either<ValidationErrors, Taxon> {
        val classification = dto.classification
        RegisteredTaxon.of(
          id = TaxonId.of(dto.id),
          scientificName = ScientificName.of(dto.scientificName.full, dto.scientificName.canonical, dto.scientificName.authorship),
          rank = Rank.of(dto.rank),
          classification = Classification(
            kingdom = classification?.kingdom,
            phylum = classification?.phylum,
            clazz = classification?.clazz,
            order = classification?.order,
            family = classification?.family,
            genus = classification?.genus,
          ),
          parentId = dto.parentId?.let { TaxonId.of(it) },
          vernacularNames = listOfNotNull(dto.vernacularName?.let { VernacularName.of(it, VernacularName.FRENCH, preferred = true) }),
        )
      }.mapLeft { ApplicationError.Validation(message = it.toErrString()) }.bind()

      val existing = findTaxonPort.findById(taxon.id).mapLeft { it.toApplicationError() }.bind()
      if (existing != null) {
        raise(TaxonAlreadyExistError("Taxon ${taxon.id.value} already exists"))
      }
      taxon.parentId?.let { parentId ->
        findTaxonPort.findById(parentId).mapLeft { it.toApplicationError() }.bind()
          ?: raise(ApplicationError.Validation(message = "Parent taxon ${parentId.value} is not registered"))
      }

      val toRegister = TaxonRegisteredEvent(taxonId = taxon.id.value, taxonDto = taxon.toNormalizedDtoIn(dto))
      val registered = taxonEventPort.handle(toRegister).mapLeft { it.toApplicationError() }.bind()

      // Best-effort pre-warm: a failure here must not fail taxon registration itself.
      observationIngestionPort.ingestSampleObservations(taxonId = taxon.id)
        .onLeft { log.warn("Failed to pre-warm observations for taxonId=${registered.taxonId}: ${it.message}") }

      registered
    }

  private fun Taxon.toNormalizedDtoIn(source: TaxonDtoIn): TaxonDtoIn = source.copy(
    rank = rank.value,
    classification = ClassificationDtoIn(
      kingdom = classification.kingdom,
      phylum = classification.phylum,
      clazz = classification.clazz,
      order = classification.order,
      family = classification.family,
      genus = classification.genus,
    ),
  )
}
