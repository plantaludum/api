package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.`in`.ColdpImportCounters
import org.plantaludum.base.taxon.application.port.`in`.ColdpImportedEvent
import org.plantaludum.base.taxon.application.port.`in`.ImportColdpCommand
import org.plantaludum.base.taxon.application.port.out.ColdpLine
import org.plantaludum.base.taxon.application.port.out.ColdpNameUsageRow
import org.plantaludum.base.taxon.application.port.out.ColdpSourcePort
import org.plantaludum.base.taxon.application.port.out.ColdpVernacularNameRow
import org.plantaludum.base.taxon.application.port.out.StagedUsage
import org.plantaludum.base.taxon.application.port.out.StagedVernacularName
import org.plantaludum.base.taxon.application.port.out.TaxonBulkLoadPort
import org.plantaludum.base.taxon.application.port.out.TaxonLoadSession
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.base.taxon.domain.VernacularName
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.workflow.WorkflowError

/**
 * Imports the taxon referential from a ColDP archive.
 *
 * Kept: `accepted` usages of every rank, with a valid Catalogue of Life id, a rank and a name.
 * `provisionally accepted` usages are staged too, only so that an accepted taxon below one of
 * them gets its closest accepted ancestor as parent; they are not imported. Every other line is
 * skipped and counted by reason, never an error. Vernacular names of every language are kept; an
 * empty language becomes `und`.
 */
