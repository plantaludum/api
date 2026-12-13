package org.plantaludum.base.taxon.adapter.out.coldp

import arrow.core.Either
import org.plantaludum.base.taxon.application.port.out.ColdpLine
import org.plantaludum.base.taxon.application.port.out.ColdpNameUsageRow
import org.plantaludum.base.taxon.application.port.out.ColdpSourcePort
import org.plantaludum.base.taxon.application.port.out.ColdpVernacularNameRow
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the TSV files of a ColDP archive line by line. ColDP TSV has no quoting: a field never
 * contains a raw tab or newline, they are written `\t` and `\n` (and `\r`, `\\`) instead. Columns
 * are found by their `col:` header name, so a reordered or extended header still reads.
 */
internal class ColdpFileReader : ColdpSourcePort {

    override fun readNameUsages(directory: String, onLine: (ColdpLine<ColdpNameUsageRow>) -> Boolean): Either<WorkflowError, Unit> =
        read(Path.of(directory, NAME_USAGE_FILE), required = true, onLine) { columns, fields ->
            val id = fields.at(columns, "ID") ?: return@read null
            ColdpNameUsageRow(
                id = id,
                parentId = fields.at(columns, "parentID"),
                status = fields.at(columns, "status").orEmpty(),
                rank = fields.at(columns, "rank"),
                scientificName = fields.at(columns, "scientificName"),
                authorship = fields.at(columns, "authorship"),
                kingdom = fields.at(columns, "kingdom"),
                phylum = fields.at(columns, "phylum"),
                clazz = fields.at(columns, "class"),
                order = fields.at(columns, "order"),
                family = fields.at(columns, "family"),
                genus = fields.at(columns, "genus"),
            )
        }

    override fun readVernacularNames(directory: String, onLine: (ColdpLine<ColdpVernacularNameRow>) -> Boolean): Either<WorkflowError, Unit> =
        read(Path.of(directory, VERNACULAR_NAME_FILE), required = false, onLine) { columns, fields ->
            val taxonId = fields.at(columns, "taxonID") ?: return@read null
            ColdpVernacularNameRow(
                taxonId = taxonId,
                sourceId = fields.at(columns, "sourceID"),
                name = fields.at(columns, "name"),
                language = fields.at(columns, "language"),
            )
        }

    /**
     * Streams [file] to [onLine]. A missing optional file reads as empty. [toRow] returns null for
     * a line without its key column, which is reported as malformed.
     */
    private fun <T> read(
        file: Path,
        required: Boolean,
        onLine: (ColdpLine<T>) -> Boolean,
        toRow: (Map<String, Int>, List<String>) -> T?,
    ): Either<WorkflowError, Unit> {
        if (!Files.exists(file)) {
            return if (required) Either.Left(ServerError("ColDP file not found: $file")) else Either.Right(Unit)
        }
        return try {
            Files.newBufferedReader(file, StandardCharsets.UTF_8).use { reader ->
                val header = reader.readLine() ?: return Either.Right(Unit)
                val columns = header.split('\t').withIndex().associate { (index, name) -> name.trim().removePrefix("col:") to index }
                var lineNumber = 1L
                while (true) {
                    val line = reader.readLine() ?: break
                    lineNumber++
                    if (line.isEmpty()) continue
                    val fields = line.split('\t')
                    val row = if (fields.size < columns.size) null else toRow(columns, fields)
                    if (!onLine(if (row == null) ColdpLine.Malformed(lineNumber) else ColdpLine.Row(row))) break
                }
            }
            Either.Right(Unit)
        } catch (ex: IOException) {
            Either.Left(ServerError("Could not read $file: ${ex.message}"))
        }
    }

    private companion object {
        const val NAME_USAGE_FILE = "NameUsage.tsv"
        const val VERNACULAR_NAME_FILE = "VernacularName.tsv"
    }
}

/** The unescaped value of the column [name], or null when the column is absent or the cell empty. */
internal fun List<String>.at(columns: Map<String, Int>, name: String): String? {
    val index = columns[name] ?: return null
    return getOrNull(index)?.unescapeColdp()?.trim()?.ifEmpty { null }
}

/** Reverses the ColDP escapes `\t`, `\n`, `\r` and `\\`; any other backslash is kept. */
internal fun String.unescapeColdp(): String {
    if ('\\' !in this) return this
    val out = StringBuilder(length)
    var i = 0
    while (i < length) {
        val c = this[i]
        if (c == '\\' && i + 1 < length) {
            when (this[i + 1]) {
                't' -> { out.append('\t'); i += 2; continue }
                'n' -> { out.append('\n'); i += 2; continue }
                'r' -> { out.append('\r'); i += 2; continue }
                '\\' -> { out.append('\\'); i += 2; continue }
            }
        }
        out.append(c)
        i++
    }
    return out.toString()
}
