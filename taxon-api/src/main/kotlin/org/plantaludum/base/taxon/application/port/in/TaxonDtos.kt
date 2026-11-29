package org.plantaludum.base.taxon.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema

// In
@Schema(description = "Request body to register a taxon from its GBIF backbone data.")
data class TaxonDtoIn(
    val scientificName: ScientificNameDtoIn,
    @get:Schema(description = "Parent taxa from kingdom down to the taxon itself.")
    val lineage: List<TaxonRefDtoIn>,
    val gbifReference: GbifReferenceDtoIn,
    @get:Schema(
        description = "French vernacular name. When omitted, registration best-effort enriches it " +
            "from GBIF; when supplied it is kept as-is and no GBIF call is made.",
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

@Schema(description = "A single rank in a taxon's classification lineage.")
data class TaxonRefDtoIn(
    @get:Schema(description = "GBIF key of this rank.", example = "3117")
    val key: Long,
    @get:Schema(description = "Name at this rank.", example = "Asteraceae")
    val name: String,
    @get:Schema(description = "Rank name.", example = "FAMILY")
    val rank: String,
)

@Schema(description = "Keys locating a taxon in the GBIF backbone taxonomy.")
data class GbifReferenceDtoIn(
    @get:Schema(description = "GBIF usage key.", example = "5386231")
    val usageKey: Long,
    @get:Schema(description = "Backbone (nub) key, when different from the usage key.", nullable = true)
    val nubKey: Long?,
    @get:Schema(description = "Parent taxon key.", nullable = true)
    val parentKey: Long?,
    @get:Schema(description = "Accepted taxon key when this name is a synonym.", nullable = true)
    val acceptedKey: Long?,
)

// Out
@Schema(description = "A registered taxon.")
data class TaxonDtoOut(
    @get:Schema(description = "Taxon id (equal to its GBIF usage key).", example = "5386231")
    val id: Long,
    @get:Schema(description = "Canonical scientific name.", example = "Bellis perennis")
    val scientificName: String,
    val classification: ClassificationDtoOut,
    val gbifReference: GbifReferenceDtoOut,
    @get:Schema(
        description = "Preferred French vernacular name; null when none is known. Clients fall " +
            "back to the scientific name.",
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

@Schema(description = "Keys locating a taxon in the GBIF backbone taxonomy.")
data class GbifReferenceDtoOut(
    @get:Schema(description = "GBIF usage key.", example = "5386231")
    val usageKey: Long,
    @get:Schema(nullable = true)
    val nubKey: Long?,
    @get:Schema(nullable = true)
    val parentKey: Long?,
    @get:Schema(nullable = true)
    val acceptedKey: Long?,
)