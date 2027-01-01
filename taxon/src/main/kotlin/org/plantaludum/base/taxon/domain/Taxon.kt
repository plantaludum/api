package org.plantaludum.base.taxon.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.LanguagePreference
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import java.text.Collator
import java.util.Locale

internal interface TaxonFields {
    val id: TaxonId
    val scientificName: ScientificName
    val rank: Rank
    val status: String
    /** Closest accepted ancestor in the referential; null for a root or an unloaded parent. */
    val parentId: TaxonId?
    val classification: Classification
    val vernacularNames: List<VernacularName>
}

internal data class TaxonData(
    override val id: TaxonId,
    override val scientificName: ScientificName,
    override val rank: Rank,
    override val status: String,
    override val parentId: TaxonId?,
    override val classification: Classification,
    override val vernacularNames: List<VernacularName> = emptyList(),
) : TaxonFields

internal sealed class Taxon : TaxonFields {
    companion object {
        /** The only status the referential ingests; kept as a column so that others can follow. */
        const val ACCEPTED = "accepted"

        context(raise: Raise<ValidationErrors>)
        fun newTaxonData(
            id: TaxonId,
            scientificName: ScientificName,
            rank: Rank,
            classification: Classification,
            parentId: TaxonId? = null,
            status: String = ACCEPTED,
            vernacularNames: List<VernacularName> = emptyList(),
        ): TaxonData {
            val twicePreferred = vernacularNames.filter { it.preferred }.groupBy { it.language }.filterValues { it.size > 1 }.keys
            if (twicePreferred.isNotEmpty()) {
                raise.raise(nonEmptyListOf(ValidationError("At most one preferred vernacular name per language, got several for $twicePreferred")))
            }
            return TaxonData(
                id = id,
                scientificName = scientificName,
                rank = rank,
                status = status,
                parentId = parentId,
                classification = classification.completedWith(rank, scientificName.canonical.value),
                vernacularNames = vernacularNames,
            )
        }
    }
}

internal data class RegisteredTaxon(private val data: TaxonData) : Taxon(), TaxonFields by data {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(
            id: TaxonId,
            scientificName: ScientificName,
            rank: Rank,
            classification: Classification,
            parentId: TaxonId? = null,
            status: String = Taxon.ACCEPTED,
            vernacularNames: List<VernacularName> = emptyList(),
        ) = RegisteredTaxon(newTaxonData(id, scientificName, rank, classification, parentId, status, vernacularNames))
    }
}

/**
 * The name to display to a reader of [preference]: in the first of their languages that has a
 * name, the preferred entry, else the first in alphabetical order. `null` when none of their
 * languages has a name (clients then fall back to the scientific name).
 */
internal fun List<VernacularName>.displayNameIn(preference: LanguagePreference): VernacularName? =
    preference.languages.firstNotNullOfOrNull { language ->
        filter { it.language == language }.minWithOrNull(PREFERRED_THEN_ALPHABETICAL)
    }

// A collator, so that accented initials sort with their letter instead of after `z`.
internal val PREFERRED_THEN_ALPHABETICAL: Comparator<VernacularName> =
    compareByDescending<VernacularName> { it.preferred }
        .thenBy(Collator.getInstance(Locale.ROOT)) { it.name.value }
