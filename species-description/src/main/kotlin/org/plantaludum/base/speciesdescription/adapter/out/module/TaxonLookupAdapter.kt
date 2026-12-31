package org.plantaludum.base.speciesdescription.adapter.out.module

import arrow.core.Either
import arrow.core.left
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.TaxonLookupPort
import org.plantaludum.base.taxon.application.port.`in`.GetAcceptedTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.common.context.ModuleApiRegistry

internal class TaxonLookupAdapter : TaxonLookupPort {

    override suspend fun acceptedTaxaByCanonicalName(names: Collection<String>): Either<DescriptionFailure, Map<String, List<String>>> =
        guarded {
            ModuleApiRegistry.require(TaxonApi::class)
                .getAcceptedTaxaByCanonicalNames(GetAcceptedTaxaByCanonicalNamesQuery(names.toList()))
                .mapLeft { DescriptionFailure.Unavailable("The taxon referential failed: ${it.code}") }
                .map { event -> event.byName.mapValues { (_, taxa) -> taxa.map { it.id } } }
        }

    // A batch read leaves out the ids that are unknown or cannot be taxon ids, where the read
    // of one taxon answers an error for them.
    override suspend fun existing(taxonIds: Collection<String>): Either<DescriptionFailure, Set<String>> =
        guarded {
            ModuleApiRegistry.require(TaxonApi::class)
                .getTaxaWithIds(GetTaxaWithIdsQuery(taxonIds.toList()))
                .mapLeft { DescriptionFailure.Unavailable("The taxon referential failed: ${it.code}") }
                .map { event -> event.taxa.keys }
        }

    private suspend fun <T> guarded(call: suspend () -> Either<DescriptionFailure, T>): Either<DescriptionFailure, T> =
        try {
            call()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            DescriptionFailure.Unavailable("The taxon referential failed: ${ex.javaClass.simpleName}").left()
        }
}
