package org.plantaludum.base.feedback.config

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
@ComponentScan(basePackages = ["org.plantaludum.base.feedback"])
@ConfigurationPropertiesScan(basePackages = ["org.plantaludum.base.feedback"])
@Import(
  CommonConfig::class,
  FeedbackApiConfig::class,
)
class FeedbackModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting Feedback Module")
  }
}
