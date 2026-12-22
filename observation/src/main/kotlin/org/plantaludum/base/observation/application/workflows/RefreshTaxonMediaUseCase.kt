package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.RefreshTaxonMediaCommand
import org.plantaludum.base.observation.application.port.`in`.TaxonMediaRefreshedEvent
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshGuard
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Guarded refresh of one taxon's media cache, serving both backfills at once:
 *
 * - **A (observations with media)**: occurrences we have never cached are saved, so a taxon with no
 *   preview can gain one without waiting for a re-registration.
 * - **C (licences)**: occurrences we already cache are re-parsed from the same GBIF response, and
 *   their media rows are updated. A known licence is never degraded to UNKNOWN.
 *
 * One GBIF pass serves both, so A and C cannot diverge and a taxon costs one round trip.
 * Infrastructure failures become [RefreshOutcome.FAILED] (and a short failure TTL), never a thrown
 * exception, so a batch caller keeps going.
 */
internal class RefreshTaxonMediaUseCase(
  private val gbifOccurrenceClientPort: GbifOccurrenceClientPort,
  private val findObservationPort: FindObservationPort,
  private val observationEventPort: ObservationEventPort,
  private val mediaRefreshStatePort: MediaRefreshStatePort,
  private val taxonResolutionPort: TaxonResolutionPort,
  private val guardTtl: Duration,
  private val failedRetryTtl: Duration,
  private val maxCachedObservations: Int,
  private val clock: Clock,
) {

  private val log = structuredLogger(RefreshTaxonMediaUseCase::class)

  suspend fun execute(command: RefreshTaxonMediaCommand): Either<ApplicationError, TaxonMediaRefreshedEvent> =
    either {
      val now = clock.instant()
      // A count, not the cached rows: a taxon can hold far more observations than one refresh
      // may read. The cached rows that matter are those GBIF returns again, read by GBIF id below.
      val cachedCount = findObservationPort.countByTaxonId(command.taxonId)
        .mapLeft { it.toApplicationError() }.bind()

      if (!command.force) {
        val last = mediaRefreshStatePort.find(command.taxonId)
          .mapLeft { it.toApplicationError() }.bind()
        val due = RefreshGuard.isDue(
          last = last,
          now = now,
          ttl = guardTtl,
          failedTtl = failedRetryTtl,
        )
        if (!due) {
          return@either TaxonMediaRefreshedEvent(
            taxonId = command.taxonId,
            outcome = RefreshOutcome.SKIPPED_RECENT_ATTEMPT,
            mediaNotRefreshed = cachedCount,
            detail = "previous attempt at ${last?.at} (${last?.outcome}) is still within its TTL",
          )
        }
      }

      gbifOccurrenceClientPort.fetchObservationsPaged(
        taxonId = command.taxonId,
        target = command.fetchTarget ?: MEDIA_TARGET,
        maxPages = command.fetchPages ?: MAX_PAGES,
      ).fold(
        { error ->
          log.atWarn {
            message = "Media refresh failed"
            fields(LogFields.TAXON_ID to command.taxonId, LogFields.ERROR_MESSAGE to error.message)
          }
          record(command.taxonId, now, RefreshOutcome.FAILED, 0, 0)
          TaxonMediaRefreshedEvent(
            taxonId = command.taxonId,
            outcome = RefreshOutcome.FAILED,
            mediaNotRefreshed = cachedCount,
            detail = error.message,
          )
        },
        { fetched ->
          val cached = findObservationPort.findByGbifIds(fetched.map { it.gbifRef.gbifId })
            .mapLeft { it.toApplicationError() }.bind()
          applyRefresh(
            taxonId = command.taxonId,
            cachedCount = cachedCount,
            cached = cached,
            fetched = fetched,
            now = now,
            ceiling = (command.maxNewObservations ?: maxCachedObservations).coerceAtLeast(0),
          )
        },
      )
    }

  private suspend fun applyRefresh(
    taxonId: String,
    cachedCount: Int,
    cached: List<Observation>,
    fetched: List<Observation>,
    now: Instant,
    ceiling: Int,
  ): TaxonMediaRefreshedEvent {
    val byGbifId = fetched.associateBy { it.gbifRef.gbifId }
    val cachedIds = cached.map { it.gbifRef.gbifId }.toSet()

    // A: observations we have never seen that carry at least one reuse-permitting image, bounded
    // by the per-taxon cache ceiling (previews need one image; C still sees the whole fetched page).
    val missingSlots = (ceiling - cachedCount).coerceAtLeast(0)
    val newOnes = fetched
      .filter { it.gbifRef.gbifId !in cachedIds && it.hasUsableMedia() }
      .take(missingSlots)
    val addedResult: Either<WorkflowError, List<Observation>> =
      if (newOnes.isEmpty()) Either.Right(emptyList())
      else taxonResolutionPort.attachSpecies(newOnes, taxonId).flatMap { observationEventPort.saveAll(it) }
    addedResult.leftOrNull()?.let { error ->
      log.atWarn {
        message = "Saving refreshed observations failed"
        fields(LogFields.TAXON_ID to taxonId, "observations" to newOnes.size, LogFields.ERROR_MESSAGE to error.message)
      }
      record(taxonId, now, RefreshOutcome.FAILED, 0, 0)
      return failure(taxonId, cachedCount, error.message)
    }
    val added = addedResult.getOrNull().orEmpty()

    // C and D: observations already cached and present in this response get their media re-parsed
    // and their occurrence detail (time, place name, institution, source URL) completed.
    var licensesUpdated = 0
    var mediaUpdated = 0
    var detailUpdated = 0
    // Cached observations that GBIF did not return in this window stay untouched.
    var notRefreshed = (cachedCount - cached.size).coerceAtLeast(0)
    for (old in cached) {
      val incoming = byGbifId.getValue(old.gbifRef.gbifId)
      val merged = mergeMedia(old.media, incoming.media)
      val licenceChanges = countLicenseChanges(old.media, merged)
      val mediaChanged = licenceChanges > 0 || hasMediaChanges(old.media, merged)
      // An explicit restriction can hide the last photo without orphaning a quiz pin.
      val updatedMedia = old.withMedia(merged)
      val applyMedia = mediaChanged && (updatedMedia.hasUsableMedia() || updatedMedia.addsNdEvidenceTo(old))
      if (mediaChanged && !applyMedia) {
        log.atInfo {
          message = "Kept the media of an observation: the refreshed media have no displayable image"
          fields(LogFields.TAXON_ID to taxonId, LogFields.OBSERVATION_ID to old.gbifRef.gbifId)
        }
      }
      val detailChanged = old.occurrenceDetailDiffersFrom(incoming)
      if (!applyMedia && !detailChanged) {
        if (mediaChanged) notRefreshed++
        continue
      }
      val refreshed = old.withMedia(if (applyMedia) merged else old.media).withOccurrenceDetail(incoming)
      if (!refreshed.hasUsableMedia() && !applyMedia) {
        // A row stored before the media-only rule (no displayable image left) cannot be written
        // again; it stays as it is.
        notRefreshed++
        continue
      }
      val stored = taxonResolutionPort.attachSpecies(listOf(refreshed), taxonId)
        .flatMap { observationEventPort.refreshIfUnchanged(old, it.single()) }
      stored.leftOrNull()?.let { error ->
        log.atWarn {
          message = "Refreshing an observation failed"
          fields(
            LogFields.TAXON_ID to taxonId,
            LogFields.OBSERVATION_ID to old.gbifRef.gbifId,
            LogFields.ERROR_MESSAGE to error.message,
          )
        }
        record(taxonId, now, RefreshOutcome.FAILED, 0, 0)
        return failure(taxonId, cachedCount, error.message)
      }
      if (stored.getOrNull() != true) {
        notRefreshed++
        continue
      }
      if (applyMedia) {
        licensesUpdated += licenceChanges
        mediaUpdated++
      }
      if (detailChanged) detailUpdated++
    }

    val outcome = when {
      added.isNotEmpty() || licensesUpdated > 0 || mediaUpdated > 0 || detailUpdated > 0 -> RefreshOutcome.REFRESHED
      fetched.isEmpty() || (cachedCount == 0 && fetched.none { it.hasUsableMedia() }) -> RefreshOutcome.NOTHING_AT_SOURCE
      else -> RefreshOutcome.UP_TO_DATE
    }
    val detail = when {
      outcome == RefreshOutcome.NOTHING_AT_SOURCE && fetched.isEmpty() -> "0 occurrence with reusable media"
      outcome == RefreshOutcome.NOTHING_AT_SOURCE -> "${fetched.size} occurrences, 0 displayable media"
      outcome == RefreshOutcome.UP_TO_DATE -> "nothing new at the source"
      else -> null
    }

    record(taxonId, now, outcome, added.size, licensesUpdated)
    return TaxonMediaRefreshedEvent(
      taxonId = taxonId,
      outcome = outcome,
      observationsAdded = added.size,
      mediaLicensesUpdated = licensesUpdated,
      mediaNotRefreshed = notRefreshed,
      detail = detail,
      occurrencesDetailUpdated = detailUpdated,
    )
  }

  /**
   * Replaces cached media with the refreshed list, applying the non-degradation rule: GBIF may omit
   * a licence or rights holder that it used to publish, and that omission must not erase what we
   * already know (a known licence never becomes UNKNOWN, an old holder is kept when the new is null).
   */
  private fun mergeMedia(cached: List<MediaItem>, incoming: List<MediaItem>): List<MediaItem> {
    val previousByUrl = cached.associateBy { it.url.value }
    val incomingByUrl = incoming.groupBy { it.url.value }
    val selected = incomingByUrl.values.flatMap { photos ->
      photos.firstOrNull { it.license.type == LicenseType.NO_DERIVATIVES }?.let(::listOf) ?: photos
    }
    val refreshed = selected.map { fresh ->
      val previous = previousByUrl[fresh.url.value] ?: return@map fresh
      val previousLicense = previous.license
      val freshLicense = fresh.license
      val keepPrevious = freshLicense.type == LicenseType.UNKNOWN ||
        previousLicense.type == LicenseType.NO_DERIVATIVES && !fresh.hasDeclaredLicense
      fresh.withLicense(
        License(
          type = if (keepPrevious) previousLicense.type else freshLicense.type,
          rightsHolder = freshLicense.rightsHolder ?: previousLicense.rightsHolder,
        )
      )
    }
    val containsNd = refreshed.any { it.license.type == LicenseType.NO_DERIVATIVES }
    // A photo still of unknown licence here has no stored licence to keep, so it is refused.
    return refreshed.filterNot { it.license.type == LicenseType.UNKNOWN } + cached.filter {
      it.url.value !in incomingByUrl && (containsNd || it.license.type == LicenseType.NO_DERIVATIVES)
    }
  }

  private fun countLicenseChanges(cached: List<MediaItem>, refreshed: List<MediaItem>): Int {
    val previousByUrl = cached.associateBy { it.url.value }
    return refreshed.count { fresh ->
      val previous = previousByUrl[fresh.url.value] ?: return@count false
      previous.license.type != fresh.license.type ||
        previous.license.rightsHolder != fresh.license.rightsHolder
    }
  }

  private fun hasMediaChanges(cached: List<MediaItem>, refreshed: List<MediaItem>): Boolean =
    cached.map { it.signature() }.toSet() != refreshed.map { it.signature() }.toSet()

  private fun MediaItem.signature(): String =
    listOf(
      url.value,
      type.name,
      license.type.name,
      license.rightsHolder.orEmpty(),
    ).joinToString("|")

  private suspend fun record(
    taxonId: String,
    at: Instant,
    outcome: RefreshOutcome,
    observationsAdded: Int,
    mediaRefreshed: Int,
  ) {
    mediaRefreshStatePort.record(taxonId, at, outcome, observationsAdded, mediaRefreshed)
      .onLeft {
        log.atWarn {
          message = "Could not record media refresh state"
          fields(LogFields.TAXON_ID to taxonId, LogFields.ERROR_MESSAGE to it.message)
        }
      }
  }

  private fun failure(taxonId: String, cachedCount: Int, detail: String) = TaxonMediaRefreshedEvent(
    taxonId = taxonId,
    outcome = RefreshOutcome.FAILED,
    mediaNotRefreshed = cachedCount,
    detail = detail,
  )

  private companion object {
    /** GBIF's page ceiling: one pass covers a normal taxon's whole preview needs. */
    const val MEDIA_TARGET = 300
  }
}
