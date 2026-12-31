package org.plantaludum.base.taxon.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "A taxon of the Catalogue of Life referential.")
data class TaxonDtoOut(
    @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
    val id: String,
    @get:Schema(description = "Canonical scientific name.", example = "Bellis perennis")
    val scientificName: String,
    val classification: ClassificationDtoOut,
    @get:Schema(
        description = "Vernacular name in the first requested language that has one, else in English, else " +
            "null (clients fall back to the scientific name).",
        nullable = true,
        example = "Pâquerette",
    )
    val vernacularName: String? = null,
)

@Schema(description = "The Linnaean classification of a taxon; each rank is null when unknown.")
data class ClassificationDtoOut(
    @get:Schema(nullable = true, example = "Plantae")
    val kingdom: String?,
    @get:Schema(nullable = true)
    val phylum: String?,
    @get:Schema(description = "The taxonomic class", nullable = true)
    val clazz: String?,
    @get:Schema(nullable = true)
    val order: String?,
    @get:Schema(nullable = true, example = "Asteraceae")
    val family: String?,
    @get:Schema(nullable = true, example = "Bellis")
    val genus: String?,
)
