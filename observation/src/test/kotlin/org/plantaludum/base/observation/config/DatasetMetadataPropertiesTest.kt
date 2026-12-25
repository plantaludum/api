package org.plantaludum.base.observation.config

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.BindException
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import java.time.Duration

class DatasetMetadataPropertiesTest {

    private fun bind(vararg values: Pair<String, String>): DatasetMetadataProperties =
        Binder(MapConfigurationPropertySource(values.toMap()))
            .bindOrCreate("observation.dataset-metadata", DatasetMetadataProperties::class.java)

    @Test
    fun `the job is off by default, with a pass every 30 minutes, a refresh every 30 days and a retry after one hour`() {
        val properties = bind()

        properties.enabled shouldBe false
        properties.period shouldBe Duration.ofMinutes(30)
        properties.batchSize shouldBe 50
        properties.refreshPeriod shouldBe Duration.ofDays(30)
        properties.retryDelay shouldBe Duration.ofHours(1)
    }

    @Test
    fun `the settings are read from the properties, and a value that is not positive is refused`() {
        val properties = bind(
            "observation.dataset-metadata.enabled" to "true",
            "observation.dataset-metadata.period" to "PT10M",
            "observation.dataset-metadata.batch-size" to "5",
            "observation.dataset-metadata.refresh-period" to "P7D",
            "observation.dataset-metadata.retry-delay" to "PT5M",
        )

        properties.enabled shouldBe true
        properties.period shouldBe Duration.ofMinutes(10)
        properties.batchSize shouldBe 5
        properties.refreshPeriod shouldBe Duration.ofDays(7)
        properties.retryDelay shouldBe Duration.ofMinutes(5)
        shouldThrow<BindException> { bind("observation.dataset-metadata.batch-size" to "0") }
        shouldThrow<BindException> { bind("observation.dataset-metadata.period" to "PT0S") }
    }
}
