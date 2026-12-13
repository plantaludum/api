package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import arrow.core.raise.either
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.plantaludum.base.observation.application.port.out.GbifDownloadPort
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.gbif.sdk.GbifClient
import org.plantaludum.gbif.sdk.occurrence.api.SearchingOccurrencesApi
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Base64

/**
 * GBIF occurrence downloads through the predicate API. The predicate is written explicitly, not
 * built from the SDK models: its JSON is the contract with GBIF and is pinned by a test.
 *
 * The `checklistKey` appears twice, as GBIF requires: at the root it sets the taxonomy of the
 * archive's taxon columns, and on the `TAXON_KEY` predicate it sets the taxonomy of the filter.
 * Without the second one GBIF reads the Catalogue of Life id `P` as a backbone key, which
 * matches nothing, and the download is empty.
 */
internal class GbifDownloadAdapter(
    private val gbifClient: GbifClient,
    private val baseUrl: String,
    private val username: String,
    private val password: String,
) : GbifDownloadPort {

    private val api = baseUrl.trimEnd('/') + "/v1"

    override suspend fun count(filter: GbifOccurrenceFilter): Either<WorkflowError, Long> = call("GBIF occurrence count") {
        val response = gbifClient.occurrence.search.searchOccurrence(
            datasetKey = listOf(filter.datasetKey),
            taxonKey = listOf(filter.rootTaxonKey),
            checklistKey = filter.checklistKey,
            mediaType = listOf(STILL_IMAGE),
            occurrenceStatus = SearchingOccurrencesApi.OccurrenceStatusSearchOccurrence.PRESENT,
            license = filter.licenses.map { SearchingOccurrencesApi.LicenseSearchOccurrence.valueOf(it) },
            limit = 0,
        )
        if (!response.success) raise(ServerError("GBIF occurrence count returned HTTP ${response.status}"))
        response.body().count ?: raise(ServerError("GBIF occurrence count returned no count"))
    }

    override suspend fun request(filter: GbifOccurrenceFilter): Either<WorkflowError, String> = call("GBIF download request") {
        if (username.isBlank() || password.isBlank()) {
            raise(ServerError("A GBIF download needs an account: set GBIF_USERNAME and GBIF_PASSWORD"))
        }
        val response = gbifClient.httpClient.post("$api/occurrence/download/request") {
            header(HttpHeaders.Authorization, "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray()))
            contentType(ContentType.Application.Json)
            setBody(predicate(filter))
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) raise(ServerError("GBIF download request returned HTTP ${response.status.value}: ${body.take(200)}"))
        body.trim().ifEmpty { raise(ServerError("GBIF download request returned no key")) }
    }

    override suspend fun status(key: String): Either<WorkflowError, GbifDownloadStatus> = call("GBIF download status") {
        val response = gbifClient.httpClient.get("$api/occurrence/download/$key")
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) raise(ServerError("GBIF download status returned HTTP ${response.status.value}"))
        val json = Json.parseToJsonElement(body).jsonObject
        GbifDownloadStatus(
            key = json.string("key") ?: key,
            status = json.string("status") ?: raise(ServerError("GBIF download $key has no status")),
            totalRecords = json.long("totalRecords"),
            sizeBytes = json.long("size"),
            downloadLink = json.string("downloadLink"),
            doi = json.string("doi"),
        )
    }

    override suspend fun save(url: String, target: Path): Either<WorkflowError, Long> = call("GBIF download") {
        val partial = target.resolveSibling(target.fileName.toString() + ".part")
        Files.createDirectories(target.toAbsolutePath().parent)
        gbifClient.httpClient.prepareGet(url).execute { response ->
            if (!response.status.isSuccess()) raise(ServerError("GBIF download returned HTTP ${response.status.value}"))
            response.bodyAsChannel().toInputStream().use { input ->
                Files.copy(input, partial, StandardCopyOption.REPLACE_EXISTING)
            }
        }
        // The archive appears under its final name only once complete.
        Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        Files.size(target)
    }

    override fun predicate(filter: GbifOccurrenceFilter): String = buildJsonObject {
        put("format", "DWCA")
        put("sendNotification", false)
        put("checklistKey", filter.checklistKey)
        put(
            "predicate",
            buildJsonObject {
                put("type", "and")
                put(
                    "predicates",
                    buildJsonArray {
                        add(equalsPredicate("DATASET_KEY", filter.datasetKey))
                        add(
                            buildJsonObject {
                                put("type", "equals")
                                put("key", "TAXON_KEY")
                                put("value", filter.rootTaxonKey)
                                put("checklistKey", filter.checklistKey)
                            },
                        )
                        add(equalsPredicate("MEDIA_TYPE", STILL_IMAGE))
                        add(equalsPredicate("OCCURRENCE_STATUS", "PRESENT"))
                        add(
                            buildJsonObject {
                                put("type", "in")
                                put("key", "LICENSE")
                                put("values", buildJsonArray { filter.licenses.forEach { add(JsonPrimitive(it)) } })
                            },
                        )
                    },
                )
            },
        )
    }.toString()

    private fun equalsPredicate(key: String, value: String) = buildJsonObject {
        put("type", "equals")
        put("key", key)
        put("value", value)
    }

    private suspend fun <T> call(what: String, block: suspend arrow.core.raise.Raise<WorkflowError>.() -> T): Either<WorkflowError, T> =
        withContextIO {
            either {
                try {
                    block()
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    raise(ServerError("$what failed: ${ex.message}"))
                }
            }
        }

    private fun JsonObject.string(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(name: String): Long? = (get(name) as? JsonPrimitive)?.longOrNull

    private companion object {
        const val STILL_IMAGE = "StillImage"
    }
}
