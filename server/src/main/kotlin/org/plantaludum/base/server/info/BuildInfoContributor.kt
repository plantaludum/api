package org.plantaludum.base.server.info

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.actuate.info.Info
import org.springframework.boot.actuate.info.InfoContributor
import org.springframework.stereotype.Component

/**
 * The only content of `GET /actuator/info`: the version and the commit of the running build.
 * The image sets both values. A build started from the sources has none, and answers `unknown`.
 *
 * The route is public, so it must stay limited to these two values: the default contributors
 * are turned off in `application.yml`.
 */
@Component
class BuildInfoContributor(
    @Value("\${plantaludum.build.version}") private val version: String,
    @Value("\${plantaludum.build.commit}") private val commit: String,
) : InfoContributor {

    override fun contribute(builder: Info.Builder) {
        builder.withDetail("build", mapOf("version" to version, "commit" to commit))
    }
}
