package org.plantaludum.base.taxon.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema

/** Canonical form of the species rank, as stored and as filtered by the taxon search. */
const val SPECIES_RANK = "species"

// In
@Schema(description = "Request body to register a taxon of the Catalogue of Life.")
data class TaxonDtoIn(
    @get:Schema(description = "Catalogue of Life id of the taxon.", example = "3W7ZK")
    val id: String,
    val scientificName: ScientificNameDtoIn,
    /**
     * The stored form is lowercase (`species`, `genus`, `unranked`...): the value is trimmed and
     * lowercased on write, so `SPECIES` gives `species`. The taxon search keeps `species` only.
     */
    @get:Schema(
        description = "Catalogue of Life rank. Stored in lowercase; the taxon search only returns species.",
        example = "species",
    )
    val rank: String = SPECIES_RANK,
    @get:Schema(description = "Catalogue of Life id of the closest accepted parent, when registered.", nullable = true, example = "3W7Z4")
    val parentId: String? = null,
    @get:Schema(description = "Linnaean classification names; a rank of the six is completed with the taxon's own name.", nullable = true)
    val classification: ClassificationDtoIn? = null,
    @get:Schema(
        description = "French vernacular name, stored as the taxon's preferred French name. " +
            "Registration never looks a name up.",
        nullable = true,
        example = "Coquelicot",
    )
    val vernacularName: String? = null,
)

@Schema(description = "A taxon's scientific name in its various forms.")
data class ScientificNameDtoIn(
    @get:Schema(description = "Full scientific name including authorship.", example = "Bellis perennis L.")
    val full: String,
    @get:Schema(description = "Canonical name without authorship.", example = "Bellis perennis")
    val canonical: String,
    @get:Schema(description = "Naming authorship, when known.", example = "L.", nullable = true)
    val authorship: String?,
)

@Schema(description = "The Linnaean classification of a taxon to register; each rank is null when unknown.")
data class ClassificationDtoIn(
    @get:Schema(nullable = true, example = "Plantae")
    val kingdom: String? = null,
    @get:Schema(nullable = true)
    val phylum: String? = null,
    @get:Schema(description = "The taxonomic class", nullable = true)
    val clazz: String? = null,
    @get:Schema(nullable = true)
    val order: String? = null,
    @get:Schema(nullable = true, example = "Asteraceae")
    val family: String? = null,
    @get:Schema(nullable = true, example = "Bellis")
    val genus: String? = null,
)

// Out
@Schema(description = "A registered taxon.")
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
