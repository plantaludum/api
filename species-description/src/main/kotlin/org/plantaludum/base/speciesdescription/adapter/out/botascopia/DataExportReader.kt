package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionExportPort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.ExportLine
import org.plantaludum.base.speciesdescription.application.port.out.ExportRecord
import org.plantaludum.base.speciesdescription.application.port.out.ExportedValue
import org.plantaludum.base.speciesdescription.domain.ChosenOption
import org.plantaludum.base.speciesdescription.domain.DescriptionSource
import org.plantaludum.base.speciesdescription.domain.SourceKind
import java.io.IOException
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads a Botascopia data export, a CSV file whose columns are found by header name.
 *
 * Only the columns `Latin`, `Path`, `Value`, `Source` and `Verified` are read. The content of
 * every other column is dropped while a line is split, and first of all `Author`, which holds
 * the e-mail addresses of the contributors: no object built here can hold one.
 */
internal class DataExportReader : DescriptionExportPort {

    override fun read(path: String, onRecord: (ExportRecord) -> Boolean): Either<DescriptionFailure, Unit> {
        val file = Path.of(path)
        if (!Files.isRegularFile(file)) return DescriptionFailure.InvalidInput("Data export not found: $path").left()
        return try {
            Files.newBufferedReader(file, StandardCharsets.ISO_8859_1).use { reader ->
                val records = CsvRecords(reader)
                val header = records.next()?.map { it.orEmpty().removePrefix(BYTE_ORDER_MARK).trim() }
                    ?: return DescriptionFailure.InvalidInput("Data export is empty: $path").left()
                val missing = REQUIRED.filter { it !in header }
                if (missing.isNotEmpty()) {
                    return DescriptionFailure.InvalidInput("Data export has no column ${missing.joinToString(", ")}").left()
                }
                val columns = Columns(
                    name = header.indexOf(NAME),
                    path = header.indexOf(PATH),
                    value = header.indexOf(VALUE),
                    source = header.indexOf(SOURCE),
                    verified = header.indexOf(VERIFIED),
                )
                while (true) {
                    val cells = records.next(columns.wanted) ?: break
                    val record = columns.line(records.recordLine, cells)?.let(ExportRecord::Line)
                        ?: ExportRecord.Malformed(records.recordLine)
                    if (!onRecord(record)) break
                }
            }
            Unit.right()
        } catch (ex: IOException) {
            DescriptionFailure.InvalidInput("Data export cannot be read: ${ex.javaClass.simpleName}").left()
        }
    }

    private class Columns(val name: Int, val path: Int, val value: Int, val source: Int, val verified: Int) {
        val wanted: Set<Int> = setOf(name, path, value, source, verified)
        private val last = wanted.max()

        fun line(lineNumber: Long, cells: List<String?>): ExportLine? {
            if (cells.size <= last) return null
            val sources = ExportSources.parse(cells[source].orEmpty())
            return ExportLine(
                lineNumber = lineNumber,
                name = ExportText.decode(cells[name].orEmpty()).trim(),
                path = cells[path].orEmpty().trim(),
                value = ExportValues.parse(cells[value].orEmpty().trim()),
                sources = sources.kept,
                sourcesLeftOut = sources.leftOut,
                verified = cells[verified].orEmpty().trim() == "true",
            )
        }
    }

    private companion object {
        const val NAME = "Latin"
        const val PATH = "Path"
        const val VALUE = "Value"
        const val SOURCE = "Source"
        const val VERIFIED = "Verified"
        val REQUIRED = listOf(NAME, PATH, VALUE, SOURCE, VERIFIED)

        /** The UTF-8 byte order mark as ISO-8859-1 reads it. */
        const val BYTE_ORDER_MARK = "\u00EF\u00BB\u00BF"
    }
}

/** The `Value` column: `[key:weight key:weight]`, `(min - max)`, a single number or `"text"`. */
internal object ExportValues {
    private const val NUMBER = "-?[0-9]+(?:\\.[0-9]+)?"
    private val RANGE = Regex("\\(\\s*($NUMBER)\\s+-\\s+($NUMBER)\\s*\\)")
    private val SINGLE_NUMBER = Regex(NUMBER)
    private val SPACES = Regex("\\s+")

