package org.plantaludum.base.taxon.application.port.`in`

// Out
data class TaxonDtoIn(
    val scientificName: ScientificNameDtoIn,
    val lineage: List<TaxonRefDtoIn>,
    val gbifReference: GbifReferenceDtoIn
)

data class ScientificNameDtoIn(
    val full: String,
    val canonical: String,
    val authorship: String?
)

data class TaxonRefDtoIn(
    val key: Long,
    val name: String,
    val rank: String
)

data class GbifReferenceDtoIn(
    val usageKey: Long,
    val nubKey: Long?,
    val parentKey: Long?,
    val acceptedKey: Long?,
)

// In
data class TaxonDtoOut(
    val id: Long,
    val scientificName: String,
    val classification: ClassificationDtoOut,
    val gbifReference: GbifReferenceDtoOut,
)

data class ClassificationDtoOut(
    val kingdom: String?,
    val phylum: String?,
    val clazz: String?,
    val order: String?,
    val family: String?,
    val genus: String?,
)

data class GbifReferenceDtoOut(
    val usageKey: Long,
    val nubKey: Long?,
    val parentKey: Long?,
    val acceptedKey: Long?,
)
