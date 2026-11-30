package org.plantaludum.base.observation.domain

import arrow.core.raise.Raise
import org.plantaludum.base.observation.ObservationId
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors
import java.time.LocalDate

internal interface ObservationFields {
    val id: ObservationId
    val taxonId: TaxonId
    val gbifRef: GbifReference
    val eventDate: LocalDate
    val recordedBy: String?
    val location: Location
    val identification: Identification
    val media: List<MediaItem>
    val remarks: String?
}

internal data class ObservationData(
    override val id: ObservationId,
    override val taxonId: TaxonId,
    override val gbifRef: GbifReference,
    override val eventDate: LocalDate,
    override val recordedBy: String?,
    override val location: Location,
    override val identification: Identification,
    override val media: List<MediaItem>,
    override val remarks: String?,
) : ObservationFields

internal sealed class Observation : ObservationFields {
    fun images(): List<MediaItem> = media.filter { it.isImage() }

    /** Images the app is allowed to re-display (see [MediaItem.isReusableImage]). */
    fun reusableImages(): List<MediaItem> = media.filter { it.isReusableImage() }

    /** Same observation (same id, same GBIF identity) with its media list replaced by a refresh. */
    abstract fun withMedia(media: List<MediaItem>): Observation
    fun primaryImage(): MediaItem? = images().firstOrNull()
    fun isVerified(): Boolean = identification.verificationStatus == VerificationStatus.VERIFIED

    /**
     * Whether this observation is worth caching and serving. The app only ever displays
     * reuse-permitting images, so "usable" means it carries at least one such image — an observation
     * with only non-image or non-reusable media is useless to us and must not be cached.
     */
    fun hasUsableMedia(): Boolean = reusableImages().isNotEmpty()

    companion object {
        context(_: Raise<ValidationErrors>)
        fun newObservationData(
            id: Long,
            taxonId: Long,
            gbifRef: GbifReference,
            eventDate: LocalDate,
            recordedBy: String?,
            location: Location,
            identification: Identification,
            media: List<MediaItem>,
            remarks: String?,
        ) = ObservationData(
            ObservationId.of(id),
            TaxonId.of(taxonId),
            gbifRef,
            eventDate,
            recordedBy,
            location,
            identification,
            media,
            remarks,
        )
    }
}

/** Only lifecycle state so far — a cached mirror of a GBIF occurrence. */
internal data class CachedObservation(private val data: ObservationData) : Observation(), ObservationFields by data {
    override fun withMedia(media: List<MediaItem>): Observation = CachedObservation(data.copy(media = media))

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(
            id: Long,
            taxonId: Long,
            gbifRef: GbifReference,
            eventDate: LocalDate,
            location: Location,
            identification: Identification,
            media: List<MediaItem>,
            recordedBy: String? = null,
            remarks: String? = null,
        ) = CachedObservation(
            newObservationData(id, taxonId, gbifRef, eventDate, recordedBy, location, identification, media, remarks)
        )
    }
}
