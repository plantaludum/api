package org.plantaludum.base.taxon.domain

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.NonEmptyString
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.plantaludum.common.types.toNonEmptyString
import org.valiktor.Constraint
import org.valiktor.functions.isPositive
import org.valiktor.validate

internal object UniqueRanks : Constraint

internal data class Lineage(
    val ancestors: List<TaxonRef>,
) {
    fun byRank(rank: TaxonRank): TaxonRef? = ancestors.firstOrNull { it.rank == rank }
    val parent: TaxonRef? get() = ancestors.lastOrNull()
    val kingdom: TaxonRef? get() = byRank(TaxonRank.KINGDOM)
    val phylum: TaxonRef? get() = byRank(TaxonRank.PHYLUM)
    val clazz: TaxonRef? get() = byRank(TaxonRank.CLASS)
    val order: TaxonRef? get() = byRank(TaxonRank.ORDER)
    val family: TaxonRef? get() = byRank(TaxonRank.FAMILY)
    val genus: TaxonRef? get() = byRank(TaxonRank.GENUS)

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(ancestors: List<TaxonRef>): Lineage = ensure {
            validate(Lineage(ancestors.sortedBy { it.rank.ordinal })) {
                validate(Lineage::ancestors).validate(UniqueRanks) { list ->
                    list?.distinctBy(TaxonRef::rank)?.size == list?.count()
                }
            }
        }.bind()
    }
}

internal class TaxonRef private constructor(
    val key: Long,
    val name: NonEmptyString,
    val rank: TaxonRank,
) {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(key: Long, name: String, rank: TaxonRank): TaxonRef = ensure {
            validate(
                TaxonRef(
                    key,
                    name.toNonEmptyString(),
                    rank,
                )
            ) {
                validate(TaxonRef::key).isPositive()
            }
        }.bind()
    }
}
