package org.plantaludum.base.server

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.boot.Banner
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder

/**
 * The level of the `org.plantaludum` loggers that the shipped configuration gives to each way
 * of starting the jar. An empty context is enough: only the configuration files are read.
 */
class ProdProfileLoggingTest {

  private class Empty

  // The shipped files, not the application.yml of the test classpath. The profiles are given
  // as the image gives them: `prod` comes from the environment, so it is the last one.
  private fun levelWith(vararg profiles: String): String? =
    SpringApplicationBuilder(Empty::class.java)
      .web(WebApplicationType.NONE)
      .bannerMode(Banner.Mode.OFF)
      .run(
        "--spring.config.location=file:src/main/resources/",
        "--spring.profiles.active=${profiles.joinToString(",")}",
        "--logging.config=classpath:logback-test.xml",
      )
      .use { it.environment.getProperty("logging.level.org.plantaludum") }

  @Test
  fun `a server started from the sources logs at DEBUG`() {
    levelWith("dev") shouldBe "DEBUG"
  }

  @Test
  fun `the production server logs at INFO`() {
    levelWith("prod") shouldBe "INFO"
  }

  @Test
  fun `a quiet command stays quiet in production`() {
    levelWith("cli", "cli-quiet", "prod") shouldBe "WARN"
  }

  @Test
  fun `a verbose command logs at INFO in production`() {
    levelWith("cli", "prod") shouldBe "INFO"
  }
}
