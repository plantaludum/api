package org.plantaludum.base

import assertk.assertThat
import assertk.assertions.isNotNull
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.server.config.ServerConfig
import org.junit.jupiter.api.Test
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext

class ModulithHierarchyBootTest {

  @Test
  fun `real modular hierarchy boots with local api proxies`() {
    var parent: ConfigurableApplicationContext? = null

    try {
      val builder = SpringApplicationBuilder()
        .parent(PlantaludumApplication::class.java, ServerConfig::class.java)
        .properties("server.port=0")
        .web(WebApplicationType.SERVLET)

      parent = builder.run()
//      builder
//        .child(org.plantaludum.base.user.config.UserModuleConfig::class.java)
//          .properties("spring.config.name=user")
//          .web(WebApplicationType.NONE)
//        .run()

//      assertThat(parent.getBean(SystemFindUserByEmailApi::class.java)).isNotNull()
      assertThat(parent.getBean(org.springframework.security.core.userdetails.UserDetailsService::class.java)).isNotNull()
    } finally {
      parent?.close()
    }
  }
}
