package org.plantaludum.base.observation.adapter.out.config

import io.ktor.client.plugins.HttpTimeout
import org.plantaludum.base.observation.adapter.out.gbif.GbifOccurrenceClientAdapter
import org.plantaludum.gbif.sdk.GbifClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@ConfigurationProperties(prefix = "observation.gbif")
class GbifClientProperties(
  val baseUrl: String = GbifClient.PROD_BASE_URL,
  val connectTimeoutMillis: Long = 5_000,
  val requestTimeoutMillis: Long = 15_000,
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
      install(HttpTimeout) {
        connectTimeoutMillis = properties.connectTimeoutMillis
        requestTimeoutMillis = properties.requestTimeoutMillis
      }
    }

  @Bean
  internal fun gbifOccurrenceClientAdapter(
    // Qualified by name: the taxon module registers its own same-typed client, and resolving by
    // parameter name alone would depend on Kotlin parameter metadata being available.
    @Qualifier("gbifClient") gbifClient: GbifClient,
  ): GbifOccurrenceClientAdapter = GbifOccurrenceClientAdapter(gbifClient)
}
