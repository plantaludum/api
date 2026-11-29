package org.plantaludum.base.taxon.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.MappedCollection
import org.springframework.data.relational.core.mapping.Table

/**
 * [id] is not auto-generated: GBIF is Plantaludum's reference taxonomy, so a
 * taxon's own identity is its GBIF usage key ([gbifNubKey]/[gbifParentKey]/
 * [gbifAcceptedKey] are the other GBIF backbone references, but the usage key
 * itself is [id] — there is no separate `gbif_usage_key` column).
 */
@Table("taxon")
internal data class TaxonEntity(
    @Id val id: Long? = null,
    val scientificNameFull: String,
    val scientificNameCanonical: String,
    val scientificNameAuthorship: String?,
    val gbifNubKey: Long?,
    val gbifParentKey: Long?,
    val gbifAcceptedKey: Long?,
    @MappedCollection(idColumn = "taxon_id")
    val ancestors: Set<TaxonAncestorRecord> = emptySet(),
    @MappedCollection(idColumn = "taxon_id")
    val vernacularNames: Set<TaxonVernacularNameRecord> = emptySet(),
)

@Table("taxon_ancestor")
internal data class TaxonAncestorRecord(
    val key: Long,
    val name: String,
    val rank: String,
)

/**
 * One vernacular name row of [taxon_vernacular_name]. The `@Id` on [language] is what turns the
 * table's composite key `(taxon_id, language)` into a valid aggregate child: `taxon_id` is the
 * parent column declared by [TaxonEntity.vernacularNames]'s `idColumn`.
 */
@Table("taxon_vernacular_name")
internal data class TaxonVernacularNameRecord(
    @Id val language: String,
    val name: String,
    val preferred: Boolean,
)