internal class ImportColdpUseCase(
  private val source: ColdpSourcePort,
  private val bulkLoad: TaxonBulkLoadPort,
  private val now: () -> Long = System::currentTimeMillis,
) {
  private val log by LoggerDelegate()

  suspend fun execute(command: ImportColdpCommand): Either<ApplicationError, ColdpImportedEvent> = either {
    val limit = command.limit
    if (limit != null && limit <= 0) raise(ApplicationError.Validation(message = "limit must be positive"))
    command.rootTaxonId?.let { root ->
      if (!TaxonId.isValid(root)) raise(ApplicationError.Validation(message = "'$root' is not a taxon id"))
    }
    val startedAt = now()
    val tally = Tally()

    val counters = if (command.dryRun) {
      read(command, tally, session = null).mapLeft { it.toApplicationError() }.bind()
      tally.counters(dryRun = true)
    } else {
      bulkLoad.load { session ->
        either {
          read(command, tally, session).bind()
          val merged = session.merge(command.rootTaxonId).bind()
          tally.duplicate(merged.duplicateUsages)
          tally.outsideRoot(merged.usagesOutsideRoot)
          tally.vernacularUnknownTaxon(merged.vernacularUnknownTaxon)
          tally.vernacularDuplicates(merged.vernacularDuplicates)
          tally.counters(dryRun = false).copy(
            taxaInserted = merged.inserted,
            taxaUpdated = merged.updated,
            taxaUnchanged = merged.unchanged,
            taxaKeptOutsideArchive = merged.keptOutsideArchive,
            vernacularNamesWritten = merged.vernacularWritten,
          )
        }
      }.mapLeft { it.toApplicationError() }.bind()
    }
    ColdpImportedEvent(counters.copy(durationMillis = now() - startedAt))
  }

  /** Reads both files; with a [session], stages what it keeps. */
  private fun read(command: ImportColdpCommand, tally: Tally, session: TaxonLoadSession?): Either<WorkflowError, Unit> = either {
    val limit = command.limit
    source.readNameUsages(command.path) { line ->
      tally.usageLine()
      when (line) {
        is ColdpLine.Malformed -> tally.skipUsage(MALFORMED)
        is ColdpLine.Row -> stageUsage(line.value, tally, session)
      }
      limit == null || tally.accepted < limit
    }.bind()
    source.readVernacularNames(command.path) { line ->
      tally.vernacularLine()
      when (line) {
        is ColdpLine.Malformed -> tally.skipVernacular(MALFORMED)
        is ColdpLine.Row -> stageVernacular(line.value, tally, session)
      }
      true
    }.bind()
  }

  private fun stageUsage(row: ColdpNameUsageRow, tally: Tally, session: TaxonLoadSession?) {
    val accepted = row.status == Taxon.ACCEPTED
    if (!accepted && row.status != PROVISIONALLY_ACCEPTED) return tally.skipUsage(NOT_ACCEPTED)
    if (!TaxonId.isValid(row.id)) return tally.skipUsage(INVALID_ID)
    val rank = row.rank?.trim()?.lowercase()?.ifEmpty { null }
    val name = row.scientificName
    if (rank == null || name == null) return tally.skipUsage(INCOMPLETE)
    if (accepted) tally.accept() else tally.skipUsage(NOT_ACCEPTED)
    session?.stageUsage(
      StagedUsage(
        id = row.id,
        parentId = row.parentId?.takeIf(TaxonId::isValid),
        accepted = accepted,
        rank = rank,
        scientificName = name,
        authorship = row.authorship,
        kingdom = row.kingdom,
        phylum = row.phylum,
        clazz = row.clazz,
        order = row.order,
        family = row.family,
        genus = row.genus,
      ),
    )
  }

  private fun stageVernacular(row: ColdpVernacularNameRow, tally: Tally, session: TaxonLoadSession?) {
    if (!TaxonId.isValid(row.taxonId)) return tally.skipVernacular(INVALID_ID)
    val name = row.name ?: return tally.skipVernacular(BLANK_NAME)
    tally.keepVernacular()
    session?.stageVernacularName(
      StagedVernacularName(
        taxonId = row.taxonId,
        sourceId = row.sourceId,
        name = name,
        language = row.language?.lowercase() ?: UNDETERMINED_LANGUAGE,
      ),
    )
  }

  /** Counters of one import, filled while reading and completed by the merge. */
  private inner class Tally {
    var accepted = 0L
      private set
    private var usageLines = 0L
    private var vernacularLines = 0L
    private var vernacularKept = 0L
    private var duplicates = 0L
    private var outsideRoot = 0L
    private var vernacularRejectedAtMerge = 0L
    private val usageSkips = linkedMapOf<String, Long>()
    private val vernacularSkips = linkedMapOf<String, Long>()

    fun usageLine() {
      usageLines++
      if (usageLines % PROGRESS_EVERY == 0L) log.info("ColDP: {} name usage lines read, {} accepted", usageLines, accepted)
    }

    fun vernacularLine() {
      vernacularLines++
      if (vernacularLines % PROGRESS_EVERY == 0L) log.info("ColDP: {} vernacular name lines read", vernacularLines)
    }

    fun accept() { accepted++ }
    fun skipUsage(reason: String) { usageSkips.merge(reason, 1, Long::plus) }
    fun keepVernacular() { vernacularKept++ }
    fun skipVernacular(reason: String) { vernacularSkips.merge(reason, 1, Long::plus) }

    fun duplicate(count: Long) {
      duplicates = count
      if (count > 0) usageSkips[DUPLICATE_ID] = count
    }

    fun outsideRoot(count: Long) {
      outsideRoot = count
      if (count > 0) usageSkips[OUTSIDE_ROOT] = count
    }

    fun vernacularUnknownTaxon(count: Long) {
      vernacularRejectedAtMerge += count
      if (count > 0) vernacularSkips[UNKNOWN_TAXON] = count
    }

    fun vernacularDuplicates(count: Long) {
      vernacularRejectedAtMerge += count
      if (count > 0) vernacularSkips[DUPLICATE_NAME] = count
    }

    fun counters(dryRun: Boolean) = ColdpImportCounters(
      nameUsageLines = usageLines,
      usagesRetained = accepted - duplicates - outsideRoot,
      usagesSkipped = usageSkips.toMap(),
      vernacularLines = vernacularLines,
      vernacularRetained = vernacularKept - vernacularRejectedAtMerge,
      vernacularSkipped = vernacularSkips.toMap(),
      dryRun = dryRun,
    )
  }

  private companion object {
    const val PROVISIONALLY_ACCEPTED = "provisionally accepted"
    const val UNDETERMINED_LANGUAGE = VernacularName.UNDETERMINED
    const val PROGRESS_EVERY = 100_000L

    const val MALFORMED = "malformed line"
    const val NOT_ACCEPTED = "not accepted"
    const val INVALID_ID = "invalid id"
    const val INCOMPLETE = "missing rank or name"
    const val DUPLICATE_ID = "duplicate id"
    const val OUTSIDE_ROOT = "outside root"
    const val BLANK_NAME = "blank name"
    const val UNKNOWN_TAXON = "taxon not imported"
    const val DUPLICATE_NAME = "duplicate name"
  }
}
