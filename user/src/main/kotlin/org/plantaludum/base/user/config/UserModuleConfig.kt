package org.plantaludum.base.user.config

import org.plantaludum.common.config.CommonConfig
import org.plantaludum.common.logging.LoggerDelegate
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import

/**
 * This module deliberately has no workflows, persistence, or outbound ports. Keycloak is the
 * source of truth for identity; `user` only translates an already-verified JWT into
 * domain/DTO shapes and gates endpoints by role. See `docs/roles-and-permissions.md`.
 */
@Configuration
@EnableAutoConfiguration
@EnableConfigurationProperties
@ComponentScan(basePackages = ["org.plantaludum.base.user"])
@ConfigurationPropertiesScan(basePackages = ["org.plantaludum.base.user"])
@Import(
  CommonConfig::class,
)
class UserModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting User Module")
  }

}
