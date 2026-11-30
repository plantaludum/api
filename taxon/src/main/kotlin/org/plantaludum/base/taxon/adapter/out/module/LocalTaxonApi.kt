package org.plantaludum.base.taxon.adapter.out.module

import org.plantaludum.base.taxon.application.port.`in`.GetTaxaWithIdsQuery
import org.plantaludum.base.taxon.application.port.`in`.GetTaxonWithIdQuery
import org.plantaludum.base.taxon.application.port.`in`.RefreshTaxonVernacularNameCommand
import org.plantaludum.base.taxon.application.port.`in`.RegisterTaxonCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.common.context.ModuleApiRegistry

class LocalTaxonApi : TaxonApi {
  override suspend fun getTaxonWithId(query: GetTaxonWithIdQuery) =
    ModuleApiRegistry.require(TaxonApi::class).getTaxonWithId(query)

  override suspend fun getTaxaWithIds(query: GetTaxaWithIdsQuery) =
    ModuleApiRegistry.require(TaxonApi::class).getTaxaWithIds(query)

  override suspend fun registerTaxon(command: RegisterTaxonCommand) =
    ModuleApiRegistry.require(TaxonApi::class).registerTaxon(command)

  override suspend fun refreshTaxonVernacularName(command: RefreshTaxonVernacularNameCommand) =
    ModuleApiRegistry.require(TaxonApi::class).refreshTaxonVernacularName(command)
}
