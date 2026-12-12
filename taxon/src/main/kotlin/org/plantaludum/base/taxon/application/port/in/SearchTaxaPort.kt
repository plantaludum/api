package org.plantaludum.base.taxon.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError

/**
 * Taxon name search, served by the web adapter of this module only. It is not part of
 * `TaxonApi` because no other module consumes it.
 */
internal interface SearchTaxaPort {
    suspend fun searchTaxa(query: SearchTaxaQuery): Either<ApplicationError, TaxaSearchedEvent>
}
