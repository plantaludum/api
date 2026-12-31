package org.plantaludum.base.taxon.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table

/**
 * One row of `taxon`. [id] is the Catalogue of Life id, assigned by the referential and never
 * generated. The vernacular names are not part of this entity: a taxon has names in hundreds of
 * languages and the API reads the French ones only, so the adapter reads them with a
 * dedicated query. The entity is only read: taxa are written by the bulk import and by one SQL
 * insert of the adapter.
 */
@Table("taxon")
internal data class TaxonEntity(
    @Id val id: String,
    val scientificNameFull: String,
    val scientificNameCanonical: String,
    val scientificNameAuthorship: String?,
    val rank: String,
    val status: String,
    val parentId: String?,
    val kingdom: String?,
    val phylum: String?,
    val clazz: String?,
    @Column("order") val order: String?,
    val family: String?,
    val genus: String?,
)
