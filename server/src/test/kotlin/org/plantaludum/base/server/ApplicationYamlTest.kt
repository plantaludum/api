package org.plantaludum.base.server

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import org.junit.jupiter.api.Test
import org.plantaludum.base.server.ratelimit.ClientAddressRateLimit
import org.plantaludum.base.server.ratelimit.TaxonPhotosRateLimitProperties
import org.plantaludum.base.server.ratelimit.TaxonReadRateLimitProperties
import org.plantaludum.base.server.ratelimit.TaxonVernacularNamesRateLimitProperties
import org.springframework.core.io.FileSystemResource
import org.yaml.snakeyaml.Yaml
import java.time.Duration

/**
 * Guards the YAML layout of the shipped `application.yml`.
 *
 * A misplaced top-level block (for example inserting `observation:` between `spring.liquibase`
 * and `spring.security`) silently detaches `security:` from `spring:`, and the application then
 * fails at startup with "No qualifying bean of type JwtDecoder". Test contexts inject a fake
 * decoder, so only this direct read catches it.
 */
class ApplicationYamlTest {

  // `server/src/test/resources/application.yml` shadows the shipped file on the classpath, hence
  // the explicit file path (surefire runs with the module directory as working directory).
  private val root: Map<String, Any?> = FileSystemResource("src/main/resources/application.yml")
    .inputStream
    .use { Yaml().load(it) }

  @Suppress("UNCHECKED_CAST")
  private fun Map<String, Any?>.child(key: String): Map<String, Any?> =
    get(key) as? Map<String, Any?> ?: error("missing YAML block: $key")

  @Test
  fun `security stays nested under spring`() {
    val jwt = root.child("spring")
      .child("security")
      .child("oauth2")
      .child("resourceserver")
      .child("jwt")

    assertThat(jwt["issuer-uri"]).isEqualTo("http://localhost:8095/realms/plantaludum")
    assertThat(root.containsKey("security")).isFalse()
  }

  @Test
  fun `the avatar generator path comes from the environment`() {
    val avatar = root.child("plantaludum").child("user").child("avatar")

    assertThat(avatar["enabled"]).isEqualTo(true)
    assertThat(avatar["generator-path"]).isEqualTo("\${AVATAR_GENERATOR_PATH:}")
  }

  @Test
  fun `enrichment defaults are declared at top level`() {
    val media = root.child("observation").child("enrichment").child("media")
    assertThat(media["guard-ttl"]).isEqualTo("30d")
    assertThat(media["failed-retry-ttl"]).isEqualTo("1h")
    assertThat(media["max-observations-per-taxon"]).isEqualTo(10)

    assertThat(media["gbif-min-interval"]).isEqualTo("350ms")
    assertThat(media["breaker-failures"]).isEqualTo(3)
    assertThat(media["breaker-cooldown"]).isEqualTo("60s")

    val detail = root.child("observation").child("enrichment").child("detail")
    assertThat(detail["enabled"]).isEqualTo(false)

    val search = root.child("observation").child("enrichment").child("search")
    assertThat(search["enabled"]).isEqualTo(true)

    val photos = root.child("observation").child("enrichment").child("photos")
    assertThat(photos["enabled"]).isEqualTo(true)
    assertThat(photos["top-up-below"]).isEqualTo(20)
    assertThat(photos["wait-budget"]).isEqualTo("4s")

    assertThat(root.containsKey("taxon")).isFalse()
  }

  @Test
  fun `the Linear values of the feedback forwarding come from the environment, empty by default`() {
    val linear = root.child("plantaludum").child("feedback").child("linear")
    val values = (linear - "label-ids").values + linear.child("label-ids").values

    assertThat(values.size).isEqualTo(9)
    values.forEach { value ->
      assertThat(Regex("\\$\\{LINEAR_FEEDBACK_[A-Z_]+:}").matches(value.toString()), "value: $value").isEqualTo(true)
    }
  }

  @Test
  fun `the feedback rate limit forgets an idle caller after its period only`() {
    val limit = root.child("plantaludum").child("rate-limit").child("feedback")

    assertThat(limit["requests"]).isEqualTo(5)
    assertThat(limit["period"]).isEqualTo("PT1H")
    assertThat(limit["idle-expiry"]).isEqualTo("PT2H")
  }

  // The tests of these three limits run with a longer period, so the shipped period is read here.
  @Test
  fun `the taxon read, the vernacular names read and the photos read ship 60 requests per minute, like their defaults`() {
    listOf("taxon-read", "taxon-vernacular-names", "taxon-photos").forEach { name ->
      val limit = root.child("plantaludum").child("rate-limit").child(name)

      assertThat(limit["requests"], name).isEqualTo(60)
      assertThat(limit["period"], name).isEqualTo("PT1M")
    }
    listOf<ClientAddressRateLimit>(
      TaxonReadRateLimitProperties(), TaxonVernacularNamesRateLimitProperties(), TaxonPhotosRateLimitProperties(),
    ).forEach { default ->
      assertThat(default.requests).isEqualTo(60L)
      assertThat(default.period).isEqualTo(Duration.ofMinutes(1))
    }
  }
}
