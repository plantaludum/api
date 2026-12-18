package org.plantaludum.base.observation.domain

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.NonEmptyString
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.plantaludum.common.types.toNonEmptyString
import org.valiktor.validate
import java.time.LocalDate

/**
 * Local to the [Observation] aggregate. [id] is a DB-generated identifier
 * assigned at persistence time (placeholder `0L` before save) — GBIF's
 * Multimedia extension has no stable per-media identifier of its own, only
 * a URL, so there is no natural key to derive it from.
 */
internal class MediaItem private constructor(
    val id: Long,
    val taxonId: TaxonId,
    val type: MediaType,
    val url: NonEmptyString,
    val license: License,
    val createdDate: LocalDate?,
    val hasDeclaredLicense: Boolean,
) {
    fun isImage(): Boolean = type == MediaType.STILL_IMAGE

    /** A still image the app is legally allowed to re-display: an image under a reuse-permitting license. */
    fun isReusableImage(): Boolean = isImage() && license.allowsReuse()

    /**
     * A photo that declares no licence of its own and names no author. Its licence would only be
     * borrowed from the occurrence and nobody could be credited, so enrichment refuses it. The
     * archive lane applies the same rule in SQL when it builds `dwca_enrichment_media`.
     */
    fun isUndocumented(): Boolean = !hasDeclaredLicense && license.rightsHolder.isNullOrBlank()

    /** Same media item with a refreshed licence; identity (id/url...) is preserved. */
    fun withLicense(newLicense: License): MediaItem =
        MediaItem(id, taxonId, type, url, newLicense, createdDate, hasDeclaredLicense)

    fun attributionText(): String {
        val holder = license.rightsHolder ?: "Unknown"
        // An UNKNOWN licence says nothing to the reader (GBIF omits the media licence on
        // datasets that only carry one at occurrence/dataset level). Keep the credit
        // readable — "Ed Dolphin", not "Ed Dolphin — UNKNOWN".
        return if (license.type == LicenseType.UNKNOWN) holder else "$holder — ${license.type}"
    }

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(
            id: Long,
            taxonId: String,
            type: MediaType,
            url: String,
            license: License,
            createdDate: LocalDate? = null,
            hasDeclaredLicense: Boolean = true,
        ): MediaItem = ensure {
            validate(
                MediaItem(id, TaxonId.of(taxonId), type, url.toNonEmptyString(), license, createdDate, hasDeclaredLicense)
            ) {}
        }.bind()
    }
}