    fun parse(cell: String): ExportedValue = when {
        cell.length >= 2 && cell.startsWith('[') && cell.endsWith(']') -> choice(cell.substring(1, cell.length - 1))
        cell.length >= 2 && cell.startsWith('"') && cell.endsWith('"') ->
            ExportedValue.Quoted(ExportText.decode(cell.substring(1, cell.length - 1)).trim())
        else -> RANGE.matchEntire(cell)?.let { ExportedValue.Range(BigDecimal(it.groupValues[1]), BigDecimal(it.groupValues[2])) }
            ?: SINGLE_NUMBER.matchEntire(cell)?.let { BigDecimal(it.value) }?.let { ExportedValue.Range(it, it) }
            ?: ExportedValue.Unreadable
    }

    private fun choice(inner: String): ExportedValue {
        val options = inner.trim().split(SPACES).filter { it.isNotEmpty() }.map { token ->
            val separator = token.lastIndexOf(':')
            if (separator <= 0) return ExportedValue.Unreadable
            val weight = token.substring(separator + 1).takeIf { SINGLE_NUMBER.matches(it) } ?: return ExportedValue.Unreadable
            ChosenOption(ExportText.decode(token.substring(0, separator)), BigDecimal(weight))
        }
        return ExportedValue.Choice(options)
    }
}

/**
 * The `Source` column: sources separated by `;`, each one a prefix, `:` and a reference. A source
 * that holds a `;` is written between double quotes, with its own quotes escaped by a backslash.
 * A `ref:` source is written as one or two quoted texts, a title then its authors, which may be
 * empty: it is stored as `title, authors`.
 */
internal object ExportSources {
    data class Parsed(val kept: List<DescriptionSource>, val leftOut: Int)

    private val KINDS = mapOf(
        "isbn" to SourceKind.ISBN,
        "url" to SourceKind.URL,
        "doi" to SourceKind.DOI,
        "ref" to SourceKind.REFERENCE,
        "obs" to SourceKind.OBSERVATION,
    )
    private const val QUOTED = "\"((?:\\\\.|[^\"\\\\])*)\""
    private val TITLE_AND_AUTHORS = Regex("$QUOTED(?:\\s+$QUOTED)?")

    fun parse(cell: String): Parsed {
        val kept = ArrayList<DescriptionSource>()
        var leftOut = 0
        split(cell).forEach { raw ->
            val element = raw.trim()
            if (element.isEmpty()) return@forEach
            val unwrapped = if (element.isWrapped()) element.substring(1, element.length - 1).replace("\\\"", "\"") else element
            val kind = KINDS[unwrapped.substringBefore(':', "").trim().lowercase()]
            val source = kind?.let { DescriptionSource.of(it, reference(it, unwrapped.substringAfter(':').trim())) }
            if (source == null) leftOut++ else kept += source
        }
        return Parsed(kept, leftOut)
    }

    private fun reference(kind: SourceKind, raw: String): String {
        val parts = TITLE_AND_AUTHORS.matchEntire(raw)?.takeIf { kind == SourceKind.REFERENCE }
            ?: return ExportText.decode(raw)
        return parts.groupValues.drop(1).map { ExportText.decode(it).trim() }.filter { it.isNotEmpty() }.joinToString(", ")
    }

    private fun String.isWrapped(): Boolean = length >= 2 && startsWith('"') && endsWith('"') && !endsWith("\\\"")

    /** Splits on the `;` that are outside double quotes; a quote after a backslash opens nothing. */
    private fun split(cell: String): List<String> {
        val elements = ArrayList<String>()
        val current = StringBuilder()
        var quoted = false
        var index = 0
        while (index < cell.length) {
            val c = cell[index]
            when {
                c == '\\' && index + 1 < cell.length -> {
                    current.append(c).append(cell[index + 1])
                    index++
                }
                c == '"' -> {
                    quoted = !quoted
                    current.append(c)
                }
                c == ';' && !quoted -> {
                    elements += current.toString()
                    current.setLength(0)
                }
                else -> current.append(c)
            }
            index++
        }
        elements += current.toString()
        return elements
    }
}
