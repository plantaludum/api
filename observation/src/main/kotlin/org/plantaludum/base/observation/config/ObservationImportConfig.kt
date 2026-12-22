package org.plantaludum.base.observation.config

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import okhttp3.RequestBody
import okio.BufferedSink
import org.plantaludum.base.observation.adapter.out.config.GbifClientProperties
import org.plantaludum.base.observation.adapter.out.dwca.DwcaZipReader
import org.plantaludum.base.observation.adapter.out.gbif.GbifCallObservation
import org.plantaludum.base.observation.adapter.out.gbif.GbifDownloadAdapter
import org.plantaludum.base.observation.adapter.out.persistence.ObservationBulkLoader
import org.plantaludum.base.observation.application.port.`in`.CountGbifOccurrencesQuery
import org.plantaludum.base.observation.application.port.`in`.GetGbifDownloadQuery
import org.plantaludum.base.observation.application.port.`in`.ImportDwcaCommand
import org.plantaludum.base.observation.application.port.`in`.ObservationImportApi
import org.plantaludum.base.observation.application.port.`in`.RequestGbifDownloadCommand
import org.plantaludum.base.observation.application.port.`in`.SaveGbifDownloadCommand
import org.plantaludum.base.observation.application.port.out.DwcaSourcePort
import org.plantaludum.base.observation.application.port.out.GbifDownloadPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.ObservationBulkLoadPort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.application.workflows.GbifDownloadUseCase
import org.plantaludum.base.observation.application.workflows.ImportDwcaUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.plantaludum.gbif.sdk.GbifClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import javax.sql.DataSource

/** Wiring of the GBIF occurrence ingestion (`./ingest gbif`). */
@Configuration
class ObservationImportConfig {

  @Bean("enrichmentDownloadHttpClient", destroyMethod = "close")
  internal fun enrichmentDownloadHttpClient(): HttpClient = HttpClient(OkHttp) {
    followRedirects = false
    engine {
      config {
        retryOnConnectionFailure(false)
        followRedirects(false)
        followSslRedirects(false)
        addInterceptor { chain ->
          val request = chain.request()
          val body = request.body
          if (request.method != "POST" || body == null) {
            chain.proceed(request)
          } else {
            val oneShot = object : RequestBody() {
              override fun contentType() = body.contentType()
              override fun contentLength() = body.contentLength()
              override fun isOneShot() = true
              override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
            }
            chain.proceed(request.newBuilder().post(oneShot).build())
          }
        }
      }
    }
    install(GbifCallObservation)
    install(HttpTimeout) {
      connectTimeoutMillis = 5_000
      socketTimeoutMillis = 60_000
      requestTimeoutMillis = 30 * 60 * 1_000L
    }
  }

  @Bean
  internal fun dwcaSourcePort(properties: TaxonObservationsEnrichmentProperties): DwcaZipReader = DwcaZipReader(properties.maxExpandedBytes)

  @Bean
  internal fun observationBulkLoadPort(dataSource: DataSource): ObservationBulkLoadPort = ObservationBulkLoader(dataSource)

  @Bean
  internal fun gbifDownloadPort(
    @Qualifier("gbifClient") gbifClient: GbifClient,
    clientProperties: GbifClientProperties,
    ingestProperties: ObservationIngestProperties,
    @Qualifier("enrichmentDownloadHttpClient") enrichmentDownloadHttpClient: HttpClient,
    enrichmentProperties: TaxonObservationsEnrichmentProperties,
  ): GbifDownloadAdapter = GbifDownloadAdapter(
    gbifClient, clientProperties.baseUrl, ingestProperties.username, ingestProperties.password, enrichmentDownloadHttpClient,
    enrichmentProperties.maxCompressedBytes, enrichmentProperties.maxExpandedBytes,
  )

  @Bean
  internal fun observationImportApiRegistration(
    dwcaSourcePort: DwcaSourcePort,
    observationBulkLoadPort: ObservationBulkLoadPort,
    taxonResolutionPort: TaxonResolutionPort,
    gbifDownloadPort: GbifDownloadPort,
    clientProperties: GbifClientProperties,
    ingestProperties: ObservationIngestProperties,
  ): ModuleApiRegistration<ObservationImportApi> {
    val importDwca = ImportDwcaUseCase(dwcaSourcePort, observationBulkLoadPort, taxonResolutionPort)
    val downloads = GbifDownloadUseCase(
      downloads = gbifDownloadPort,
      filter = GbifOccurrenceFilter(
        datasetKey = ingestProperties.datasetKey,
        rootTaxonKey = ingestProperties.rootTaxonKey,
        checklistKey = clientProperties.checklistKey,
        licenses = ingestProperties.licenses,
      ),
      maxRecords = ingestProperties.maxRecords,
    )
    return ModuleApiRegistry.register(ObservationImportApi::class, object : ObservationImportApi {
      override suspend fun countGbifOccurrences(query: CountGbifOccurrencesQuery) = downloads.count()
      override suspend fun requestGbifDownload(command: RequestGbifDownloadCommand) = downloads.request(command)
      override suspend fun getGbifDownload(query: GetGbifDownloadQuery) = downloads.status(query)
      override suspend fun saveGbifDownload(command: SaveGbifDownloadCommand) = downloads.save(command)
      override suspend fun importDwca(command: ImportDwcaCommand) = importDwca.execute(command)
    })
  }
}
