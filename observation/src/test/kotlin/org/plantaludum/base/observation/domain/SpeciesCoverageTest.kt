package org.plantaludum.base.observation.domain

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.plantaludum.base.observation.config.TaxonObservationsEnrichmentProperties
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource

class SpeciesCoverageTest {
    @Test
    fun `the two thresholds are strict and measured independently`() {
        assertThat(SpeciesCoverage(99, 99).isBatchCandidate(100)).isTrue()
        assertThat(SpeciesCoverage(100, 100).isBatchCandidate(100)).isFalse()
        assertThat(SpeciesCoverage(101, 101).isBatchCandidate(100)).isFalse()
        assertThat(SpeciesCoverage(12, 12).isBatchCandidate(10)).isFalse()
        assertThat(SpeciesCoverage(12, 12).needsFastFill()).isTrue()
        assertThat(SpeciesCoverage(10, 20).isBatchCandidate(100)).isTrue()
        assertThat(SpeciesCoverage(10, 20).needsFastFill()).isFalse()
        assertThat(SpeciesCoverage(30, 30).isBatchCandidate(101)).isTrue()
        assertThat(SpeciesCoverage(30, 30).deficit(25)).isEqualTo(0L)
    }

    @Test
    fun `an empty import cannot report REACHED even at full local coverage`() {
        assertThat(ImportOutcome.completed(7, 0, 0, SpeciesCoverage(1_000, 1_000), 1_000))
            .isEqualTo(ImportOutcome(EnrichmentOutcome.EMPTY, EnrichmentReason.ALL_REJECTED, 0))
        assertThat(ImportOutcome.completed(32, 32, 0, SpeciesCoverage(32, 32), 1_000))
            .isEqualTo(ImportOutcome(EnrichmentOutcome.PARTIAL, EnrichmentReason.NO_NET_GAIN, 968))
        assertThat(ImportOutcome.completed(15, 15, 15, SpeciesCoverage(1_005, 1_005), 1_000))
            .isEqualTo(ImportOutcome(EnrichmentOutcome.REACHED, null, 0))
    }

    @Test
    fun `binding rejects nonpositive and fractional values without ordering the two properties`() {
        val prefix = "observation.taxon-observations-enrichment"
        fun bind(vararg values: Pair<String, String>): TaxonObservationsEnrichmentProperties =
            Binder(MapConfigurationPropertySource(values.associate { (key, value) -> "$prefix.$key" to value }))
                .bind(prefix, Bindable.of(TaxonObservationsEnrichmentProperties::class.java))
                .orElseGet { TaxonObservationsEnrichmentProperties() }

        assertThat(bind().observationThreshold).isEqualTo(100)
        assertThat(bind().observationTarget).isEqualTo(1_000)
        val independent = bind("observation-threshold" to "17", "observation-target" to "6")
        assertThat(independent.observationThreshold).isEqualTo(17)
        assertThat(independent.observationTarget).isEqualTo(6)
        for (key in listOf("observation-threshold", "observation-target")) {
            for (bad in listOf("0", "-1", "3.5")) {
                assertThrows<org.springframework.boot.context.properties.bind.BindException> { bind(key to bad) }
            }
        }
    }

    @Test
    fun `an import is classified from its own counts and the local target`() {
        val target = 1_000
        fun outcome(source: Long, importable: Long, added: Long, localAfter: Long) =
            ImportOutcome.completed(source, importable, added, SpeciesCoverage(localAfter, localAfter), target)
        assertThat(outcome(15, 15, 15, 1_005)).isEqualTo(ImportOutcome(EnrichmentOutcome.REACHED, null, 0))
        assertThat(outcome(32, 32, 32, 32)).isEqualTo(ImportOutcome(EnrichmentOutcome.PARTIAL, EnrichmentReason.DEFICIT, 968))
        assertThat(outcome(0, 0, 0, 12)).isEqualTo(ImportOutcome(EnrichmentOutcome.EMPTY, EnrichmentReason.NO_SOURCE, 988))
        assertThat(outcome(9, 0, 0, 12)).isEqualTo(ImportOutcome(EnrichmentOutcome.EMPTY, EnrichmentReason.ALL_REJECTED, 988))
        assertThat(outcome(32, 32, 0, 32)).isEqualTo(ImportOutcome(EnrichmentOutcome.PARTIAL, EnrichmentReason.NO_NET_GAIN, 968))
        assertThat(outcome(32, 32, 24, 32)).isEqualTo(ImportOutcome(EnrichmentOutcome.PARTIAL, EnrichmentReason.DEFICIT, 968))
    }
}

