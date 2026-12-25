package org.plantaludum.base.observation.adapter.out.config

import io.ktor.client.plugins.HttpTimeout
import org.plantaludum.base.observation.adapter.out.gbif.GbifCallObservation
import org.plantaludum.base.observation.adapter.out.gbif.GbifDatasetRegistryAdapter
import org.plantaludum.base.observation.adapter.out.gbif.GbifOccurrenceClientAdapter
import org.plantaludum.gbif.sdk.GbifClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@ConfigurationProperties(prefix = "observation.gbif")
class GbifClientProperties(
  val baseUrl: String = GbifClient.PROD_BASE_URL,
  /**
   * GBIF dataset key of the checklist the taxon ids belong to: the Catalogue of Life. GBIF reads
   * a `taxonKey` in this checklist only when the key is sent; without it, GBIF falls back to its
   * obsolete backbone and finds nothing for a Catalogue of Life id.
   */
  val checklistKey: String = CATALOGUE_OF_LIFE_CHECKLIST,
  val connectTimeoutMillis: Long = 5_000,
  val requestTimeoutMillis: Long = 15_000,
  val socketTimeoutMillis: Long = 10_000,
)

/**
 * Single shared [GbifClient] for the module's outbound GBIF ACL
 * (`adapter.out.gbif`). The client owns a Ktor [io.ktor.client.HttpClient] and
 * its connection pool, so it must stay a singleton and be closed on shutdown
 * rather than instantiated per call.
 */
@Configuration
class GbifClientConfig {

  @Bean(destroyMethod = "close")
  fun gbifClient(properties: GbifClientProperties): GbifClient =
    GbifClient(baseUrl = properties.baseUrl) {
      install(GbifCallObservation)
      install(HttpTimeout) {
        connectTimeoutMillis = properties.connectTimeoutMillis
        requestTimeoutMillis = properties.requestTimeoutMillis
        socketTimeoutMillis = properties.socketTimeoutMillis
      }
    }

  @Bean
  internal fun gbifOccurrenceClientAdapter(
    // Qualified by name so that injection does not depend on there being a single GbifClient bean
    // in the composed application context.
    @Qualifier("gbifClient") gbifClient: GbifClient,
    properties: GbifClientProperties,
  ): GbifOccurrenceClientAdapter = GbifOccurrenceClientAdapter(gbifClient, properties.checklistKey, properties.baseUrl)

  @Bean
  internal fun gbifDatasetRegistryAdapter(@Qualifier("gbifClient") gbifClient: GbifClient): GbifDatasetRegistryAdapter =
    GbifDatasetRegistryAdapter(gbifClient)
}

/** GBIF dataset key of the Catalogue of Life checklist. */
const val CATALOGUE_OF_LIFE_CHECKLIST = "7ddf754f-d193-4cc9-b351-99906754a03b"
