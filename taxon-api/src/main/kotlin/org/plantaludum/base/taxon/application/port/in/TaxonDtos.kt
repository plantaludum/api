package org.plantaludum.base.taxon.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "A taxon of the Catalogue of Life referential.")
data class TaxonDtoOut(
    @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
    val id: String,
    @get:Schema(description = "Full scientific name, with its authorship when known.", example = "Bellis perennis L.")
    val scientificName: String,
    @get:Schema(
        description = "Scientific name without its authorship, as stored in the referential; null when it is not known.",
        nullable = true,
        example = "Bellis perennis",
    )
    val canonicalName: String? = null,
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
