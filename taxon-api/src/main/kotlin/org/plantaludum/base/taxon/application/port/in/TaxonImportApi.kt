package org.plantaludum.base.taxon.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command

/**
 * Imports a Catalogue of Life archive in ColDP format from the directory [path] (`NameUsage.tsv`
 * required, `VernacularName.tsv` optional).
 *
 * [rootTaxonId] keeps only that taxon and its descendants; null keeps the whole archive, which is
 * right for an archive downloaded already filtered (the Plantae extract). [limit] stops after that
 * many accepted usages, for a test on the real files. [dryRun] reads and counts without writing.
 */
data class ImportColdpCommand(
    val path: String,
    val rootTaxonId: String? = null,
    val limit: Int? = null,
    val dryRun: Boolean = false,
) : Command

/** What an import read, kept, skipped (by reason) and wrote. */
data class ColdpImportCounters(
    val nameUsageLines: Long,
    val usagesRetained: Long,
    val usagesSkipped: Map<String, Long>,
    val vernacularLines: Long,
    val vernacularRetained: Long,
    val vernacularSkipped: Map<String, Long>,
    val taxaInserted: Long = 0,
    val taxaUpdated: Long = 0,
    val taxaUnchanged: Long = 0,
    /** Taxa already stored that the archive does not hold; an import never deletes them. */
    val taxaKeptOutsideArchive: Long = 0,
    val vernacularNamesWritten: Long = 0,
    val durationMillis: Long = 0,
    val dryRun: Boolean = false,
)

data class ColdpImportedEvent(val counters: ColdpImportCounters) : AppEvent()

/**
 * Bulk import of the taxon referential. Files are read line by line and loaded through staging
 * tables, so memory does not grow with the archive. An import that fails writes nothing.
 */
interface TaxonImportApi {
    suspend fun importColdp(command: ImportColdpCommand): Either<ApplicationError, ColdpImportedEvent>
}
