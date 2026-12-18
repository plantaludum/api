package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.`in`.DwcaImportCounters
import org.plantaludum.base.observation.application.port.`in`.DwcaImportedEvent
import org.plantaludum.base.observation.application.port.`in`.ImportDwcaCommand
import org.plantaludum.base.observation.application.port.out.DwcaLine
import org.plantaludum.base.observation.application.port.out.ConfirmedColSubspecies
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.DwcaMultimediaRow
import org.plantaludum.base.observation.application.port.out.DwcaOccurrenceRow
import org.plantaludum.base.observation.application.port.out.DwcaSourcePort
import org.plantaludum.base.observation.application.port.out.ObservationBulkLoadPort
import org.plantaludum.base.observation.application.port.out.ObservationLoadSession
import org.plantaludum.base.observation.application.port.out.ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDwcaSourcePort
import org.plantaludum.base.observation.application.port.out.StagedMedia
import org.plantaludum.base.observation.application.port.out.StagedOccurrence
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.application.port.out.UnpackedTaxonObservationsEnrichmentArchive
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.OccurrenceText
import org.plantaludum.base.observation.domain.OccurrenceText.trimmedOrNull
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.time.LocalDate

/**
 * Imports a GBIF `DWCA` download into the observation cache (FR-005).
 *
 * - Exact taxon: `taxonKey` (a Catalogue of Life id when the download was made with the Catalogue
 *   of Life checklist), else `acceptedTaxonKey`, whichever the referential holds; an occurrence
 *   whose taxon the referential does not hold is skipped and counted. Its species comes from the
 *   taxon module.
 * - Media: still images with a web URL; licence of the media item, else of the record; kept only
 *   when it allows reuse ([License.allowsReuse]) and is known. An occurrence without such a media
 *   item, or without a usable `eventDate`, is skipped and counted.
 * - Guard: a download made without the Catalogue of Life checklist carries numeric backbone keys,
 *   some of which would collide with Catalogue of Life ids; such an archive is refused before any
 *   write.
 */
