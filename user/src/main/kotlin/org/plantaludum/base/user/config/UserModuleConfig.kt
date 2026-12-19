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
 * Keycloak is the source of truth for *identity*: `user` translates an already-verified JWT into
 * domain/DTO shapes and gates endpoints by role (see `docs/roles-and-permissions.md`). It also
 * owns the User bounded context's *social* data — friendships and blocks — with its own
 * persistence and workflows (see the `user-relationships` spec in the OpenSpec store).
 */
@Configuration
@EnableAutoConfiguration
@EnableConfigurationProperties
@ComponentScan(basePackages = ["org.plantaludum.base.user"])
@ConfigurationPropertiesScan(basePackages = ["org.plantaludum.base.user"])
@Import(
  CommonConfig::class,
  UserApiConfig::class,
)
class UserModuleConfig {
  val logger by LoggerDelegate()

  init {
    logger.info("Starting User Module")
  }

}
