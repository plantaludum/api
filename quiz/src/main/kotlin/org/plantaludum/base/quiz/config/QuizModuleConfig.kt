package org.plantaludum.base.quiz.config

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
@ComponentScan(basePackages = ["org.plantaludum.base.quiz"])
@ConfigurationPropertiesScan(basePackages = ["org.plantaludum.base.quiz"])
@Import(
  CommonConfig::class,
  QuizApiConfig::class
)
class QuizModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting Quiz Module")
  }
}
