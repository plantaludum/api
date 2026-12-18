package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

internal enum class DownloadProblem { MISSING_ACCOUNT, QUOTA, REFUSED, UNCERTAIN, UNAVAILABLE, OVERSIZE, INVALID_ARCHIVE }

internal data class DownloadFailure(
    val problem: DownloadProblem,
    val status: Int? = null,
    val retryAfter: Duration? = null,
)

internal data class SavedTaxonObservationsEnrichmentArchive(val path: Path, val sha256: String)

internal data class ConfirmedColSubspecies(
    val key: String, val speciesKey: String, val scientificName: String, val authorship: String?,
)

internal enum class TaxonEstimateFailure { TAXON_NOT_FOUND, INVALID_FILTER, TAXON_UNVERIFIED }

internal data class DownloadHistory(val matchingKeys: Set<String>, val active: Boolean)

internal interface TaxonObservationsEnrichmentDownloadPort {
    suspend fun confirmSubspecies(checklist: String, key: String, species: String): Either<DownloadFailure, ConfirmedColSubspecies?> =
        Either.Right(null)
    val accountAvailable: Boolean
    val accountFingerprint: String
    fun fingerprint(filter: GbifOccurrenceFilter): String
    suspend fun estimate(filter: GbifOccurrenceFilter): Either<DownloadFailure, Long>
    suspend fun diagnose(filter: GbifOccurrenceFilter): Either<DownloadFailure, Boolean>
    suspend fun submit(filter: GbifOccurrenceFilter): Either<DownloadFailure, String>
    suspend fun poll(key: String): Either<DownloadFailure, GbifDownloadStatus>
    suspend fun history(filter: GbifOccurrenceFilter, since: Instant, until: Instant): Either<DownloadFailure, DownloadHistory>
    suspend fun download(url: String, target: Path, expectedSize: Long?): Either<DownloadFailure, SavedTaxonObservationsEnrichmentArchive>
}
