package org.plantaludum.base.observation.adapter.out.dwca

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.DwcaLine
import org.plantaludum.base.observation.application.port.out.DwcaMultimediaRow
import org.plantaludum.base.observation.application.port.out.DwcaOccurrenceRow
import org.plantaludum.base.observation.application.port.out.DwcaSourcePort
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

/**
 * Reads `occurrence.txt` and `multimedia.txt` from a GBIF `DWCA` download, entry by entry and line
 * by line, without extracting the zip. GBIF writes these files tab-separated with a header line
 * and no quoting (values never contain a tab or a newline), so columns are found by header name.
 */
internal class DwcaZipReader : DwcaSourcePort {

    override fun readOccurrences(zipPath: String, onLine: (DwcaLine<DwcaOccurrenceRow>) -> Boolean): Either<WorkflowError, Unit> =
        read(zipPath, OCCURRENCE_ENTRY, required = true, onLine) { cell ->
            val gbifId = cell("gbifID")?.toLongOrNull() ?: return@read null
            DwcaOccurrenceRow(
                gbifId = gbifId,
                taxonKey = cell("taxonKey"),
                acceptedTaxonKey = cell("acceptedTaxonKey"),
                datasetKey = cell("datasetKey"),
                eventDate = cell("eventDate"),
                eventTime = cell("eventTime"),
                recordedBy = cell("recordedBy"),
                decimalLatitude = cell("decimalLatitude")?.toDoubleOrNull(),
                decimalLongitude = cell("decimalLongitude")?.toDoubleOrNull(),
                countryCode = cell("countryCode"),
                locality = cell("locality"),
                verbatimLocality = cell("verbatimLocality"),
                stateProvince = cell("stateProvince"),
                institutionCode = cell("institutionCode"),
                references = cell("references"),
                occurrenceId = cell("occurrenceID"),
                license = cell("license"),
            )
        }

    override fun readMultimedia(zipPath: String, onLine: (DwcaLine<DwcaMultimediaRow>) -> Boolean): Either<WorkflowError, Unit> =
        read(zipPath, MULTIMEDIA_ENTRY, required = false, onLine) { cell ->
            val gbifId = cell("gbifID")?.toLongOrNull() ?: return@read null
            DwcaMultimediaRow(
                gbifId = gbifId,
                type = cell("type"),
                identifier = cell("identifier"),
                license = cell("license"),
                rightsHolder = cell("rightsHolder"),
                creator = cell("creator"),
                created = cell("created"),
            )
        }

    private fun <T> read(
        zipPath: String,
        entryName: String,
        required: Boolean,
        onLine: (DwcaLine<T>) -> Boolean,
        toRow: ((String) -> String?) -> T?,
    ): Either<WorkflowError, Unit> = try {
        ZipFile(zipPath).use { zip ->
            val entry = zip.getEntry(entryName)
                ?: return if (required) Either.Left(ServerError("$entryName not found in $zipPath")) else Either.Right(Unit)
            zip.getInputStream(entry).bufferedReader(StandardCharsets.UTF_8).use { reader ->
                val header = reader.readLine() ?: return Either.Right(Unit)
                val columns = header.split('\t').withIndex().associate { (index, name) -> name.trim() to index }
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) continue
                    val fields = line.split('\t')
                    val row = if (fields.size < columns.size) null else toRow { name ->
                        columns[name]?.let { fields.getOrNull(it) }?.trim()?.ifEmpty { null }
                    }
                    if (!onLine(if (row == null) DwcaLine.Malformed else DwcaLine.Row(row))) break
                }
            }
        }
        Either.Right(Unit)
    } catch (ex: IOException) {
        Either.Left(ServerError("Could not read $zipPath: ${ex.message}"))
    }

    private companion object {
        const val OCCURRENCE_ENTRY = "occurrence.txt"
        const val MULTIMEDIA_ENTRY = "multimedia.txt"
    }
}
