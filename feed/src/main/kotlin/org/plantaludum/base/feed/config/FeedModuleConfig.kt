package org.plantaludum.base.feed.config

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
@ComponentScan(basePackages = ["org.plantaludum.base.feed"])
@ConfigurationPropertiesScan(basePackages = ["org.plantaludum.base.feed"])
@Import(
  CommonConfig::class,
  FeedApiConfig::class
)
class FeedModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting Feed Module")
  }
}
