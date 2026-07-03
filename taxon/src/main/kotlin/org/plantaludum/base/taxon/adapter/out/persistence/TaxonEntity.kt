package org.plantaludum.base.taxon.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.MappedCollection
import org.springframework.data.relational.core.mapping.Table

@Table("taxon")
internal data class TaxonEntity(
    @Id val id: Long? = null,
    val scientificNameFull: String,
    val scientificNameCanonical: String,
    val scientificNameAuthorship: String?,
    val gbifUsageKey: Long,
    val gbifNubKey: Long?,
    val gbifParentKey: Long?,
    val gbifAcceptedKey: Long?,
    @MappedCollection(idColumn = "taxon_id")
    val ancestors: Set<TaxonAncestorRecord> = emptySet(),
)

@Table("taxon_ancestor")
internal data class TaxonAncestorRecord(
    val key: Long,
    val name: String,
    val rank: String,
)
