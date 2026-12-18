package org.plantaludum.base.observation.adapter.out.module

import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonObservationsEnrichmentApi
import org.plantaludum.common.context.ModuleApiRegistry

internal class LocalTaxonObservationsEnrichmentApi : TaxonObservationsEnrichmentApi {
    override suspend fun accept(command: TaxonObservationsEnrichmentCommand) =
        ModuleApiRegistry.require(TaxonObservationsEnrichmentApi::class).accept(command)
}
