package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.base.observation.domain.OccurrenceText
import org.plantaludum.base.observation.domain.OccurrenceText.trimmedOrNull
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.gbif.sdk.GbifClient
import org.plantaludum.gbif.sdk.occurrence.api.SearchingOccurrencesApi
import org.plantaludum.gbif.sdk.occurrence.model.MediaObject
import org.plantaludum.gbif.sdk.occurrence.model.Occurrence
import java.time.LocalDate

/**
 * The real GBIF ACL: translates the GBIF Occurrence API's DTOs
 * ([Occurrence]/[MediaObject]) into our own [Observation]/[MediaItem].
 * Occurrences that fail domain validation, or have no usable image media
 * left after mapping, are dropped rather than failing the whole batch — one
 * malformed upstream record shouldn't block ingestion of the rest.
 */
internal class GbifOccurrenceClientAdapter(
    private val gbifClient: GbifClient,
    private val checklistKey: String,
) : GbifOccurrenceClientPort {

    override suspend fun fetchObservations(taxonId: String, limit: Int, offset: Int): Either<WorkflowError, List<Observation>> =
        withContextIO {
            either {
                val response = try {
                    gbifClient.occurrence.search.searchOccurrence(
                        taxonKey = listOf(taxonId),
                        checklistKey = checklistKey,
                        mediaType = listOf("StillImage"),
                        // Server-side reuse filter: only pull occurrences whose license lets us
                        // re-display their images, so we never spend a fetch on media we'd drop.
                        license = REUSABLE_LICENSES,
                        // Photographs taken in the field only: herbarium sheets and other preserved
                        // specimens do not help to recognise a living plant.
                        basisOfRecord = listOf(SearchingOccurrencesApi.BasisOfRecordSearchOccurrence.HUMAN_OBSERVATION),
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
                    // The query already filters, so this only matters if GBIF ignores the parameter.
                    .filter { it.basisOfRecord == null || it.basisOfRecord == Occurrence.BasisOfRecord.HUMAN_OBSERVATION }
                    .mapNotNull { it.toObservation(taxonId) }
                    .toList()
            }
        }

    private fun Occurrence.toObservation(requestedTaxonId: String): Observation? {
        val gbifId = key ?: return null
        val taxonId = exactTaxonId() ?: requestedTaxonId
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
                    sourceUrl = OccurrenceText.sourceUrl(references, occurrenceID),
                ),
                eventDate = eventDate?.from?.toLocalDateOrNull() ?: LocalDate.now(),
                eventTime = OccurrenceText.localTime(eventTime, eventDate?.from),
                recordedBy = recordedBy,
                location = Location(
                    decimalLatitude = decimalLatitude,
                    decimalLongitude = decimalLongitude,
                    countryCode = countryCode?.value,
                    locality = OccurrenceText.preciseLocality(locality, verbatimLocality, stateProvince),
                ),
                media = images,
            )
        }.getOrNull()
    }

    private fun MediaObject.toMediaItem(taxonId: String, occurrenceLicense: Occurrence.License?): MediaItem? {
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
        val resolvedLicense = LicenseType.parse(license) ?: occurrenceLicense.toLicenseType()

        return either<ValidationErrors, MediaItem> {
            MediaItem.of(
                id = 0L,
                taxonId = taxonId,
                type = mediaType,
                url = mediaUrl,
                license = License(type = resolvedLicense, rightsHolder = rightsHolder ?: creator),
                createdDate = created?.toLocalDateOrNull(),
            )
        }.getOrNull()
    }

    private fun Occurrence.License?.toLicenseType(): LicenseType = when (this) {
        Occurrence.License.CC0_1_0 -> LicenseType.CC0
        Occurrence.License.CC_BY_4_0 -> LicenseType.CC_BY
        Occurrence.License.CC_BY_NC_4_0 -> LicenseType.CC_BY_NC
        Occurrence.License.UNSUPPORTED -> LicenseType.ALL_RIGHTS_RESERVED
        Occurrence.License.UNSPECIFIED, null -> LicenseType.UNKNOWN
    }

    /**
     * The accepted taxon of the occurrence in the configured checklist, which can be below the
     * requested one (a variety of a requested species). The top-level `taxonKey` fields of the
     * record are backbone keys and are never used.
     */
    private fun Occurrence.exactTaxonId(): String? =
        classifications?.get(checklistKey)?.acceptedUsage?.key?.trim()?.takeIf { TaxonId.isValid(it) }

    private fun String.toLocalDateOrNull(): LocalDate? = runCatching { LocalDate.parse(take(10)) }.getOrNull()

    private companion object {
        // The GBIF licenses that permit reuse — the server-side mirror of the domain's
        // License.allowsReuse() rule. Keep in sync with LicenseType.
        val REUSABLE_LICENSES = listOf(
            SearchingOccurrencesApi.LicenseSearchOccurrence.CC0_1_0,
            SearchingOccurrencesApi.LicenseSearchOccurrence.CC_BY_4_0,
            SearchingOccurrencesApi.LicenseSearchOccurrence.CC_BY_NC_4_0,
        )
    }
}
