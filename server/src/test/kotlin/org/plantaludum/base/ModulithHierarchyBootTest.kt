package org.plantaludum.base

import assertk.assertThat
import assertk.assertions.isNotNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.plantaludum.base.feed.application.port.`in`.FeedApi
import org.plantaludum.base.observation.application.port.`in`.ObservationApi
import org.plantaludum.base.quiz.application.port.`in`.QuizApi
import org.plantaludum.base.server.PlantaludumApplication
import org.plantaludum.base.server.config.ServerConfig
import org.plantaludum.base.taxon.application.port.`in`.TaxonApi
import org.plantaludum.base.test.FakeSecurityConfig
import org.plantaludum.base.test.TestPostgres
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.testcontainers.containers.PostgreSQLContainer

class ModulithHierarchyBootTest {

  companion object {
    // This test boots the context itself (no @SpringBootTest), so there is no
    // @DynamicPropertySource: the datasource is passed as command-line arguments instead.
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = TestPostgres.start()

    @JvmStatic
    @BeforeAll
    fun migrate() {
      TestPostgres.migrate(postgres)
    }
  }

  @Test
  fun `real modular hierarchy boots with local api proxies`() {
    var parent: ConfigurableApplicationContext? = null

    try {
      val builder = SpringApplicationBuilder()
        .parent(PlantaludumApplication::class.java, ServerConfig::class.java, FakeSecurityConfig::class.java)
        .properties("server.port=0")
        .web(WebApplicationType.SERVLET)

      parent = builder.run(*TestPostgres.datasourceArguments(postgres))
//      builder
//        .child(org.plantaludum.base.user.config.UserModuleConfig::class.java)
//          .properties("spring.config.name=user")
//          .web(WebApplicationType.NONE)
//        .run()

      // ServerConfig imports every bounded context, so resolving the cross-module contract of each
      // module proves the hierarchy assembled (these were the "local api proxies": LocalTaxonApi,
      // LocalQuizApi, ...). The previous assertion targeted a UserDetailsService bean, which no
      // longer exists anywhere in the application: it was a leftover from the JWT-filter design.
      val context = checkNotNull(parent)
      listOf(
        TaxonApi::class.java,
        QuizApi::class.java,
        ObservationApi::class.java,
        FeedApi::class.java,
      ).forEach { api -> assertThat(context.getBean(api)).isNotNull() }
    } finally {
      parent?.close()
    }
  }
}
