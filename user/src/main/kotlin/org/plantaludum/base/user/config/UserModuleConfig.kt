package org.plantaludum.base.user.config

import org.plantaludum.base.user.adapter.`in`.keycloak.KeycloackJwtAuthenticationConverter
import org.plantaludum.common.config.CommonConfig
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import

@Configuration
@EnableAutoConfiguration
@EnableConfigurationProperties
@ComponentScan(basePackages = ["org.plantaludum.base.user"])
@ConfigurationPropertiesScan(basePackages = ["org.plantaludum.base.user"])
@Import(
  CommonConfig::class,
  UserApiConfig::class
)
class UserModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting User Module")
  }

}
