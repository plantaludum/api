package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.Identification
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.gbif.sdk.GbifClient
import org.plantaludum.gbif.sdk.occurrence.api.SearchingOccurrencesApi
import org.plantaludum.gbif.sdk.occurrence.model.MediaObject
import org.plantaludum.gbif.sdk.occurrence.model.Occurrence
import java.time.LocalDate
import java.time.LocalTime

/**
 * The real GBIF ACL: translates the GBIF Occurrence API's DTOs
 * ([Occurrence]/[MediaObject]) into our own [Observation]/[MediaItem].
 * Occurrences that fail domain validation, or have no usable image media
 * left after mapping, are dropped rather than failing the whole batch — one
 * malformed upstream record shouldn't block ingestion of the rest.
 */
internal class GbifOccurrenceClientAdapter(
    private val gbifClient: GbifClient,
) : GbifOccurrenceClientPort {

    override suspend fun fetchObservations(taxonId: Long, limit: Int, offset: Int): Either<WorkflowError, List<Observation>> =
        withContextIO {
            either {
                val response = try {
                    gbifClient.occurrence.search.searchOccurrence(
                        // taxonId doubles as the GBIF usage key -- see class KDoc.
                        taxonKey = listOf(taxonId.toInt()),
                        mediaType = listOf("StillImage"),
                        // Server-side reuse filter: only pull occurrences whose license lets us
                        // re-display their images, so we never spend a fetch on media we'd drop.
                        license = REUSABLE_LICENSES,
                        occurrenceStatus = SearchingOccurrencesApi.OccurrenceStatusSearchOccurrence.PRESENT,
                        limit = limit,
                        offset = offset,
                    )
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    raise(ServerError("GBIF occurrence search failed: ${ex.message}"))
                }

                if (!response.success) {
                    raise(ServerError("GBIF occurrence search returned HTTP ${response.status}"))
                }

                val results = try {
                    response.body().results.orEmpty()
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    raise(ServerError("GBIF occurrence search response could not be parsed: ${ex.message}"))
                }

                results
                    .asSequence()
                    .filter { it.occurrenceStatus != Occurrence.OccurrenceStatus.ABSENT }
                    .mapNotNull { it.toObservation(taxonId) }
                    .toList()
            }
        }

    private fun Occurrence.toObservation(taxonId: Long): Observation? {
        val gbifId = key ?: return null
        val images = media.orEmpty().mapNotNull { it.toMediaItem(taxonId, license) }
        if (images.isEmpty()) return null

        return either<ValidationErrors, Observation> {
            CachedObservation.of(
                id = 0L,
                taxonId = taxonId,
                gbifRef = GbifReference.of(
                    gbifId = gbifId,
                    datasetKey = datasetKey,
                    institutionCode = institutionCode.trimmedOrNull(),
                    sourceUrl = sourceUrl(),
                ),
                eventDate = eventDate?.from?.toLocalDateOrNull() ?: LocalDate.now(),
                eventTime = localEventTime(),
                recordedBy = recordedBy,
                location = Location(
                    decimalLatitude = decimalLatitude,
                    decimalLongitude = decimalLongitude,
                    geodeticDatum = geodeticDatum,
                    coordinateUncertaintyInMeters = coordinateUncertaintyInMeters,
                    countryCode = countryCode?.value,
                    locality = preciseLocality(),
                ),
                identification = Identification(
                    identifiedBy = identifiedBy,
                    dateIdentified = dateIdentified?.toLocalDateOrNull(),
                ),
                media = images,
            )
        }.getOrNull()
    }

    private fun MediaObject.toMediaItem(taxonId: Long, occurrenceLicense: Occurrence.License?): MediaItem? {
        val mediaUrl = identifier ?: return null
        val mediaType = when (type) {
            MediaObject.Type.STILL_IMAGE, null -> MediaType.STILL_IMAGE
            MediaObject.Type.MOVING_IMAGE -> MediaType.MOVING_IMAGE
            MediaObject.Type.SOUND -> MediaType.SOUND
            MediaObject.Type.INTERACTIVE_RESOURCE -> MediaType.INTERACTIVE_RESOURCE
        }

        // GBIF exposes the media licence as a verbatim string, almost always a Creative Commons URL
        // (e.g. http://creativecommons.org/licenses/by-nc/4.0/). It is the real, per-image licence,
        // so prefer it; fall back to the occurrence-level licence only when the media declares none.
        val resolvedLicense = licenseTypeFromUrl(license) ?: occurrenceLicense.toLicenseType()

        return either<ValidationErrors, MediaItem> {
            MediaItem.of(
                id = 0L,
                taxonId = taxonId,
                type = mediaType,
                url = mediaUrl,
                license = License(
                    type = resolvedLicense,
                    rightsHolder = rightsHolder ?: creator,
                    attributionRequired = true,
                    sourceUrl = license,
                ),
                format = format,
                title = title,
                creator = creator,
                source = source,
                createdDate = created?.toLocalDateOrNull(),
            )
        }.getOrNull()
    }

    /**
     * Maps a verbatim media licence string to a [LicenseType]. GBIF's Multimedia extension gives the
     * licence as free text — nearly always a Creative Commons URL — so we match on the licence path
     * rather than an exact code. Returns null for a blank/unrecognised value so the caller can fall
     * back to the occurrence-level licence.
     *
     * ponytail: -nd (NoDerivatives) variants collapse onto their -by/-nc base — we only ever display
     * images, never derive from them, so the distinction doesn't matter here; split them out if it
     * ever does.
     */
    private fun licenseTypeFromUrl(raw: String?): LicenseType? {
        val s = raw?.trim()?.lowercase()?.ifBlank { null } ?: return null
        // GBIF media licences arrive as free text: URLs, but also labels such as "CC BY-NC 4.0",
        // "CC0 1.0" or "CC_BY_4_0". Normalise separators so one pattern set covers them all.
        val normalized = s.replace('_', '-').replace(' ', '-')
        return when {
            "publicdomain" in normalized || "cc0" in normalized -> LicenseType.CC0
            "by-nc-sa" in normalized -> LicenseType.CC_BY_NC_SA
            "by-nc" in normalized -> LicenseType.CC_BY_NC
            "by-sa" in normalized -> LicenseType.CC_BY_SA
            "licenses/by" in normalized || "cc-by" in normalized -> LicenseType.CC_BY
            "copyright" in normalized || "all-rights-reserved" in normalized -> LicenseType.ALL_RIGHTS_RESERVED
            else -> null
        }
    }

    private fun Occurrence.License?.toLicenseType(): LicenseType = when (this) {
        Occurrence.License.CC0_1_0 -> LicenseType.CC0
        Occurrence.License.CC_BY_4_0 -> LicenseType.CC_BY
        Occurrence.License.CC_BY_NC_4_0 -> LicenseType.CC_BY_NC
        Occurrence.License.UNSUPPORTED -> LicenseType.ALL_RIGHTS_RESERVED
        Occurrence.License.UNSPECIFIED, null -> LicenseType.UNKNOWN
    }

    private fun String.toLocalDateOrNull(): LocalDate? = runCatching { LocalDate.parse(take(10)) }.getOrNull()

    /**
     * The time the plant was seen, as the local time of the place. `eventTime` comes as published
     * (`10:59:13+02:00`, `14:35`, sometimes an interval): the offset is dropped on purpose, because
     * the app shows the time at which the observer saw the plant there. Without `eventTime`, the
     * time part of `eventDate` is used, except midnight, which GBIF also writes for a date-only record.
     */
    private fun Occurrence.localEventTime(): LocalTime? =
        eventTime?.toLocalTimeOrNull()
            ?: eventDate?.from
                ?.substringAfter('T', missingDelimiterValue = "")
                ?.toLocalTimeOrNull()
                ?.takeIf { it != LocalTime.MIDNIGHT }

    private fun String.toLocalTimeOrNull(): LocalTime? {
        val match = LOCAL_TIME.find(trim()) ?: return null
        val (hour, minute, second) = match.destructured
        return runCatching { LocalTime.of(hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt()) }.getOrNull()
    }

    /** The most precise place name, in the language of the source: never translated, never geocoded. */
    private fun Occurrence.preciseLocality(): String? =
        locality.trimmedOrNull() ?: verbatimLocality.trimmedOrNull() ?: stateProvince.trimmedOrNull()

    /** The record's page on the publisher's site: `references`, else `occurrenceID`, if it is a web URL. */
    private fun Occurrence.sourceUrl(): String? =
        listOf(references, occurrenceID)
            .mapNotNull { it.trimmedOrNull() }
            .firstOrNull { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

    private fun String?.trimmedOrNull(): String? = this?.trim()?.ifEmpty { null }

    private companion object {
        /** `HH:mm[:ss]` at the start of the value; anything after it (offset, interval end) is ignored. */
        val LOCAL_TIME = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?""")

        // The GBIF licenses that permit reuse — the server-side mirror of the domain's
        // License.allowsReuse() rule. Keep in sync with [toLicense] / LicenseType.
        val REUSABLE_LICENSES = listOf(
            SearchingOccurrencesApi.LicenseSearchOccurrence.CC0_1_0,
            SearchingOccurrencesApi.LicenseSearchOccurrence.CC_BY_4_0,
            SearchingOccurrencesApi.LicenseSearchOccurrence.CC_BY_NC_4_0,
        )
    }
}
