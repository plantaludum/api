package org.plantaludum.base.taxon.config

import org.plantaludum.common.config.CommonConfig
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import

@Configuration
@EnableAutoConfiguration
@EnableConfigurationProperties
@ComponentScan(basePackages = ["org.plantaludum.base.taxon"])
@ConfigurationPropertiesScan(basePackages = ["org.plantaludum.base.taxon"])
@Import(
  CommonConfig::class,
  TaxonApiConfig::class
)
class TaxonModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting Taxon Module")
  }
}
