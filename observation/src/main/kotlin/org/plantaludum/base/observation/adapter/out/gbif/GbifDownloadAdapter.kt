package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import arrow.core.raise.either
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.plantaludum.base.observation.application.port.out.GbifDownloadPort
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.base.observation.application.port.out.GbifTaxonSelection
import org.plantaludum.base.observation.application.port.out.ConfirmedColSubspecies
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadHistory
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDownloadPort
import org.plantaludum.base.observation.application.port.out.SavedTaxonObservationsEnrichmentArchive
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.gbif.sdk.GbifClient
import org.plantaludum.gbif.sdk.occurrence.api.SearchingOccurrencesApi
import java.nio.file.Files
import java.net.URI
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.HexFormat
import java.util.zip.ZipException
import java.util.zip.ZipFile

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
    private val downloadClient: HttpClient = gbifClient.httpClient,
    private val maxCompressedBytes: Long = 5L * 1024 * 1024 * 1024,
    private val maxExpandedBytes: Long = 50L * 1024 * 1024 * 1024,
) : GbifDownloadPort, TaxonObservationsEnrichmentDownloadPort {

    private val api = baseUrl.trimEnd('/') + "/v1"
    override val accountAvailable get() = username.isNotBlank() && password.isNotBlank()
    override val accountFingerprint: String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(username.toByteArray()))

    override fun fingerprint(filter: GbifOccurrenceFilter): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(predicate(filter).toByteArray()))

    override suspend fun estimate(filter: GbifOccurrenceFilter): Either<DownloadFailure, Long> =
        enrichmentCall(DownloadProblem.UNAVAILABLE) {
            val response = gbifClient.httpClient.get("$api/occurrence/search") {
                filter.datasetKey?.let { parameter("datasetKey", it) }
                if (filter.humanObservationsOnly) parameter("basisOfRecord", "HUMAN_OBSERVATION")
                filter.selection.keys.forEach { parameter("taxonKey", it) }
                parameter("checklistKey", filter.checklistKey)
                parameter("mediaType", STILL_IMAGE)
                parameter("occurrenceStatus", "PRESENT")
                filter.licenses.forEach { parameter("license", it) }
                parameter("limit", 0)
            }
            if (!response.status.isSuccess()) raise(httpFailure(response.status.value, response.headers[HttpHeaders.RetryAfter]))
            Json.parseToJsonElement(response.bodyAsText()).jsonObject.long("count")?.takeIf { it >= 0 }
                ?: raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
        }

    override suspend fun diagnose(filter: GbifOccurrenceFilter): Either<DownloadFailure, Boolean> =
        enrichmentCall(DownloadProblem.UNAVAILABLE) {
            val key = filter.selection.keys.single().encodeURLPathPart()
            val response = gbifClient.httpClient.get("${baseUrl.trimEnd('/')}/v2/taxon/${filter.checklistKey}/$key")
            when (response.status.value) {
                404 -> false
                200 -> {
                    if (Json.parseToJsonElement(response.bodyAsText()) !is JsonObject) {
                        raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
                    }
                    true
                }
                else -> raise(httpFailure(response.status.value, response.headers[HttpHeaders.RetryAfter]))
            }
        }

    override suspend fun confirmSubspecies(
        checklist: String, key: String, species: String,
    ): Either<DownloadFailure, ConfirmedColSubspecies?> = enrichmentCall(DownloadProblem.UNAVAILABLE) {
        val response = gbifClient.httpClient.get("${baseUrl.trimEnd('/')}/v2/taxon/${checklist.encodeURLPathPart()}/${key.encodeURLPathPart()}")
        if (response.status.value == 404) return@enrichmentCall null
        if (!response.status.isSuccess()) raise(httpFailure(response.status.value, response.headers[HttpHeaders.RetryAfter]))
        val taxon = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        val name = taxon.string("scientificName")?.takeIf { it.isNotBlank() } ?: return@enrichmentCall null
        if (taxon.string("taxonID") != key || taxon.string("datasetKey") != checklist ||
            taxon.string("parentNameUsageID") != species || taxon.string("taxonRank") != "SUBSPECIES" ||
            taxon.string("taxonomicStatus") != "ACCEPTED") return@enrichmentCall null
        ConfirmedColSubspecies(key, species, name, taxon.string("scientificNameAuthorship"))
    }

    override suspend fun submit(filter: GbifOccurrenceFilter): Either<DownloadFailure, String> =
        enrichmentCall(DownloadProblem.UNCERTAIN) {
            if (!accountAvailable) raise(DownloadFailure(DownloadProblem.MISSING_ACCOUNT))
            val response = downloadClient.post("$api/occurrence/download/request") {
                timeout { requestTimeoutMillis = 15_000 }
                header(HttpHeaders.Authorization, credentials())
                contentType(ContentType.Application.Json)
                setBody(predicate(filter))
            }
            val status = response.status.value
            when (status) {
                201 -> response.bodyAsText().trim().takeIf(DOWNLOAD_KEY::matches)
                    ?: raise(DownloadFailure(DownloadProblem.UNCERTAIN))
                400, 401, 403 -> raise(DownloadFailure(DownloadProblem.REFUSED, status))
                420, 429 -> raise(DownloadFailure(DownloadProblem.QUOTA, status, retryAfterHeader(response.headers[HttpHeaders.RetryAfter])))
                else -> raise(DownloadFailure(DownloadProblem.UNCERTAIN, status))
            }
        }

    override suspend fun poll(key: String): Either<DownloadFailure, GbifDownloadStatus> =
        enrichmentCall(DownloadProblem.UNAVAILABLE) {
            val response = gbifClient.httpClient.get("$api/occurrence/download/${key.encodeURLPathPart()}")
            if (!response.status.isSuccess()) raise(httpFailure(response.status.value, response.headers[HttpHeaders.RetryAfter]))
            val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
            if (json.string("key") != key) raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
            GbifDownloadStatus(
                key, json.string("status") ?: raise(DownloadFailure(DownloadProblem.UNAVAILABLE)),
                json.long("totalRecords")?.takeIf { it >= 0 }, json.long("size")?.takeIf { it >= 0 },
                json.string("downloadLink"), json.string("doi"),
            )
        }

    override suspend fun history(
        filter: GbifOccurrenceFilter,
        since: Instant,
        until: Instant,
    ): Either<DownloadFailure, DownloadHistory> = enrichmentCall(DownloadProblem.UNAVAILABLE) {
        if (!accountAvailable) raise(DownloadFailure(DownloadProblem.MISSING_ACCOUNT))
        val expectedBody = Json.parseToJsonElement(predicate(filter)).jsonObject
        val expected = normalizePredicate(expectedBody["predicate"])
        val keys = mutableSetOf<String>()
        var active = false
        var offset = 0
        repeat(100) {
            val response = gbifClient.httpClient.get("$api/occurrence/download/user/${username.encodeURLPathPart()}") {
                header(HttpHeaders.Authorization, credentials())
                parameter("limit", 100)
                parameter("offset", offset)
            }
            if (!response.status.isSuccess()) raise(httpFailure(response.status.value, response.headers[HttpHeaders.RetryAfter]))
            val page = Json.parseToJsonElement(response.bodyAsText()).jsonObject
            val results = page["results"] as? JsonArray ?: raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
            for (item in results) {
                val data = item.jsonObject
                if (data.string("status") !in TERMINAL_STATUSES) active = true
                val request = data["request"] as? JsonObject ?: continue
                val created = data.string("created")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: continue
                if (created < since || created > until) continue
                if (request.string("creator") != username || request.string("format") != "DWCA" ||
                    request.string("checklistKey") != filter.checklistKey || normalizePredicate(request["predicate"]) != expected
                ) continue
                data.string("key")?.takeIf(DOWNLOAD_KEY::matches)?.let(keys::add)
            }
            if ((page["endOfRecords"] as? JsonPrimitive)?.booleanOrNull == true) return@enrichmentCall DownloadHistory(keys, active)
            if (results.isEmpty()) raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
            offset += results.size
        }
        raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
    }

    override suspend fun download(url: String, target: Path, expectedSize: Long?): Either<DownloadFailure, SavedTaxonObservationsEnrichmentArchive> =
        enrichmentCall(DownloadProblem.UNAVAILABLE) {
            var link = URI(url)
            if (!isTrustedArchiveLink(link)) raise(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
            val partial = target.resolveSibling(target.fileName.toString() + ".part")
            Files.createDirectories(target.toAbsolutePath().parent, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            if (expectedSize != null && expectedSize > maxCompressedBytes) raise(DownloadFailure(DownloadProblem.OVERSIZE))
            val disk = Files.getFileStore(partial.parent)
            if (disk.usableSpace < (expectedSize ?: READ_BUFFER.toLong())) {
                raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
            }
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                var redirects = 0
                var received = false
                // GBIF redirects the archive link. The client follows nothing by itself, so that every hop is checked.
                while (!received) {
                    downloadClient.prepareGet(link.toString()).execute { response ->
                        if (response.status.value in REDIRECT_STATUSES) {
                            val location = response.headers[HttpHeaders.Location]
                            val next = location?.let(link::resolve)
                            if (next == null || !isTrustedArchiveLink(next) || redirects++ >= MAX_REDIRECTS) {
                                raise(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
                            }
                            link = next
                        } else {
                            if (!response.status.isSuccess()) {
                                raise(httpFailure(response.status.value, response.headers[HttpHeaders.RetryAfter]))
                            }
                            DigestInputStream(response.bodyAsChannel().toInputStream(), digest).use { input ->
                                Files.newOutputStream(partial).use { output ->
                                    val buffer = ByteArray(READ_BUFFER)
                                    var written = 0L
                                    var nextSpaceCheck = SPACE_CHECK_STEP
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        written += count
                                        if (written > maxCompressedBytes) raise(DownloadFailure(DownloadProblem.OVERSIZE))
                                        if (written >= nextSpaceCheck) {
                                            if (disk.usableSpace < READ_BUFFER) raise(DownloadFailure(DownloadProblem.UNAVAILABLE))
                                            nextSpaceCheck += SPACE_CHECK_STEP
                                        }
                                        output.write(buffer, 0, count)
                                    }
                                    if (expectedSize != null && written != expectedSize) raise(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
                                }
                            }
                            received = true
                        }
                    }
                }
                try {
                    ZipFile(partial.toFile()).use { zip ->
                        if (zip.getEntry("occurrence.txt") == null) raise(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
                        var expanded = 0L
                        zip.entries().asSequence().forEach { entry ->
                            if (entry.size < 0 || entry.size > maxExpandedBytes - expanded) raise(DownloadFailure(DownloadProblem.OVERSIZE))
                            expanded += entry.size
                        }
                    }
                } catch (_: ZipException) {
                    raise(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
                }
                Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                SavedTaxonObservationsEnrichmentArchive(target, HexFormat.of().formatHex(digest.digest()))
            } finally {
                Files.deleteIfExists(partial)
            }
        }

    private fun isTrustedArchiveLink(link: URI): Boolean {
        val origin = URI(baseUrl)
        if (link.userInfo != null || !(link.host == origin.host || link.host?.endsWith(".gbif.org") == true)) return false
        return link.scheme == "https" || (link.scheme == origin.scheme && link.host == origin.host && link.port == origin.port)
    }

    private fun credentials() = "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray())

    private fun normalizePredicate(value: JsonElement?): JsonElement? = when (value) {
        // GBIF echoes defaults and empty fields that the request did not send.
        is JsonObject -> JsonObject(value.filterNot { (key, child) ->
            child is JsonNull || key == "matchCase" && (child as? JsonPrimitive)?.booleanOrNull == false
        }.mapValues { (key, child) ->
            if (key == "value" && value.string("key") == "OCCURRENCE_STATUS" && child == JsonPrimitive("DETECTED")) {
                return@mapValues JsonPrimitive("PRESENT")
            }
            if (key in setOf("predicates", "values") && child is JsonArray) {
                JsonArray(child.mapNotNull(::normalizePredicate).sortedBy(JsonElement::toString))
            } else normalizePredicate(child) ?: child
        }.toSortedMap())
        else -> value
    }

    private fun httpFailure(status: Int, retry: String?) = DownloadFailure(
        when (status) {
            420, 429 -> DownloadProblem.QUOTA
            400, 401, 403, 404, 414 -> DownloadProblem.REFUSED
            else -> DownloadProblem.UNAVAILABLE
        },
        status, retryAfterHeader(retry),
    )

    private suspend fun <T> enrichmentCall(problem: DownloadProblem, action: suspend arrow.core.raise.Raise<DownloadFailure>.() -> T):
        Either<DownloadFailure, T> = withContextIO {
        either {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                raise(DownloadFailure(problem))
            }
        }
    }

    override suspend fun count(filter: GbifOccurrenceFilter): Either<WorkflowError, Long> = call("GBIF occurrence count") {
        val response = gbifClient.occurrence.search.searchOccurrence(
            datasetKey = listOfNotNull(filter.datasetKey),
            taxonKey = filter.selection.keys,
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
                        filter.datasetKey?.let { add(equalsPredicate("DATASET_KEY", it)) }
                        if (filter.humanObservationsOnly) add(equalsPredicate("BASIS_OF_RECORD", "HUMAN_OBSERVATION"))
                        add(
                            buildJsonObject {
                                when (val selection = filter.selection) {
                                    is GbifTaxonSelection.Root -> put("type", "equals")
                                    is GbifTaxonSelection.Species -> put("type", "in")
                                }
                                put("key", "TAXON_KEY")
                                when (val selection = filter.selection) {
                                    is GbifTaxonSelection.Root -> put("value", selection.key)
                                    is GbifTaxonSelection.Species -> put(
                                        "values",
                                        buildJsonArray { selection.keys.forEach { add(JsonPrimitive(it)) } },
                                    )
                                }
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
        const val READ_BUFFER = 64 * 1024
        const val MAX_REDIRECTS = 3
        val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        const val SPACE_CHECK_STEP = 64L * 1024 * 1024
        val DOWNLOAD_KEY = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,127}")
        val TERMINAL_STATUSES = setOf("SUCCEEDED", "FAILED", "KILLED", "CANCELLED", "FILE_ERASED")
    }
}
