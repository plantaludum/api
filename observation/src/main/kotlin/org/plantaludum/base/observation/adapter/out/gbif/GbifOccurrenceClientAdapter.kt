package org.plantaludum.base.observation.adapter.out.gbif

import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import arrow.core.Either
import arrow.core.raise.either
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.RawOccurrencePage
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
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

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
    private val baseUrl: String = GbifClient.PROD_BASE_URL,
) : GbifOccurrenceClientPort {
    private val log = structuredLogger(GbifOccurrenceClientAdapter::class)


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

    override suspend fun fetchEnrichmentPage(taxonId: String, limit: Int, offset: Int): Either<DownloadFailure, RawOccurrencePage> =
        withContextIO {
            either {
                try {
                    val url = baseUrl.trimEnd('/').removeSuffix("/v1") + "/v1/occurrence/search"
                    val response = gbifClient.httpClient.get(url) {
                        parameter("taxonKey", taxonId)
                        parameter("checklistKey", checklistKey)
                        parameter("mediaType", "StillImage")
                        parameter("occurrenceStatus", "PRESENT")
                        parameter("basisOfRecord", "HUMAN_OBSERVATION")
                        REUSABLE_LICENSES.forEach { parameter("license", it.name) }
                        parameter("limit", limit)
                        parameter("offset", offset)
                    }
                    val code = response.status.value
                    if (code != 200) raise(
                        DownloadFailure(
                            if (code == 429 || code == 420) DownloadProblem.QUOTA else DownloadProblem.UNAVAILABLE,
                            code, retryAfterHeader(response.headers[HttpHeaders.RetryAfter]),
                        ),
                    )
                    val body = gbifClient.json.parseToJsonElement(response.bodyAsText()).jsonObject
                    val rows = body["results"] as? JsonArray ?: raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
                    val ended = (body["endOfRecords"] as? JsonPrimitive)?.booleanOrNull
                        ?: raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
                    if (rows.size > limit) raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
                    val statuses = mutableMapOf<String, Int>()
                    val rejects = mutableMapOf<String, Int>()
                    val speciesHints = mutableMapOf<Long, String>()
                    val subspeciesIds = mutableSetOf<String>()
                    val observations = buildList {
                        for (item in rows) {
                            val raw = item as? JsonObject
                            val status = (raw?.get("occurrenceStatus") as? JsonPrimitive)?.contentOrNull ?: "<missing>"
                            statuses.merge(status, 1, Int::plus)
                            val record = raw?.let {
                                val normalized = if (status == "DETECTED") {
                                    JsonObject(it + ("occurrenceStatus" to JsonPrimitive("PRESENT")))
                                } else it
                                runCatching { gbifClient.json.decodeFromJsonElement(Occurrence.serializer(), normalized) }.getOrNull()
                            }
                            val classification = (raw?.get("classifications") as? JsonObject)?.get(checklistKey) as? JsonObject
                            val accepted = classification?.get("acceptedUsage") as? JsonObject
                            val exact = (accepted?.get("key") as? JsonPrimitive)?.contentOrNull
                            val rank = (accepted?.get("rank") as? JsonPrimitive)?.contentOrNull
                            val ancestry = classification?.get("classification") as? JsonArray
                            val species = ancestry.orEmpty().filterIsInstance<JsonObject>()
                                .firstOrNull { (it["rank"] as? JsonPrimitive)?.contentOrNull == "SPECIES" }
                                ?.get("key") as? JsonPrimitive
                            if (record?.key != null && rank == "SUBSPECIES" && exact != null) subspeciesIds.add(exact)
                            if (record?.key != null) {
                                (if (rank == "SPECIES") exact else species?.contentOrNull)?.let { speciesHints[record.key!!] = it }
                            }
                            val rejected = when {
                                raw == null -> "MALFORMED_RECORD"
                                status != "PRESENT" && status != "DETECTED" -> "OCCURRENCE_STATUS"
                                record == null || record.key == null -> "MALFORMED_RECORD"
                                record.basisOfRecord != Occurrence.BasisOfRecord.HUMAN_OBSERVATION -> "BASIS_OF_RECORD"
                                record.datasetKey?.let { runCatching { UUID.fromString(it) }.isSuccess } != true -> "DATASET"
                                record.eventDate?.from?.toLocalDateOrNull() == null -> "EVENT_DATE"
                                else -> {
                                    val observation = record.toObservation(taxonId, strict = true)
                                    if (observation?.hasUsableMedia() != true) {
                                        if (observation != null) add(observation)
                                        "NO_REUSABLE_MEDIA"
                                    } else {
                                        add(observation)
                                        null
                                    }
                                }
                            }
                            if (rejected != null) rejects.merge(rejected, 1, Int::plus)
                        }
                    }
                    RawOccurrencePage(observations, rows.size, ended, statuses, rejects, speciesHints, subspeciesIds)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    log.atWarn {
                        message = "GBIF enrichment occurrence page failed"
                        fields(LogFields.ERROR_TYPE to failure.javaClass.simpleName)
                    }
                    raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
                }
            }
        }

    private fun Occurrence.toObservation(requestedTaxonId: String, strict: Boolean = false): Observation? {
        val gbifId = key ?: return null
        val taxonId = exactTaxonId() ?: requestedTaxonId
        val images = media.orEmpty().mapNotNull { it.toMediaItem(taxonId, license, strict) }
            .filterNot { strict && it.isUndocumented() }
            .groupBy { it.url.value }.values.flatMap { candidates ->
                val nd = candidates.firstOrNull { it.license.type == LicenseType.NO_DERIVATIVES }
                if (nd != null) listOf(nd)
                else if (strict) candidates.distinctBy { it.license.type to it.license.rightsHolder }
                    .singleOrNull()?.takeIf { it.isReusableImage() }?.let(::listOf).orEmpty()
                else candidates
        }
        if (images.isEmpty()) return null
        val date = eventDate?.from?.toLocalDateOrNull() ?: if (strict) return null else LocalDate.now()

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
                eventDate = date,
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

    private fun MediaObject.toMediaItem(taxonId: String, occurrenceLicense: Occurrence.License?, strict: Boolean = false): MediaItem? {
        val mediaUrl = identifier ?: return null
        if (strict && (type != MediaObject.Type.STILL_IMAGE || !OccurrenceText.isWebUrl(mediaUrl))) return null
        val mediaType = when (type) {
            MediaObject.Type.STILL_IMAGE, null -> MediaType.STILL_IMAGE
            MediaObject.Type.MOVING_IMAGE -> MediaType.MOVING_IMAGE
            MediaObject.Type.SOUND -> MediaType.SOUND
            MediaObject.Type.INTERACTIVE_RESOURCE -> MediaType.INTERACTIVE_RESOURCE
        }

        // GBIF exposes the media licence as a verbatim string, almost always a Creative Commons URL
        // (e.g. http://creativecommons.org/licenses/by-nc/4.0/). It is the real, per-image licence,
        // so prefer it; fall back to the occurrence-level licence only when the media declares none.
        val hasDeclaredLicense = !license.isNullOrBlank()
        val resolvedLicense = if (!hasDeclaredLicense) occurrenceLicense.toLicenseType()
            else LicenseType.parse(license) ?: if (strict) LicenseType.UNKNOWN else return null

        return either<ValidationErrors, MediaItem> {
            MediaItem.of(
                id = 0L,
                taxonId = taxonId,
                type = mediaType,
                url = mediaUrl,
                license = License(
                    type = resolvedLicense,
                    rightsHolder = if (strict) rightsHolder.trimmedOrNull() ?: creator.trimmedOrNull() else rightsHolder ?: creator,
                ),
                createdDate = created?.toLocalDateOrNull(),
                hasDeclaredLicense = hasDeclaredLicense,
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

internal fun retryAfterHeader(value: String?): Duration? {
    if (value == null) return null
    return value.toLongOrNull()?.takeIf { it >= 0 }?.let(Duration::ofSeconds)
        ?: runCatching { Duration.between(Instant.now(), ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()) }
            .getOrNull()?.coerceAtLeast(Duration.ZERO)
}
