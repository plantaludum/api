package org.plantaludum.base.taxon.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.base.observation.application.port.`in`.MediaDtoOut
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability

// These DTOs stay in the taxon module instead of taxon-api: MediaDtoOut comes from
// observation-api, and taxon-api must not depend on it while no other module reads a search.
@Schema(description = "A taxon found by a name search, with what a species card shows.")
internal data class TaxonSearchDtoOut(
    @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
    val id: String,
    @get:Schema(description = "Canonical scientific name, without authorship.", example = "Papaver dubium")
    val scientificName: String,
    @get:Schema(description = "Full scientific name, with authorship.", example = "Papaver dubium L.")
    val scientificNameFull: String,
    @get:Schema(
        description = "Vernacular name in the first requested language that has one, else in English, else " +
            "null (clients fall back to the scientific name).",
        nullable = true,
        example = "Petit coquelicot",
    )
    val vernacularName: String?,
    val classification: ClassificationDtoOut,
    @get:Schema(
        description = "The one reusable image a card shows, read from the cache only (the first image " +
            "a quiz detail shows for this taxon). Set when previewStatus is READY.",
        nullable = true,
    )
    val previewMedia: MediaDtoOut?,
    @get:Schema(
        description = "READY: previewMedia is set. PENDING: an image is being fetched, ask " +
            "getTaxaPreviews in a few seconds. UNAVAILABLE: nothing to expect, or previews were not asked.",
    )
    val previewStatus: ObservationsAvailability,
)

/** Mirrors `PagedResult` field for field, so that the published OpenAPI names the page schema. */
@Schema(description = "A page of taxa matching a name search.")
internal data class TaxonSearchPageDtoOut(
    @get:Schema(description = "Taxa of this page, best matches first.")
    val items: List<TaxonSearchDtoOut>,
    @get:Schema(description = "Zero-based page index actually served (clamped to >= 0).", example = "0")
    val page: Int,
    @get:Schema(description = "Page size actually served (clamped to 1..100).", example = "5")
    val size: Int,
    @get:Schema(description = "Number of matching taxa across all pages, after exclusion.", example = "12")
    val totalElements: Long,
    @get:Schema(description = "Number of pages for this size.", example = "3")
    val totalPages: Int,
)
