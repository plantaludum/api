package org.plantaludum.base.observation.domain

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.valiktor.functions.hasSize
import org.valiktor.functions.isPositive
import org.valiktor.validate

/**
 * GBIF Occurrence API reference (`gbifID`/`datasetKey`) — unrelated to
 * `org.plantaludum.base.taxon.domain.GbifReference` (GBIF Species/Taxonomy
 * API `usageKey`/`nubKey`/`parentKey`/`acceptedKey`), despite the shared
 * name. No code sharing between the two modules' GBIF concepts.
 */
internal class GbifReference private constructor(
    val gbifId: Long,
    val datasetKey: String?,
    /** Publisher of the record, for example `iNaturalist`. */
    val institutionCode: String?,
    /** Page of the record on the publisher's site; stored but not exposed by the API. */
    val sourceUrl: String?,
) {
    fun withDetail(institutionCode: String?, sourceUrl: String?): GbifReference =
        GbifReference(gbifId, datasetKey, institutionCode, sourceUrl)

    companion object {
        const val DATASET_KEY_MAX_LENGTH = 36

        context(_: Raise<ValidationErrors>)
        fun of(
            gbifId: Long,
            datasetKey: String? = null,
            institutionCode: String? = null,
            sourceUrl: String? = null,
        ): GbifReference = ensure {
            validate(GbifReference(gbifId, datasetKey, institutionCode, sourceUrl)) {
                validate(GbifReference::gbifId).isPositive()
                // A GBIF dataset key is a UUID; the dictionary column holds 36 characters.
                validate(GbifReference::datasetKey).hasSize(max = DATASET_KEY_MAX_LENGTH)
            }
        }.bind()
    }
}
