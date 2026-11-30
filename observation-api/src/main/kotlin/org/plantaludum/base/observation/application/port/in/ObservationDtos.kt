package org.plantaludum.base.observation.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "A single media item (image) observed for a taxon, sourced from GBIF.")
data class MediaDtoOut(
    @get:Schema(description = "Direct URL to the media.", example = "https://api.gbif.org/v1/image/...jpg")
    val url: String,
    @get:Schema(description = "Media type as reported by GBIF.", example = "StillImage")
    val type: String,
    @get:Schema(description = "Media title, when provided.", nullable = true)
    val title: String?,
    @get:Schema(description = "Attribution text to display alongside the media.", example = "© Jane Doe (CC BY 4.0)")
    val attributionText: String,
    @get:Schema(description = "License identifier.", example = "CC_BY_4_0")
    val licenseType: String,
    @get:Schema(description = "Whether the license allows reuse.", example = "true")
    val allowsReuse: Boolean,
)

@Schema(description = "Outcome of an observation ingestion for a taxon.")
data class IngestObservationsDtoOut(
    @get:Schema(description = "Taxon the observations were ingested for.", example = "5386231")
    val taxonId: Long,
    @get:Schema(description = "Number of observations newly ingested.", example = "10")
    val ingestedCount: Int,
)

@Schema(description = "Outcome of a guarded media refresh for one taxon.")
data class TaxonMediaRefreshDtoOut(
    @get:Schema(description = "Taxon the refresh ran for.", example = "5386231")
    val taxonId: Long,
    @get:Schema(
        description = "Refresh outcome (REFRESHED, UP_TO_DATE, NOTHING_AT_SOURCE, " +
            "SKIPPED_RECENT_ATTEMPT, FAILED).",
        example = "REFRESHED",
    )
    val outcome: String,
    @get:Schema(description = "Observations added to the cache.", example = "10")
    val observationsAdded: Int,
    @get:Schema(description = "Media rows whose licence metadata changed.", example = "3")
    val mediaLicensesUpdated: Int,
    @get:Schema(description = "Cached observations GBIF no longer returned.", example = "0")
    val mediaNotRefreshed: Int,
    @get:Schema(description = "Human-readable detail, when useful.", nullable = true)
    val detail: String?,
)