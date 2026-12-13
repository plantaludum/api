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
    @get:Schema(description = "Catalogue of Life id of the taxon the observations were ingested for.", example = "3W7ZK")
    val taxonId: String,
    @get:Schema(description = "Number of observations newly ingested.", example = "10")
    val ingestedCount: Int,
)

@Schema(description = "Whether the API could serve images for a species of the quiz.")
enum class ObservationsAvailability {
    /** At least one observation is served. */
    READY,

    /** Nothing yet: images are being fetched from GBIF; asking again in a few seconds can return them. */
    PENDING,

    /** Nothing to show, and asking again soon would not change that. */
    UNAVAILABLE,
}

@Schema(description = "Observations served for one species, with their availability.")
data class TaxonObservationsDto(
    val status: ObservationsAvailability,
    val observations: List<SpeciesObservationDtoOut>,
)

@Schema(description = "One observation of a species: one displayable image and where and when it was taken.")
data class SpeciesObservationDtoOut(
    @get:Schema(description = "Observation id.", example = "201")
    val id: Long,
    val image: SpeciesImageDtoOut,
    @get:Schema(description = "Date of the observation (ISO 8601).", example = "2021-05-21")
    val eventDate: String,
    @get:Schema(
        description = "Local time at the place of observation (HH:mm:ss), without offset; often absent.",
        example = "10:59:13",
        nullable = true,
    )
    val eventTime: String?,
    @get:Schema(description = "ISO 3166-1 alpha-2 code; clients localise the country name.", example = "ES", nullable = true)
    val countryCode: String?,
    @get:Schema(
        description = "Most precise place name, in the language of the source, never translated.",
        example = "Marroquina, 28030 Madrid, España",
        nullable = true,
    )
    val locality: String?,
    @get:Schema(description = "Institution that published the record.", example = "iNaturalist", nullable = true)
    val institutionCode: String?,
)

@Schema(description = "A reuse-permitting image with its credit.")
data class SpeciesImageDtoOut(
    @get:Schema(description = "Direct URL to the image.", example = "https://inaturalist-open-data.s3.amazonaws.com/photos/1/original.jpg")
    val url: String,
    @get:Schema(description = "Attribution text to display alongside the image.", example = "Alex — CC_BY_NC")
    val attributionText: String,
    @get:Schema(description = "License identifier.", example = "CC_BY_NC")
    val licenseType: String,
    @get:Schema(description = "Creator of the image, when provided.", nullable = true)
    val creator: String?,
    @get:Schema(description = "Rights holder of the image, when provided.", nullable = true)
    val rightsHolder: String?,
)
