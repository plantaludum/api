package org.plantaludum.base.speciesdescription.application.port.out

import arrow.core.Either

/** What the description module asks the taxon referential. */
internal interface TaxonLookupPort {
    /**
     * The ids of the accepted taxa, of any rank, that have each canonical name. A name without
     * accepted taxon has an empty list or is absent.
     */
    suspend fun acceptedTaxaByCanonicalName(names: Collection<String>): Either<DescriptionFailure, Map<String, List<String>>>

    /** The ids of [taxonIds] that are taxa of the referential. */
    suspend fun existing(taxonIds: Collection<String>): Either<DescriptionFailure, Set<String>>
}
