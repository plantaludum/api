package org.plantaludum.base.taxon.config

import io.ktor.client.plugins.HttpTimeout
import org.plantaludum.base.taxon.adapter.out.gbif.GbifVernacularNameClientAdapter
import org.plantaludum.gbif.sdk.GbifClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@ConfigurationProperties(prefix = "taxon.gbif")
class TaxonGbifProperties(
  val baseUrl: String = GbifClient.PROD_BASE_URL,
  val connectTimeoutMillis: Long = 5_000,
  val requestTimeoutMillis: Long = 15_000,
)

/**
 * The taxon module's own [GbifClient] for its `adapter.out.gbif` ACL. Each bounded context owns its
 * client (the observation module has its own): sharing one would make `taxon` depend on another
 * context's bean, and moving it to `common` would impose GBIF on every module. The bean is named
 * `taxonGbifClient` and qualified wherever injected so the two same-typed clients never collide.
 * It owns a Ktor client and connection pool, so it stays a singleton and closes on shutdown.
 */
@Configuration
class TaxonGbifConfig {

  @Bean(name = ["taxonGbifClient"], destroyMethod = "close")
  fun taxonGbifClient(properties: TaxonGbifProperties): GbifClient =
    GbifClient(baseUrl = properties.baseUrl) {
      install(HttpTimeout) {
        connectTimeoutMillis = properties.connectTimeoutMillis
        requestTimeoutMillis = properties.requestTimeoutMillis
      }
    }

  @Bean
  internal fun gbifVernacularNameClientAdapter(
    @Qualifier("taxonGbifClient") gbifClient: GbifClient,
  ): GbifVernacularNameClientAdapter = GbifVernacularNameClientAdapter(gbifClient)
}
