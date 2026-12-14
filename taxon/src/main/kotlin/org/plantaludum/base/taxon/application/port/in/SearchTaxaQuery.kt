package org.plantaludum.base.taxon.application.port.`in`

import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

/**
 * Most taxon ids a search may exclude. It mirrors `MAX_SPECIES` of the quiz domain, because the
 * client excludes the species already in its quiz draft. The two modules cannot share the
 * constant, so both values must change together.
 */
internal const val MAX_EXCLUDED_TAXA = 10

/**
 * Searches registered taxa by name. [excludedTaxonIds] are removed before pagination, so
 * `totalElements` counts what remains.
 *
 * [requesterKey] identifies the user who searches, for the order of the image fills. Without
 * [includePreview] no image is read and no fill is asked.
 */
internal data class SearchTaxaQuery(
    val term: String,
  val requesterKey: String,
    val excludedTaxonIds: Set<String> = emptySet(),
    val page: PageQuery = PageQuery(),
  val language: LanguagePreference = LanguagePreference.DEFAULT,
  val includePreview: Boolean = true,
) : Query

internal data class TaxaSearchedEvent(
    val result: TaxonSearchPageDtoOut,
) : AppEvent()