internal class ImportDwcaUseCase(
  private val source: DwcaSourcePort,
  private val bulkLoad: ObservationBulkLoadPort,
  private val taxonResolutionPort: TaxonResolutionPort,
  private val batchSize: Int = MERGE_BATCH,
  private val now: () -> Long = System::currentTimeMillis,
) {
  private val log by LoggerDelegate()

  suspend fun execute(command: ImportDwcaCommand): Either<ApplicationError, DwcaImportedEvent> = either {
    val limit = command.limit
    if (limit != null && limit <= 0) raise(ApplicationError.Validation(message = "limit must be positive"))
    val startedAt = now()
    val tally = Tally()

    val counters = if (command.dryRun) {
      read(command.zipPath, limit, tally, session = null).mapLeft { it.toApplicationError() }.bind()
      tally.counters(dryRun = true)
    } else {
      bulkLoad.load { session ->
        either {
          read(command.zipPath, limit, tally, session).bind()
          session.endStaging()
          checkTaxonomy(session).bind()
          resolveTaxa(session).bind()
          val merged = session.merge(batchSize, ACCEPTED_LICENSES).bind()
          tally.skipOccurrences(UNKNOWN_TAXON, merged.unknownTaxon)
          tally.skipOccurrences(NO_REUSABLE_MEDIA, merged.withoutMedia)
          tally.counters(dryRun = false).copy(
            observationsInserted = merged.inserted,
            observationsUpdated = merged.updated,
            mediaWritten = merged.mediaWritten,
            withoutSpecies = merged.withoutSpecies,
          )
        }
      }.mapLeft { it.toApplicationError() }.bind()
    }
    DwcaImportedEvent(counters.copy(durationMillis = now() - startedAt))
  }

  suspend fun importTaxonObservationsEnrichmentBatch(
    lease: BatchLease,
    datasetKey: String?,
    verified: UnpackedTaxonObservationsEnrichmentArchive,
    uncompressed: TaxonObservationsEnrichmentDwcaSourcePort,
    confirm: suspend (String, String) -> Either<DownloadFailure, ConfirmedColSubspecies?> = { _, _ -> Either.Right(null) },
  ): Either<WorkflowError, Unit> =
    bulkLoad.load { session ->
      either {
        var malformedRows = 0L
        val candidates = mutableMapOf<String, MutableSet<String>>()
        uncompressed.readEnrichmentOccurrences(verified) {
          when (it) {
            is DwcaLine.Malformed -> {
              malformedRows++
              it.gbifId?.let { id -> session.rejectMedia(id, null) }
            }
            is DwcaLine.Row -> {
              val row = it.value
              val key = row.taxonKey
              val species = row.speciesKey
              if (key != null && key == row.acceptedTaxonKey && row.taxonRank == "SUBSPECIES" && species in lease.species) {
                candidates.getOrPut(key, ::mutableSetOf).add(checkNotNull(species))
              }
              session.stageOccurrence(toStaged(row, OccurrenceText.eventDate(row.eventDate)))
            }
          }
          true
        }.bind()
        var malformedMedia = 0L
        uncompressed.readEnrichmentMultimedia(verified) {
          if (it is DwcaLine.Malformed) {
            malformedMedia++
            rejectMedia(it, session)
          }
          if (it is DwcaLine.Row) {
            val row = it.value
            val url = row.identifier?.takeIf(OccurrenceText::isWebUrl)
            if (row.type.equals(STILL_IMAGE, ignoreCase = true) && url != null) {
              val license = row.license?.let { declared -> LicenseType.parse(declared) ?: LicenseType.UNKNOWN }
              session.stageMedia(toStaged(row, url, license))
            }
          }
          true
        }.bind()
        session.endStaging()
        val local = taxonResolutionPort.speciesOf(candidates.keys + lease.species).bind()
        for ((key, speciesKeys) in candidates) {
          val species = speciesKeys.singleOrNull() ?: continue
          if (local.containsKey(key) || local[species] != species) continue
          val verifiedTaxon = confirm(key, species).mapLeft { ServerError("GBIF subspecies lookup: ${it.problem}") }.bind()
          if (verifiedTaxon != null) taxonResolutionPort.ensureSubspecies(verifiedTaxon).bind()
        }
        // The frozen predicate names the checklist, and some Catalogue of Life ids are all digits.
        checkTaxonomy(session, numericKeysAreBackbone = false) { ServerError(ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH) }.bind()
        resolveTaxa(session).bind()
        session.mergeTaxonObservationsEnrichmentBatch(lease, datasetKey, ACCEPTED_LICENSES, malformedRows, malformedMedia).bind()
      }
    }

  /**
   * A damaged line may name a truncated address, so the stored media of the whole occurrence are
   * kept. A recovered prohibition is still recorded: it must not be lost with the line.
   */
  private fun rejectMedia(line: DwcaLine.Malformed, session: ObservationLoadSession) {
    val gbifId = line.gbifId ?: return
    val url = line.identifier?.takeIf(OccurrenceText::isWebUrl)
    // An empty address matches no media, so an unrecovered one blocks no readable line.
    session.rejectMedia(gbifId, url.orEmpty())
    val license = LicenseType.parse(line.license)
    if (url != null && (license == LicenseType.ALL_RIGHTS_RESERVED || license == LicenseType.NO_DERIVATIVES)) {
      session.stageMedia(StagedMedia(gbifId, url, license.name, null, null, recoveredFromMalformedLine = true))
    }
  }

  private fun read(zipPath: String, limit: Int?, tally: Tally, session: ObservationLoadSession?): Either<WorkflowError, Unit> = either {
    // Under a limit, only the media of the staged occurrences are worth staging; the set stays as
    // small as the limit. Without a limit every media line is staged and joined in SQL.
    val stagedIds = if (limit != null) HashSet<Long>() else null
    source.readOccurrences(zipPath) { line ->
      tally.occurrenceLine()
      when (line) {
        is DwcaLine.Malformed -> tally.skipOccurrence(MALFORMED)
        is DwcaLine.Row -> stageOccurrence(line.value, tally, session)?.let { stagedIds?.add(it) }
      }
      limit == null || tally.stagedOccurrences < limit
    }.bind()
    source.readMultimedia(zipPath) { line ->
      tally.mediaLine()
      when (line) {
        is DwcaLine.Malformed -> tally.skipMedia(MALFORMED)
        is DwcaLine.Row -> if (stagedIds == null || line.value.gbifId in stagedIds) stageMedia(line.value, tally, session)
      }
      true
    }.bind()
  }

  /** Stages one occurrence; returns its GBIF id, or null when the line is skipped. */
  private fun stageOccurrence(row: DwcaOccurrenceRow, tally: Tally, session: ObservationLoadSession?): Long? {
    val eventDate = OccurrenceText.eventDate(row.eventDate)
      ?: return null.also { tally.skipOccurrence(NO_EVENT_DATE) }
    if (row.taxonKey == null && row.acceptedTaxonKey == null) return null.also { tally.skipOccurrence(NO_TAXON) }
    tally.stageOccurrence()
    session?.stageOccurrence(toStaged(row, eventDate))
    return row.gbifId
  }

  private fun toStaged(row: DwcaOccurrenceRow, eventDate: LocalDate?): StagedOccurrence =
      StagedOccurrence(
        gbifId = row.gbifId,
        taxonKey = row.taxonKey,
        acceptedTaxonKey = row.acceptedTaxonKey,
        datasetKey = row.datasetKey,
        eventDate = eventDate,
        eventTime = OccurrenceText.localTime(row.eventTime, row.eventDate),
        recordedBy = row.recordedBy,
        decimalLatitude = row.decimalLatitude,
        decimalLongitude = row.decimalLongitude,
        countryCode = row.countryCode,
        locality = OccurrenceText.preciseLocality(row.locality, row.verbatimLocality, row.stateProvince),
        institutionCode = row.institutionCode,
        sourceUrl = OccurrenceText.sourceUrl(row.references, row.occurrenceId),
        licenseType = LicenseType.parse(row.license)?.name,
        occurrenceStatus = row.occurrenceStatus,
        basisOfRecord = row.basisOfRecord,
        speciesHint = row.speciesKey,
      )

  private fun stageMedia(row: DwcaMultimediaRow, tally: Tally, session: ObservationLoadSession?) {
    if (!row.type.equals(STILL_IMAGE, ignoreCase = true)) return tally.skipMedia(NOT_STILL_IMAGE)
    val url = row.identifier?.takeIf(OccurrenceText::isWebUrl) ?: return tally.skipMedia(NO_WEB_URL)
    tally.stageMedia()
    val declaredLicense = row.license?.let { LicenseType.parse(it) ?: LicenseType.UNKNOWN }
    session?.stageMedia(toStaged(row, url, declaredLicense))
  }

  private fun toStaged(row: DwcaMultimediaRow, url: String, license: LicenseType?): StagedMedia =
      StagedMedia(
        gbifId = row.gbifId,
        url = url,
        licenseType = license?.name,
        rightsHolder = row.rightsHolder.trimmedOrNull() ?: row.creator.trimmedOrNull(),
        createdDate = OccurrenceText.eventDate(row.created),
      )

  private suspend fun checkTaxonomy(
    session: ObservationLoadSession,
    numericKeysAreBackbone: Boolean = true,
    mismatch: (String) -> WorkflowError = ::ServerError,
  ): Either<WorkflowError, Unit> = either {
    val sample = session.sampleTaxonKeys(GUARD_SAMPLE)
    if (sample.isEmpty()) return@either
    val backboneMessage = "the archive looks like a download made without the Catalogue of Life checklistKey"
    if (numericKeysAreBackbone && sample.all { key -> key.all(Char::isDigit) }) raise(mismatch("$backboneMessage: every taxon key is numeric"))
    val distinct = sample.distinct()
    val known = taxonResolutionPort.speciesOf(distinct).bind().keys
    val unknownShare = sample.count { it !in known }.toDouble() / sample.size
    if (unknownShare > GUARD_MAX_UNKNOWN) {
      raise(mismatch("$backboneMessage, or before `./ingest coldp`: ${(unknownShare * 100).toInt()}% of the first taxon keys are unknown"))
    }
  }

  private suspend fun resolveTaxa(session: ObservationLoadSession): Either<WorkflowError, Unit> = either {
    val batches = mutableListOf<List<String>>()
    session.distinctTaxonKeys(RESOLUTION_BATCH) { batches += it }
    batches.forEach { batch -> session.stageKnownTaxa(taxonResolutionPort.speciesOf(batch).bind()) }
    log.info("DWCA: {} distinct taxon keys resolved", batches.sumOf { it.size })
  }

  private inner class Tally {
    var stagedOccurrences = 0L
      private set
    private var occurrenceLines = 0L
    private var mediaLines = 0L
    private val occurrenceSkips = linkedMapOf<String, Long>()
    private val mediaSkips = linkedMapOf<String, Long>()

    fun occurrenceLine() {
      occurrenceLines++
      if (occurrenceLines % PROGRESS_EVERY == 0L) log.info("DWCA: {} occurrence lines read", occurrenceLines)
    }

    fun mediaLine() {
      mediaLines++
      if (mediaLines % PROGRESS_EVERY == 0L) log.info("DWCA: {} multimedia lines read", mediaLines)
    }

    fun stageOccurrence() { stagedOccurrences++ }
    fun stageMedia() {}
    fun skipOccurrence(reason: String) { occurrenceSkips.merge(reason, 1, Long::plus) }
    fun skipOccurrences(reason: String, count: Long) { if (count > 0) occurrenceSkips[reason] = count }
    fun skipMedia(reason: String) { mediaSkips.merge(reason, 1, Long::plus) }

    fun counters(dryRun: Boolean) = DwcaImportCounters(
      occurrenceLines = occurrenceLines,
      mediaLines = mediaLines,
      occurrencesSkipped = occurrenceSkips.toMap(),
      mediaSkipped = mediaSkips.toMap(),
      dryRun = dryRun,
    )
  }

  private companion object {
    /** The licences a media item may carry to be written: the reusable ones, an unknown one excluded. */
    val ACCEPTED_LICENSES: Set<String> =
      LicenseType.entries.filter { it != LicenseType.UNKNOWN && License(it).allowsReuse() }.map { it.name }.toSet()

    const val MERGE_BATCH = 50_000
    const val RESOLUTION_BATCH = 5_000
    const val GUARD_SAMPLE = 1_000
    const val GUARD_MAX_UNKNOWN = 0.8
    const val PROGRESS_EVERY = 100_000L
    const val STILL_IMAGE = "StillImage"

    const val MALFORMED = "malformed line"
    const val NO_EVENT_DATE = "no usable eventDate"
    const val NO_TAXON = "no taxon key"
    const val UNKNOWN_TAXON = "taxon not in the referential"
    const val NO_REUSABLE_MEDIA = "no reusable still image"
    const val NOT_STILL_IMAGE = "not a still image"
    const val NO_WEB_URL = "no web url"
  }
}
