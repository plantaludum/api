package org.plantaludum.base.speciesdescription.config

import org.plantaludum.common.config.CommonConfig
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import

@Configuration
@EnableAutoConfiguration
@ComponentScan(basePackages = ["org.plantaludum.base.speciesdescription"])
@Import(
  CommonConfig::class,
  SpeciesDescriptionApiConfig::class,
)
class SpeciesDescriptionModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting Species Description Module")
  }
}
