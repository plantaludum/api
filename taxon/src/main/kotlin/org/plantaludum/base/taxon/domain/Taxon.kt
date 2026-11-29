package org.plantaludum.base.taxon.domain

import arrow.core.raise.Raise
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors

internal interface TaxonFields {
    val id: TaxonId
    val scientificName: ScientificName
    val lineage: Lineage
    val gbifReference: GbifReference
    val vernacularNames: List<VernacularName>
}

internal data class TaxonData(
    override val id: TaxonId,
    override val scientificName: ScientificName,
    override val lineage: Lineage,
    override val gbifReference: GbifReference,
    override val vernacularNames: List<VernacularName> = emptyList(),
) : TaxonFields

internal sealed class Taxon : TaxonFields {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun newTaxonData(
            id: Long,
            scientificName: ScientificName,
            lineage: Lineage,
            gbifReference: GbifReference,
            vernacularNames: List<VernacularName> = emptyList(),
        ) = TaxonData(
            TaxonId.of(id),
            scientificName,
            lineage,
            gbifReference,
            // One name per language is the EXP-01 rule and the persistence key. The flagged
            // (preferred) entry wins over a plain one; otherwise the first in provider order, so
            // reconstruction never depends on an arbitrary map/set iteration order.
            vernacularNames
                .groupBy { it.language }
                .values
                .map { names -> names.firstOrNull { it.preferred } ?: names.first() },
        )
    }
}

internal data class RegisteredTaxon(private val data: TaxonData) : Taxon(), TaxonFields by data {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(
            id: Long,
            scientificName: ScientificName,
            lineage: Lineage,
            gbifReference: GbifReference,
            vernacularNames: List<VernacularName> = emptyList(),
        ) = RegisteredTaxon(newTaxonData(id, scientificName, lineage, gbifReference, vernacularNames))
    }
}

/**
 * The name clients should display: the French entry its source marked preferred, else the first
 * French entry, else `null` (clients then fall back to the scientific name, NQ1).
 */
internal fun List<VernacularName>.preferredFrench(): VernacularName? =
    firstOrNull { it.language == VernacularName.FRENCH && it.preferred }
        ?: firstOrNull { it.language == VernacularName.FRENCH }
