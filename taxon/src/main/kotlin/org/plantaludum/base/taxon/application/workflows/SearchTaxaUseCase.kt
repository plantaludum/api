package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.taxon.application.port.`in`.MAX_EXCLUDED_TAXA
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaPort
import org.plantaludum.base.taxon.application.port.`in`.SearchTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxaSearchedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonSearchDtoOut
import org.plantaludum.base.taxon.application.port.`in`.TaxonSearchPageDtoOut
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.TaxonMediaPort
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.TaxonSearchTerm
import org.plantaludum.base.taxon.domain.preferredFrench
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toErrStrings

/** Images shown per search result: the same count as the quiz detail. */
private const val IMAGES_PER_TAXON = 3

internal class SearchTaxaUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val taxonMediaPort: TaxonMediaPort,
) : SearchTaxaPort {

  private val log by LoggerDelegate()

  override suspend fun searchTaxa(query: SearchTaxaQuery): Either<ApplicationError, TaxaSearchedEvent> = either {
    val term = either<ValidationErrors, TaxonSearchTerm> { TaxonSearchTerm.of(query.term) }
    val excluded = either<ValidationErrors, Set<Long>> {
      ensure(query.excludedTaxonIds.size <= MAX_EXCLUDED_TAXA) {
        nonEmptyListOf(ValidationError("At most $MAX_EXCLUDED_TAXA taxa can be excluded, got ${query.excludedTaxonIds.size}"))
      }
      query.excludedTaxonIds
    }
    val criteria = Either.zipOrAccumulate({ a, b -> a + b }, term, excluded) { validTerm, ids ->
      TaxonSearchCriteria(validTerm, ids, query.page)
    }.mapLeft { errors -> ApplicationError.Validation(message = errors.toErrStrings().joinToString("; ")) }.bind()

    val page = findTaxonPort.search(criteria).mapLeft { it.toApplicationError() }.bind()
    val media = imagesFor(page.items.map { it.id.value })
    TaxaSearchedEvent(
      TaxonSearchPageDtoOut(
        items = page.items.map { it.toSearchDtoOut(media[it.id.value].orEmpty()) },
        page = page.page,
        size = page.size,
        totalElements = page.totalElements,
        totalPages = page.totalPages,
      ),
    )
  }

  // A search stays useful without photos, so a failing image lookup degrades to cards without
  // images instead of failing the request.
  private suspend fun imagesFor(taxonIds: List<Long>): Map<Long, List<MediaDtoOut>> {
    if (taxonIds.isEmpty()) return emptyMap()
    return taxonMediaPort.cachedImagesFor(taxonIds, IMAGES_PER_TAXON).fold(
      { error ->
        log.warn("cached images unavailable for a taxon search, serving results without media: {}", error.message)
        emptyMap()
      },
      { it },
    )
  }

  private fun Taxon.toSearchDtoOut(media: List<MediaDtoOut>) = TaxonSearchDtoOut(
    id = id.value,
    scientificName = scientificName.canonical.value,
    scientificNameFull = scientificName.full.value,
    vernacularName = vernacularNames.preferredFrench()?.name?.value,
    classification = toClassificationDtoOut(),
    media = media.take(IMAGES_PER_TAXON),
  )
}
