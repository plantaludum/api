package org.plantaludum.base.observation.adapter.out.module

import org.plantaludum.base.observation.application.port.`in`.GetCachedImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetImagesForTaxonQuery
import org.plantaludum.base.observation.application.port.`in`.DrawPhotosForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetObservationsForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetPreviewImagesForTaxaQuery
import org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.IngestObservationsForTaxonCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.common.context.ModuleApiRegistry

class LocalObservationApi : ObservationApi {
  override suspend fun ingestObservationsForTaxon(command: IngestObservationsForTaxonCommand) =
    ModuleApiRegistry.require(ObservationApi::class).ingestObservationsForTaxon(command)

  override suspend fun getImagesForTaxon(query: GetImagesForTaxonQuery) =
    ModuleApiRegistry.require(ObservationApi::class).getImagesForTaxon(query)

  override suspend fun getPreviewImagesForTaxa(query: GetPreviewImagesForTaxaQuery) =
    ModuleApiRegistry.require(ObservationApi::class).getPreviewImagesForTaxa(query)

  override suspend fun refreshTaxonMedia(command: RefreshTaxonMediaCommand) =
    ModuleApiRegistry.require(ObservationApi::class).refreshTaxonMedia(command)

  override suspend fun getObservationsForTaxa(query: GetObservationsForTaxaQuery) =
    ModuleApiRegistry.require(ObservationApi::class).getObservationsForTaxa(query)

  override suspend fun getCachedImagesForTaxa(query: GetCachedImagesForTaxaQuery) =
    ModuleApiRegistry.require(ObservationApi::class).getCachedImagesForTaxa(query)

  override suspend fun drawPhotosForTaxa(query: DrawPhotosForTaxaQuery) =
    ModuleApiRegistry.require(ObservationApi::class).drawPhotosForTaxa(query)

  override suspend fun getSearchPreviews(query: GetSearchPreviewsQuery) =
    ModuleApiRegistry.require(ObservationApi::class).getSearchPreviews(query)
}
