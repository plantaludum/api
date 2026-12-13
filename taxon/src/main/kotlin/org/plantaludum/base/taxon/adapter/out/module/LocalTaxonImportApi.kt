package org.plantaludum.base.taxon.adapter.out.module

import org.plantaludum.base.taxon.application.port.`in`.ImportColdpCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonImportApi
import org.plantaludum.common.context.ModuleApiRegistry

class LocalTaxonImportApi : TaxonImportApi {
  override suspend fun importColdp(command: ImportColdpCommand) =
    ModuleApiRegistry.require(TaxonImportApi::class).importColdp(command)
}
