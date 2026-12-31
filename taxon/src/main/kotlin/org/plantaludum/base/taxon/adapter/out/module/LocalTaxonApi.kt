package org.plantaludum.base.taxon.adapter.out.module

import org.plantaludum.base.taxon.application.port.`in`.GetAcceptedTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaByCanonicalNamesQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.ResolveObservationTaxaQuery
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.common.context.ModuleApiRegistry

class LocalTaxonApi : TaxonApi {
  override suspend fun getTaxonWithId(query: GetTaxonWithIdQuery) =
    ModuleApiRegistry.require(TaxonApi::class).getTaxonWithId(query)

  override suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery) =
    ModuleApiRegistry.require(TaxonApi::class).getTaxaWithIds(query)

  override suspend fun getTaxaByCanonicalNames(query: GetTaxaByCanonicalNamesQuery) =
    ModuleApiRegistry.require(TaxonApi::class).getTaxaByCanonicalNames(query)

  override suspend fun getAcceptedTaxaByCanonicalNames(query: GetAcceptedTaxaByCanonicalNamesQuery) =
    ModuleApiRegistry.require(TaxonApi::class).getAcceptedTaxaByCanonicalNames(query)

  override suspend fun resolveObservationTaxa(query: ResolveObservationTaxaQuery) =
    ModuleApiRegistry.require(TaxonApi::class).resolveObservationTaxa(query)
}
