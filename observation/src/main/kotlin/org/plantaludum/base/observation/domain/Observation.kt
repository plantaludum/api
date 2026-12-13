package org.plantaludum.base.observation.domain

import arrow.core.raise.Raise
import org.plantaludum.base.observation.ObservationId
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors
import java.time.LocalDate
import java.time.LocalTime

internal interface ObservationFields {
    val id: ObservationId
    val taxonId: TaxonId
    val gbifRef: GbifReference
    val eventDate: LocalDate
    /** Local time at the place of observation, without offset; often absent at the source. */
    val eventTime: LocalTime?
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
    override val eventTime: LocalTime?,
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

    /**
     * Same observation with the occurrence detail (time, place name, institution, source URL) of
     * [fresh], a newer copy of the same GBIF record. A value that [fresh] lacks keeps the stored
     * one: GBIF can omit a field it used to publish, and that omission must not erase what is known.
     */
    abstract fun withOccurrenceDetail(fresh: Observation): Observation

    /** Whether [withOccurrenceDetail] with [fresh] would change anything. */
    fun occurrenceDetailDiffersFrom(fresh: Observation): Boolean {
        val merged = withOccurrenceDetail(fresh)
        return merged.eventTime != eventTime ||
            merged.location.locality != location.locality ||
            merged.gbifRef.institutionCode != gbifRef.institutionCode ||
            merged.gbifRef.sourceUrl != gbifRef.sourceUrl
    }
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
            taxonId: String,
            gbifRef: GbifReference,
            eventDate: LocalDate,
            recordedBy: String?,
            location: Location,
            identification: Identification,
            media: List<MediaItem>,
            remarks: String?,
            eventTime: LocalTime? = null,
        ) = ObservationData(
            ObservationId.of(id),
            TaxonId.of(taxonId),
            gbifRef,
            eventDate,
            eventTime,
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

    override fun withOccurrenceDetail(fresh: Observation): Observation = CachedObservation(
        data.copy(
            eventTime = fresh.eventTime ?: eventTime,
            location = location.copy(locality = fresh.location.locality ?: location.locality),
            gbifRef = gbifRef.withDetail(
                institutionCode = fresh.gbifRef.institutionCode ?: gbifRef.institutionCode,
                sourceUrl = fresh.gbifRef.sourceUrl ?: gbifRef.sourceUrl,
            ),
        )
    )

    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(
            id: Long,
            taxonId: String,
            gbifRef: GbifReference,
            eventDate: LocalDate,
            location: Location,
            identification: Identification,
            media: List<MediaItem>,
            recordedBy: String? = null,
            remarks: String? = null,
            eventTime: LocalTime? = null,
        ) = CachedObservation(
            newObservationData(id, taxonId, gbifRef, eventDate, recordedBy, location, identification, media, remarks, eventTime)
        )
    }
}
