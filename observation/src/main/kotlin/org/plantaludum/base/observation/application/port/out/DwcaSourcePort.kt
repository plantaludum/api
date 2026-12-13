package org.plantaludum.base.observation.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/** One line of the interpreted `occurrence.txt`, columns read by header name; empty cells are null. */
internal data class DwcaOccurrenceRow(
    val gbifId: Long,
    val taxonKey: String?,
    val acceptedTaxonKey: String?,
    val datasetKey: String?,
    val eventDate: String?,
    val eventTime: String?,
    val recordedBy: String?,
    val decimalLatitude: Double?,
    val decimalLongitude: Double?,
    val countryCode: String?,
    val locality: String?,
    val verbatimLocality: String?,
    val stateProvince: String?,
    val institutionCode: String?,
    val references: String?,
    val occurrenceId: String?,
    val license: String?,
)

/** One line of `multimedia.txt`. */
internal data class DwcaMultimediaRow(
    val gbifId: Long,
    val type: String?,
    val identifier: String?,
    val license: String?,
    val rightsHolder: String?,
    val creator: String?,
    val created: String?,
)

internal sealed interface DwcaLine<out T> {
    data class Row<T>(val value: T) : DwcaLine<T>

    /** A line that does not split into the header's columns or lacks its `gbifID`. */
    data object Malformed : DwcaLine<Nothing>
}

/**
 * Streams the two files of a GBIF `DWCA` zip without extracting it. [onLine] returns false to stop
 * reading. A missing `multimedia.txt` reads as empty.
 */
internal interface DwcaSourcePort {
    fun readOccurrences(zipPath: String, onLine: (DwcaLine<DwcaOccurrenceRow>) -> Boolean): Either<WorkflowError, Unit>
    fun readMultimedia(zipPath: String, onLine: (DwcaLine<DwcaMultimediaRow>) -> Boolean): Either<WorkflowError, Unit>
}
