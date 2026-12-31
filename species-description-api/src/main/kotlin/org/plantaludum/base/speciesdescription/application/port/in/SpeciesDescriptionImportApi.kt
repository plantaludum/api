package org.plantaludum.base.speciesdescription.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import java.time.Instant

/**
 * Loads the schema file at [path], the JSON document the schema script writes, as the current
 * description schema. [dryRun] reads, compares and counts without writing.
 */
data class LoadDescriptionSchemaCommand(
    val path: String,
    val dryRun: Boolean = false,
) : Command

/**
 * What a schema load found. The differences compare the file with the schema that was current
 * before the load; a first load reports every field and every option as added.
 */
data class DescriptionSchemaLoadReport(
    val sourceRepository: String,
    val sourceRef: String,
    val sourceCommit: String,
    val sourceCommittedAt: Instant,
    /** True when the file holds the version that is already current: nothing is written. */
    val unchanged: Boolean,
    val nodes: Int,
    val fields: Int,
    val options: Int,
    val fieldsAdded: Int,
    val fieldsRemoved: Int,
    val fieldsKindChanged: Int,
    val optionsAdded: Int,
    val optionsRemoved: Int,
    /** Stored values that the schema of the file does not define, by reason. They stay stored. */
    val valuesNotDefined: Map<String, Long>,
    val dryRun: Boolean,
)

data class DescriptionSchemaLoadedEvent(val report: DescriptionSchemaLoadReport) : AppEvent()

/**
 * Imports the description data export at [path], a CSV file with the columns `Latin`, `Path`,
 * `Value`, `Source` and `Verified`.
 *
 * [namesPath] is a CSV file `name,taxon_id` that gives the taxon of the names the referential
 * does not resolve alone. [limit] stops after that many lines read, for a test on the real file.
 * [dryRun] reads, checks and counts without writing.
 */
data class ImportDescriptionDataCommand(
    val path: String,
    val namesPath: String? = null,
    val limit: Int? = null,
    val dryRun: Boolean = false,
) : Command

/** What a data import read, accepted, skipped (by reason) and wrote. */
data class DescriptionDataImportCounters(
    val linesRead: Long,
    val valuesAccepted: Long,
    val linesSkipped: Map<String, Long>,
    /** Lines of a photo field. Photos are not imported, and are not counted in [linesSkipped]. */
    val photosSkipped: Long,
    /** Sources whose prefix is not one of the kinds a value can carry; their value is imported. */
    val sourcesLeftOut: Long,
    val taxaMatched: Int,
    /** Names that gave no taxon, each with the number of its lines. */
    val unresolvedNames: Map<String, Long>,
    val valuesInserted: Long = 0,
    val valuesUpdated: Long = 0,
    val valuesUnchanged: Long = 0,
    /** Values already stored that the file does not hold; an import never deletes them. */
    val valuesKeptOutsideFile: Long = 0,
    val durationMillis: Long = 0,
    val dryRun: Boolean = false,
)

data class DescriptionDataImportedEvent(val counters: DescriptionDataImportCounters) : AppEvent()

/**
 * Import of the description schema and of the description data. Each command writes in one
 * transaction: a command that fails leaves the schema and every description as they were.
 */
interface SpeciesDescriptionImportApi {
    suspend fun loadSchema(command: LoadDescriptionSchemaCommand): Either<ApplicationError, DescriptionSchemaLoadedEvent>
    suspend fun importData(command: ImportDescriptionDataCommand): Either<ApplicationError, DescriptionDataImportedEvent>
}
