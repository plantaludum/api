package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.workflow.WorkflowError

internal interface FindTaxonPort {
    // Returned taxa carry their vernacular names in the languages of `language` only.
    suspend fun findById(id: TaxonId, language: LanguagePreference = LanguagePreference.DEFAULT): Either<WorkflowError, Taxon?>
    suspend fun findByIds(ids: List<TaxonId>, language: LanguagePreference = LanguagePreference.DEFAULT): Either<WorkflowError, List<Taxon>>

    /**
     * Every vernacular name of the taxon [id], in every language, without the names of
     * undetermined language and in no particular order. Empty for an unknown taxon.
     */
    suspend fun findVernacularNames(id: TaxonId): Either<WorkflowError, List<VernacularName>>

    /**
     * Species matching the term, by words or fragments and ignoring case and accents, on the
     * canonical name and the names in the languages of the criteria. Best matches first.
     */
    suspend fun search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>>

    /** Accepted species whose canonical name is exactly one of [names]. */
    suspend fun findSpeciesByCanonicalNames(names: Collection<String>): Either<WorkflowError, List<Taxon>>

    /** Accepted taxa of any rank whose canonical name is exactly one of [names]. */
    suspend fun findAcceptedByCanonicalNames(names: Collection<String>): Either<WorkflowError, List<Taxon>>

    /**
     * The species of each known taxon of [ids], walking up `parent_id`. Unknown ids are absent; the
     * value is null when no ancestor of rank species is in the referential.
     */
    suspend fun resolveSpecies(ids: Collection<TaxonId>): Either<WorkflowError, Map<TaxonId, TaxonId?>>
}
