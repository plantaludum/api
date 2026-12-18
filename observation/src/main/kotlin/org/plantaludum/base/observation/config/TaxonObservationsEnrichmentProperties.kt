package org.plantaludum.base.observation.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("observation.taxon-observations-enrichment")
internal class TaxonObservationsEnrichmentProperties(
    val observationThreshold: Int = 100,
    val observationTarget: Int = 1000,
    val archiveDirectory: String = "var/taxon-observations-enrichment",
    val maxArchiveRecords: Long = 3_000_000,
    val maxCompressedBytes: Long = 5L * 1024 * 1024 * 1024,
    val maxExpandedBytes: Long = 50L * 1024 * 1024 * 1024,
) {
    init {
        require(observationThreshold > 0) { "observation-threshold must be strictly positive" }
        require(observationTarget > 0) { "observation-target must be strictly positive" }
        require(archiveDirectory.isNotBlank()) { "archive-directory must not be blank" }
        require(maxArchiveRecords in 1..3_000_000) { "max-archive-records must be between 1 and 3000000" }
        require(maxCompressedBytes > 0) { "max-compressed-bytes must be strictly positive" }
        require(maxExpandedBytes > 0) { "max-expanded-bytes must be strictly positive" }
    }
}
