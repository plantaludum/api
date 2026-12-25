package org.plantaludum.base.user.config

import org.plantaludum.base.user.adapter.out.process.ProcessAvatarGenerator
import org.plantaludum.base.user.application.port.out.UserAvatarPort
import org.plantaludum.base.user.application.workflows.EnsureUserAvatar
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * With generation on, the generator is asked for its style version while the context starts, and
 * a generator that does not answer fails the startup. A missing binary is a packaging mistake:
 * with a warning only, it would show as accounts without avatars and nothing else.
 */
@Configuration
class UserAvatarConfig {

    private val log = structuredLogger(UserAvatarConfig::class)

    @Bean
    internal fun ensureUserAvatar(properties: AvatarProperties, userAvatarPort: UserAvatarPort): EnsureUserAvatar {
        if (!properties.enabled) {
            log.atInfo { message = "Avatar generation is switched off: only the stored avatars are served" }
            return EnsureUserAvatar(userAvatarPort, generator = null)
        }
        val generator = ProcessAvatarGenerator.start(
            generatorPath = properties.generatorPath,
            timeout = properties.timeout,
            maxConcurrent = properties.maxConcurrent,
            pathProperty = AvatarProperties.GENERATOR_PATH_PROPERTY,
        )
        log.atInfo {
            message = "Avatar generation is on"
            fields("avatar.style_version" to generator.styleVersion)
        }
        return EnsureUserAvatar(userAvatarPort, generator)
    }
}
