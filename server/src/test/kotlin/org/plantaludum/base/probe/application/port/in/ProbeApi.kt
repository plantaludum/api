package org.plantaludum.base.probe.application.port.`in`

import arrow.core.Either
import arrow.core.right
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.fields
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

const val PROBE_LOGGER = "observability.probe"
const val PROBE_PATH = "/api/test/observability/probe"

private val log = KotlinLogging.logger(PROBE_LOGGER)

/**
 * A module API in a module package of its own, so that the tests follow one request through the
 * same path as a real one: `suspend` controller, module API registry, use case, then a query on
 * an input/output thread as the persistence adapters do.
 */
interface ProbeApi {
  suspend fun probe(): Either<ApplicationError, Int>
}

@RestController
class ProbeController {

  @GetMapping(PROBE_PATH)
  suspend fun probe(): Int {
    log.info { "controller before" }
    val answer = ModuleApiRegistry.require(ProbeApi::class).probe()
    log.info { "controller after" }
    return answer.getOrNull() ?: -1
  }
}

@TestConfiguration
class ProbeConfig {

  @Bean
  fun probeController() = ProbeController()

  @Bean
  fun probeApi(jdbc: JdbcTemplate): ModuleApiRegistration<ProbeApi> =
    ModuleApiRegistry.register(ProbeApi::class, object : ProbeApi {
      override suspend fun probe(): Either<ApplicationError, Int> {
        log.info { "use case" }
        val one = withContextIO {
          delay(5)
          val value = jdbc.queryForObject("select 1", Int::class.java)!!
          log.atInfo {
            message = "persistence"
            fields("probe.value" to value)
          }
          value
        }
        return one.right()
      }
    })
}
