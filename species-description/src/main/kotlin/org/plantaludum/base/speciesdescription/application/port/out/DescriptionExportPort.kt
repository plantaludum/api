package org.plantaludum.base.speciesdescription.application.port.out

import arrow.core.Either
import org.plantaludum.base.speciesdescription.domain.ChosenOption
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import java.math.BigDecimal

/** The value of a line as the export writes it, before any check against a field. */
internal sealed interface ExportedValue {
    data class Choice(val options: List<ChosenOption>) : ExportedValue

    data class Range(val min: BigDecimal, val max: BigDecimal) : ExportedValue

    /** A text between quotes, which is a text or a taxon name depending on the field. */
    data class Quoted(val text: String) : ExportedValue

    data object Unreadable : ExportedValue
}

/**
 * One line of the data export. It never holds the contributors of the line: the reader drops
 * that column when it splits the line.
 */
internal data class ExportLine(
    val lineNumber: Long,
    /** The scientific name as written, with its author, without surrounding spaces. */
    val name: String,
    val path: String,
    val value: ExportedValue,
    val sources: List<DescriptionSource>,
    /** Sources of the line whose prefix is not a kind of source. */
    val sourcesLeftOut: Int,
    val verified: Boolean,
)

internal sealed interface ExportRecord {
    data class Line(val line: ExportLine) : ExportRecord

    /** A line the reader could not split into the columns of the header, skipped and counted. */
    data class Malformed(val lineNumber: Long) : ExportRecord
}

/**
 * Streams a data export. [onRecord] is called once per data line and returns false to stop
 * reading. The file is never loaded whole into memory.
 */
internal interface DescriptionExportPort {
    /** Left [DescriptionFailure.InvalidInput] when the file is missing or lacks a required column. */
    fun read(path: String, onRecord: (ExportRecord) -> Boolean): Either<DescriptionFailure, Unit>
}

/** Reads the file that gives a taxon id to the names the referential does not resolve alone. */
internal interface NameMappingPort {
    /** Canonical name to taxon id. */
    fun read(path: String): Either<DescriptionFailure, Map<String, String>>
}
