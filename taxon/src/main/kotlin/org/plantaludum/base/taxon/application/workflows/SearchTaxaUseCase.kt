package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.TaxonPreviewDto
import org.plantaludum.base.taxon.TaxonId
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
import org.plantaludum.base.taxon.domain.displayNameIn
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toErrStrings


internal class SearchTaxaUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val taxonMediaPort: TaxonMediaPort,
) : SearchTaxaPort {

  private val log by LoggerDelegate()

  override suspend fun searchTaxa(query: SearchTaxaQuery): Either<ApplicationError, TaxaSearchedEvent> = either {
    val term = either<ValidationErrors, TaxonSearchTerm> { TaxonSearchTerm.of(query.term) }
    val excluded = either<ValidationErrors, Set<TaxonId>> {
      ensure(query.excludedTaxonIds.size <= MAX_EXCLUDED_TAXA) {
        nonEmptyListOf(ValidationError("At most $MAX_EXCLUDED_TAXA taxa can be excluded, got ${query.excludedTaxonIds.size}"))
      }
      query.excludedTaxonIds.map { TaxonId.of(it) }.toSet()
    }
    val criteria = Either.zipOrAccumulate({ a, b -> a + b }, term, excluded) { validTerm, ids ->
      TaxonSearchCriteria(validTerm, ids, query.page, query.language)
    }.mapLeft { errors -> ApplicationError.Validation(message = errors.toErrStrings().joinToString("; ")) }.bind()

    val page = findTaxonPort.search(criteria).mapLeft { it.toApplicationError() }.bind()
    val previews = if (query.includePreview) previewsFor(page.items.map { it.id }, query.requesterKey) else emptyMap()
    TaxaSearchedEvent(
      TaxonSearchPageDtoOut(
        items = page.items.map { it.toSearchDtoOut(query.language, previews[it.id.value]) },
        page = page.page,
        size = page.size,
        totalElements = page.totalElements,
        totalPages = page.totalPages,
      ),
    )
  }

  // A search stays useful without photos, so a failing preview lookup degrades to cards without
  // images instead of failing the request. An empty page is asked too, because the user has moved
  // on from their previous search and its pending fills must give way.
  private suspend fun previewsFor(taxonIds: List<TaxonId>, requesterKey: String): Map<String, TaxonPreviewDto> =
    taxonMediaPort.searchPreviews(taxonIds, requesterKey).fold(
      { error ->
        log.warn("previews unavailable for a taxon search, serving results without media: {}", error.message)
        emptyMap()
      },
      { it },
    )

  private fun Taxon.toSearchDtoOut(language: LanguagePreference, preview: TaxonPreviewDto?) = TaxonSearchDtoOut(
    id = id.value,
    scientificName = scientificName.canonical.value,
    scientificNameFull = scientificName.full.value,
    vernacularName = vernacularNames.displayNameIn(language)?.name?.value,
    classification = toClassificationDtoOut(),
    previewMedia = preview?.media,
    previewStatus = preview?.status ?: ObservationsAvailability.UNAVAILABLE,
  )
}
