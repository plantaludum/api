package org.plantaludum.base.server.config

import org.plantaludum.base.taxon.config.TaxonModuleConfig
import org.plantaludum.base.user.config.UserModuleConfig
import org.plantaludum.common.config.CommonConfig
import org.plantaludum.gbif.sdk.GbifClient
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import

@Configuration
@Import(
  CommonConfig::class,
  UserModuleConfig::class,
  TaxonModuleConfig::class
)
class ServerConfig {

//  @Bean
//  fun gbifClient() = GbifClient()
}
