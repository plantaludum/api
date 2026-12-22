package org.plantaludum.base.observation.domain

import arrow.core.raise.Raise
import org.plantaludum.base.observation.ObservationId
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationErrors
import java.time.LocalDate
import java.time.LocalTime

internal interface ObservationFields {
    val id: ObservationId
    /** The exact taxon the occurrence is identified as (a variety, a species, a genus...). */
    val taxonId: TaxonId
    /**
     * The species of [taxonId], resolved by the taxon module at write time; null above the species
     * rank or when the referential has no species ancestor. Reads for a species also find the
     * observations of its varieties and subspecies through this field.
     */
    val speciesTaxonId: TaxonId?
    val gbifRef: GbifReference
    val eventDate: LocalDate
    /** Local time at the place of observation, without offset; often absent at the source. */
    val eventTime: LocalTime?
    val recordedBy: String?
    val location: Location
    val media: List<MediaItem>

    /** Whether this observation is shown for [taxonId]: as its exact taxon or as its species. */
    fun belongsTo(taxonId: String): Boolean = this.taxonId.value == taxonId || speciesTaxonId?.value == taxonId
}

internal data class ObservationData(
    override val id: ObservationId,
    override val taxonId: TaxonId,
    override val speciesTaxonId: TaxonId?,
    override val gbifRef: GbifReference,
    override val eventDate: LocalDate,
    override val eventTime: LocalTime?,
    override val recordedBy: String?,
    override val location: Location,
    override val media: List<MediaItem>,
) : ObservationFields

internal sealed class Observation : ObservationFields {
    fun images(): List<MediaItem> = media.filter { it.isImage() }

    /** Images that may be re-displayed (see [MediaItem.isReusableImage]). */
    fun reusableImages(): List<MediaItem> = media.filter { it.isReusableImage() }

    fun addsNdEvidenceTo(previous: Observation): Boolean {
        val known = previous.media.filter { it.license.type == LicenseType.NO_DERIVATIVES }.map { it.url.value }.toSet()
        return media.any { it.isImage() && it.license.type == LicenseType.NO_DERIVATIVES && it.url.value !in known }
    }

    /**
     * Same observation without the media whose licence stayed unknown. Such a photo is never
     * stored: it cannot be shown, and the source can publish it again later under a declared
     * licence. Readers still see [LicenseType.UNKNOWN] before this point, so that a refresh can
     * keep the known licence of a stored photo when GBIF omits it.
     */
    fun withoutUnknownLicences(): Observation =
        withMedia(media.filterNot { it.license.type == LicenseType.UNKNOWN })

    /** Same observation (same id, same GBIF identity) with its media list replaced by a refresh. */
    abstract fun withMedia(media: List<MediaItem>): Observation

    /** Same observation attached to [species], as resolved in the referential for [taxonId]. */
    abstract fun withSpecies(species: TaxonId?): Observation

    /** Same observation re-attached to another exact taxon and its species. */
    abstract fun withTaxa(taxon: TaxonId, species: TaxonId?): Observation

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

    /**
     * Whether this observation is worth caching and serving. Only reuse-permitting images
     * are ever served, so "usable" means it carries at least one such image — an observation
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
            media: List<MediaItem>,
            eventTime: LocalTime? = null,
            speciesTaxonId: String? = null,
        ) = ObservationData(
            ObservationId.of(id),
            TaxonId.of(taxonId),
            speciesTaxonId?.let { TaxonId.of(it) },
            gbifRef,
            eventDate,
            eventTime,
            recordedBy,
            location,
            media,
        )
    }
}

/** Only lifecycle state so far — a cached mirror of a GBIF occurrence. */
internal data class CachedObservation(private val data: ObservationData) : Observation(), ObservationFields by data {
    override fun withMedia(media: List<MediaItem>): Observation = CachedObservation(data.copy(media = media))

    override fun withSpecies(species: TaxonId?): Observation = CachedObservation(data.copy(speciesTaxonId = species))

    override fun withTaxa(taxon: TaxonId, species: TaxonId?): Observation =
        CachedObservation(data.copy(taxonId = taxon, speciesTaxonId = species))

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
            media: List<MediaItem>,
            recordedBy: String? = null,
            eventTime: LocalTime? = null,
            speciesTaxonId: String? = null,
        ) = CachedObservation(
            newObservationData(id, taxonId, gbifRef, eventDate, recordedBy, location, media, eventTime, speciesTaxonId)
        )
    }
}
