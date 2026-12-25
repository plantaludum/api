package org.plantaludum.base.observation.application.port.out

import arrow.core.Either

/** What the GBIF registry gives for one dataset. A null field is one that GBIF does not give. */
internal data class GbifDatasetRecord(
    val title: String?,
    val doi: String?,
    val license: String?,
    val citation: String?,
    val publishingOrganizationKey: String?,
)

internal sealed interface GbifDatasetReadError {
    /** GBIF does not know the key. */
    data object NotFound : GbifDatasetReadError

    /** GBIF did not answer, or answered with [status]. */
    data class Unavailable(val status: Int? = null) : GbifDatasetReadError

    /** GBIF answered `200` with a body that is not the expected document. */
    data object Unreadable : GbifDatasetReadError
}

/**
 * Outbound to the GBIF registry. The name of the publisher of a dataset is not part of the
 * dataset: it is the title of its publishing organization, which is a second reading.
 */
internal interface ReadGbifDatasetPort {
    suspend fun readDataset(datasetKey: String): Either<GbifDatasetReadError, GbifDatasetRecord>

    /** The name of the organization, or null when GBIF gives it without a name. */
    suspend fun readPublisherName(organizationKey: String): Either<GbifDatasetReadError, String?>
}
