package org.plantaludum.base.observation.config

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import java.time.Duration

class ObservationEnrichmentPropertiesTest {

  private fun bind(vararg values: Pair<String, String>): ObservationEnrichmentProperties =
    Binder(MapConfigurationPropertySource(values.toMap()))
      .bindOrCreate("observation.enrichment", ObservationEnrichmentProperties::class.java)

  @Test
  fun `the settings shared by the fill lanes default to 350 ms, 3 failures and 60 s`() {
    val properties = bind()

    assertThat(properties.media.gbifMinInterval).isEqualTo(Duration.ofMillis(350))
    assertThat(properties.media.breakerFailures).isEqualTo(3)
    assertThat(properties.media.breakerCooldown).isEqualTo(Duration.ofSeconds(60))
  }

  @Test
  fun `the shared settings are read under media`() {
    val properties = bind(
      "observation.enrichment.media.gbif-min-interval" to "10ms",
      "observation.enrichment.media.breaker-failures" to "7",
      "observation.enrichment.media.breaker-cooldown" to "5s",
    )

    assertThat(properties.media.gbifMinInterval).isEqualTo(Duration.ofMillis(10))
    assertThat(properties.media.breakerFailures).isEqualTo(7)
    assertThat(properties.media.breakerCooldown).isEqualTo(Duration.ofSeconds(5))
  }

  @Test
  fun `the search fill is on by default, the detail fill off`() {
    val properties = bind()

    assertThat(properties.search.enabled).isTrue()
    assertThat(properties.search.topUpTarget).isEqualTo(20)
    assertThat(properties.search.fetchPages).isEqualTo(1)
    assertThat(properties.search.maxQueue).isEqualTo(30)
    assertThat(properties.search.burst).isEqualTo(3)
    assertThat(properties.detail.enabled).isFalse()
  }

  @Test
  fun `the photos fill is on by default, below 20 photos, with a wait of 4 s`() {
    val properties = bind()

    assertThat(properties.photos.enabled).isTrue()
    assertThat(properties.photos.topUpBelow).isEqualTo(20)
    assertThat(properties.photos.waitBudget).isEqualTo(Duration.ofSeconds(4))
  }

  @Test
  fun `the photos settings are read under photos`() {
    val properties = bind(
      "observation.enrichment.photos.enabled" to "false",
      "observation.enrichment.photos.top-up-below" to "5",
      "observation.enrichment.photos.wait-budget" to "1s",
    )

    assertThat(properties.photos.enabled).isFalse()
    assertThat(properties.photos.topUpBelow).isEqualTo(5)
    assertThat(properties.photos.waitBudget).isEqualTo(Duration.ofSeconds(1))
  }
}
