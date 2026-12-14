package org.plantaludum.base.taxon.application.port.out

import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.domain.TaxonSearchTerm
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.types.LanguagePreference

internal data class TaxonSearchCriteria(
    val term: TaxonSearchTerm,
    val excludedIds: Set<TaxonId>,
    val page: PageQuery,
    val language: LanguagePreference = LanguagePreference.DEFAULT,
)
