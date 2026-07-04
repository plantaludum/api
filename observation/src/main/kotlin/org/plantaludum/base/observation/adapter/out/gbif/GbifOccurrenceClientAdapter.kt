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

    override suspend fun fetchObservations(taxonId: Long, limit: Int): Either<WorkflowError, List<Observation>> =
        withContextIO {
            either {
                val response = try {
                    gbifClient.occurrence.search.searchOccurrence(
                        // taxonId doubles as the GBIF usage key -- see class KDoc.
                        taxonKey = listOf(taxonId.toInt()),
                        mediaType = listOf("StillImage"),
                        occurrenceStatus = SearchingOccurrencesApi.OccurrenceStatusSearchOccurrence.PRESENT,
                        limit = limit,
                        offset = 0,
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
                gbifRef = GbifReference.of(gbifId, datasetKey),
                eventDate = eventDate?.from?.toLocalDateOrNull() ?: LocalDate.now(),
                recordedBy = recordedBy,
                location = Location(
                    decimalLatitude = decimalLatitude,
                    decimalLongitude = decimalLongitude,
                    geodeticDatum = geodeticDatum,
                    coordinateUncertaintyInMeters = coordinateUncertaintyInMeters,
                    country = country,
                    countryCode = countryCode?.value,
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

        return either<ValidationErrors, MediaItem> {
            MediaItem.of(
                id = 0L,
                taxonId = taxonId,
                type = mediaType,
                url = mediaUrl,
                license = occurrenceLicense.toLicense(rightsHolder ?: creator),
                format = format,
                title = title,
                creator = creator,
                source = source,
                createdDate = created?.toLocalDateOrNull(),
            )
        }.getOrNull()
    }

    private fun Occurrence.License?.toLicense(rightsHolder: String?): License = License(
        type = when (this) {
            Occurrence.License.CC0_1_0 -> LicenseType.CC0
            Occurrence.License.CC_BY_4_0 -> LicenseType.CC_BY
            Occurrence.License.CC_BY_NC_4_0 -> LicenseType.CC_BY_NC
            Occurrence.License.UNSUPPORTED -> LicenseType.ALL_RIGHTS_RESERVED
            Occurrence.License.UNSPECIFIED, null -> LicenseType.UNKNOWN
        },
        rightsHolder = rightsHolder,
        attributionRequired = true,
    )

    private fun String.toLocalDateOrNull(): LocalDate? = runCatching { LocalDate.parse(take(10)) }.getOrNull()
}
