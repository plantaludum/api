package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import arrow.core.raise.Raise
import arrow.core.raise.context.raise
import arrow.core.raise.either
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.plantaludum.base.observation.application.port.out.GbifDatasetReadError
import org.plantaludum.base.observation.application.port.out.GbifDatasetRecord
import org.plantaludum.base.observation.application.port.out.ReadGbifDatasetPort
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.gbif.sdk.GbifClient

/**
 * Reads datasets and organizations from the GBIF registry, which needs no GBIF account.
 *
 * The responses are read as JSON documents and not as the models of the GBIF client: GBIF gives
 * the licence of a dataset as the address of its deed, which the `license` enumeration of the
 * client model cannot hold, so the client would read every licence as missing.
 */
internal class GbifDatasetRegistryAdapter(
    private val gbifClient: GbifClient,
) : ReadGbifDatasetPort {

    override suspend fun readDataset(datasetKey: String): Either<GbifDatasetReadError, GbifDatasetRecord> = withContextIO {
        either {
            val dataset = document { gbifClient.registry.datasets.getDataset(datasetKey).response }
            GbifDatasetRecord(
                title = dataset.text("title"),
                doi = dataset.text("doi"),
                license = dataset.text("license"),
                citation = (dataset["citation"] as? JsonObject)?.text("text"),
                publishingOrganizationKey = dataset.text("publishingOrganizationKey"),
            )
        }
    }

    override suspend fun readPublisherName(organizationKey: String): Either<GbifDatasetReadError, String?> = withContextIO {
        either {
            document { gbifClient.registry.organizations.getOrganization(organizationKey).response }.text("title")
        }
    }

    context(_: Raise<GbifDatasetReadError>)
    private suspend fun document(call: suspend () -> HttpResponse): JsonObject {
        val response = try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            raise(GbifDatasetReadError.Unavailable())
        }
        when (val status = response.status.value) {
            200 -> Unit
            404 -> raise(GbifDatasetReadError.NotFound)
            else -> raise(GbifDatasetReadError.Unavailable(status))
        }
        return try {
            gbifClient.json.parseToJsonElement(response.bodyAsText()) as? JsonObject
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: raise(GbifDatasetReadError.Unreadable)
    }

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }
}
