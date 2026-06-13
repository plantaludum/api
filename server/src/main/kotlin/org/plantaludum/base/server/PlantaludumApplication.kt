package org.plantaludum.base.server

import org.plantaludum.base.server.config.ServerConfig
import org.springframework.boot.WebApplicationType
import org.springframework.boot.actuate.autoconfigure.endpoint.jmx.JmxEndpointAutoConfiguration
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.autoconfigure.jmx.JmxAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder

@SpringBootApplication(
  scanBasePackages = ["org.plantaludum.base.server"],
  exclude = [JmxAutoConfiguration::class, JmxEndpointAutoConfiguration::class]
)
class PlantaludumApplication

fun main(args: Array<String>) {
  val parent = SpringApplicationBuilder()
    .parent(PlantaludumApplication::class.java, ServerConfig::class.java)
    .web(WebApplicationType.SERVLET)

  parent.run(*args)
}

