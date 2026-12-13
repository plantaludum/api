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
    val format: String?,
    val title: String?,
    val creator: String?,
    val source: String?,
    val license: License,
    val createdDate: LocalDate?,
) {
    fun isImage(): Boolean = type == MediaType.STILL_IMAGE

    /** A still image the app is legally allowed to re-display: an image under a reuse-permitting license. */
    fun isReusableImage(): Boolean = isImage() && license.allowsReuse()

    /** Same media item with a refreshed licence; identity (id/url/creator...) is preserved. */
    fun withLicense(newLicense: License): MediaItem =
        MediaItem(id, taxonId, type, url, format, title, creator, source, newLicense, createdDate)

    fun attributionText(): String {
        val holder = license.rightsHolder ?: creator ?: source ?: "Unknown"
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
            format: String? = null,
            title: String? = null,
            creator: String? = null,
            source: String? = null,
            createdDate: LocalDate? = null,
        ): MediaItem = ensure {
            validate(
                MediaItem(id, TaxonId.of(taxonId), type, url.toNonEmptyString(), format, title, creator, source, license, createdDate)
            ) {}
        }.bind()
    }
}
