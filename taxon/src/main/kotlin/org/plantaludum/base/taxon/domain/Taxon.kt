package org.plantaludum.base.taxon.domain

import arrow.core.raise.Raise
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors

internal interface TaxonFields {
    val id: TaxonId
    val scientificName: ScientificName
    val lineage: Lineage
    val gbifReference: GbifReference
}

internal data class TaxonData(
    override val id: TaxonId,
    override val scientificName: ScientificName,
    override val lineage: Lineage,
    override val gbifReference: GbifReference,
) : TaxonFields

internal sealed class Taxon : TaxonFields {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun newTaxonData(
            id: Long,
            scientificName: ScientificName,
            lineage: Lineage,
            gbifReference: GbifReference,
        ) = TaxonData(TaxonId.of(id), scientificName, lineage, gbifReference)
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
        ) = RegisteredTaxon(newTaxonData(id, scientificName, lineage, gbifReference))
    }
}
