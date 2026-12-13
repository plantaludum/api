package org.plantaludum.base.observation.adapter.out.module

import org.plantaludum.base.observation.application.port.`in`.CountGbifOccurrencesQuery
import org.plantaludum.base.observation.application.port.`in`.GetGbifDownloadQuery
import org.plantaludum.base.observation.application.port.`in`.ImportDwcaCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationImportApi
import org.plantaludum.base.observation.application.port.`in`.RequestGbifDownloadCommand
import org.plantaludum.base.observation.application.port.`in`.SaveGbifDownloadCommand
import org.plantaludum.common.context.ModuleApiRegistry

class LocalObservationImportApi : ObservationImportApi {
  override suspend fun countGbifOccurrences(query: CountGbifOccurrencesQuery) =
    ModuleApiRegistry.require(ObservationImportApi::class).countGbifOccurrences(query)

  override suspend fun requestGbifDownload(command: RequestGbifDownloadCommand) =
    ModuleApiRegistry.require(ObservationImportApi::class).requestGbifDownload(command)

  override suspend fun getGbifDownload(query: GetGbifDownloadQuery) =
    ModuleApiRegistry.require(ObservationImportApi::class).getGbifDownload(query)

  override suspend fun saveGbifDownload(command: SaveGbifDownloadCommand) =
    ModuleApiRegistry.require(ObservationImportApi::class).saveGbifDownload(command)

  override suspend fun importDwca(command: ImportDwcaCommand) =
    ModuleApiRegistry.require(ObservationImportApi::class).importDwca(command)
}
