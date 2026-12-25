package org.plantaludum.base.user.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Generation of the account avatars by the program described in `docs/avatar-generator.md`.
 * With [enabled] true, the module refuses to start when the program at [generatorPath] does not
 * answer. With [enabled] false, nothing is run: the stored avatars are still served and an
 * account without one has no avatar.
 */
@ConfigurationProperties("plantaludum.user.avatar")
data class AvatarProperties(
    val enabled: Boolean = true,
    /** Path of the binary. It comes from `AVATAR_GENERATOR_PATH`. */
    val generatorPath: String = "",
    /** Maximum duration of one run. The process is destroyed when it takes longer. */
    val timeout: Duration = Duration.ofSeconds(5),
    /** Number of processes allowed at the same time. */
    val maxConcurrent: Int = 4,
) {
    companion object {
        const val GENERATOR_PATH_PROPERTY = "plantaludum.user.avatar.generator-path"
    }
}
