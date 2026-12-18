package org.plantaludum.base.observation.adapter.out.dwca

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.DwcaLine
import org.plantaludum.base.observation.application.port.out.DwcaMultimediaRow
import org.plantaludum.base.observation.application.port.out.DwcaOccurrenceRow
import org.plantaludum.base.observation.application.port.out.DwcaSourcePort
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.DownloadProblem
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentDwcaSourcePort
import org.plantaludum.base.observation.application.port.out.UnpackedTaxonObservationsEnrichmentArchive
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.io.BufferedReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * Reads `occurrence.txt` and `multimedia.txt` from a GBIF `DWCA` download, entry by entry and line
 * by line, without extracting the zip. GBIF writes these files tab-separated with a header line
 * and no quoting (values never contain a tab or a newline), so columns are found by header name.
 */
internal class DwcaZipReader(private val maxExpandedBytes: Long = 50L * 1024 * 1024 * 1024) : DwcaSourcePort, TaxonObservationsEnrichmentDwcaSourcePort {

    override fun readOccurrences(zipPath: String, onLine: (DwcaLine<DwcaOccurrenceRow>) -> Boolean): Either<WorkflowError, Unit> =
        read(zipPath, OCCURRENCE_ENTRY, required = true, onLine, ::occurrence)

    private fun occurrence(cell: (String) -> String?): DwcaOccurrenceRow? {
            val gbifId = cell("gbifID")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return DwcaOccurrenceRow(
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
                occurrenceStatus = cell("occurrenceStatus"),
                basisOfRecord = cell("basisOfRecord"),
                speciesKey = cell("speciesKey"),
                taxonRank = cell("taxonRank"),
            )
        }

    override fun readMultimedia(zipPath: String, onLine: (DwcaLine<DwcaMultimediaRow>) -> Boolean): Either<WorkflowError, Unit> =
        read(zipPath, MULTIMEDIA_ENTRY, required = false, onLine, ::multimedia)

    private fun multimedia(cell: (String) -> String?): DwcaMultimediaRow? {
            val gbifId = cell("gbifID")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return DwcaMultimediaRow(
                gbifId = gbifId,
                type = cell("type"),
                identifier = cell("identifier"),
                license = cell("license"),
                rightsHolder = cell("rightsHolder"),
                creator = cell("creator"),
                created = cell("created"),
            )
        }

    override fun unpack(zip: Path, maxRows: Long): Either<DownloadFailure, UnpackedTaxonObservationsEnrichmentArchive> = try {
        ZipFile(zip.toFile()).use { file ->
            val entries = file.entries().asSequence().filter { it.name == OCCURRENCE_ENTRY || it.name == MULTIMEDIA_ENTRY }.toList()
            if (entries.map { it.name }.toSet().size != entries.size || entries.none { it.name == OCCURRENCE_ENTRY }) {
                return Either.Left(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
            }
            val disk = Files.getFileStore(zip)
            if (disk.usableSpace < entries.sumOf { it.size.coerceAtLeast(0) }) {
                return Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE))
            }
            var expanded = 0L
            var nextSpaceCheck = SPACE_CHECK_STEP
            for (entry in entries) {
                val crc = CRC32()
                var rows = 0L
                var lineBytes = 0
                val occurrence = entry.name == OCCURRENCE_ENTRY
                val target = zip.resolveSibling(entry.name)
                file.getInputStream(entry).use { input ->
                    Files.newOutputStream(target).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            expanded += n
                            if (expanded > maxExpandedBytes) return Either.Left(DownloadFailure(DownloadProblem.OVERSIZE))
                            if (expanded >= nextSpaceCheck) {
                                if (disk.usableSpace < buffer.size) return Either.Left(DownloadFailure(DownloadProblem.UNAVAILABLE))
                                nextSpaceCheck += SPACE_CHECK_STEP
                            }
                            rowLimit@ for (i in 0 until n) {
                                if (buffer[i] == 10.toByte()) {
                                    lineBytes = 0
                                    if (!occurrence) continue@rowLimit
                                    rows++
                                    if (rows > maxRows + 1) return Either.Left(DownloadFailure(DownloadProblem.OVERSIZE))
                                } else {
                                    lineBytes++
                                    if (lineBytes > MAX_LINE_BYTES) return Either.Left(DownloadFailure(DownloadProblem.OVERSIZE))
                                }
                            }
                            crc.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                        }
                    }
                }
                if (occurrence && lineBytes != 0 && rows > maxRows) return Either.Left(DownloadFailure(DownloadProblem.OVERSIZE))
                if (crc.value != entry.crc) return Either.Left(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
            }
            val occurrenceFile = zip.resolveSibling(OCCURRENCE_ENTRY)
            val headers = Files.newBufferedReader(occurrenceFile, StandardCharsets.ISO_8859_1).use { it.readLine()?.split('\t')?.toSet().orEmpty() }
            if (!headers.containsAll(QUIZ_OCCURRENCE_HEADERS) || ("taxonKey" !in headers && "acceptedTaxonKey" !in headers)) {
                return Either.Left(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
            }
            Either.Right(
                UnpackedTaxonObservationsEnrichmentArchive(occurrenceFile, zip.resolveSibling(MULTIMEDIA_ENTRY).takeIf(Files::exists)),
            )
        }
    } catch (_: IOException) {
        Either.Left(DownloadFailure(DownloadProblem.INVALID_ARCHIVE))
    }

    override fun readEnrichmentOccurrences(archive: UnpackedTaxonObservationsEnrichmentArchive, onLine: (DwcaLine<DwcaOccurrenceRow>) -> Boolean) =
        readUnpacked(archive.occurrences, onLine, ::occurrence)

    override fun readEnrichmentMultimedia(archive: UnpackedTaxonObservationsEnrichmentArchive, onLine: (DwcaLine<DwcaMultimediaRow>) -> Boolean) =
        readUnpacked(archive.multimedia, onLine, ::multimedia)

    private fun <T> readUnpacked(
        path: Path?, onLine: (DwcaLine<T>) -> Boolean, toRow: ((String) -> String?) -> T?,
    ): Either<WorkflowError, Unit> = try {
        // ISO-8859-1 maps bytes one to one, so each line can be checked as UTF-8 on its own.
        path?.let { Files.newBufferedReader(it, StandardCharsets.ISO_8859_1).use { reader -> readLines(reader, onLine, toRow, ::strictUtf8) } }
        Either.Right(Unit)
    } catch (_: IOException) {
        Either.Left(ServerError("Could not read the verified enrichment archive"))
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
                readLines(reader, onLine, toRow)
            }
        }
        Either.Right(Unit)
    } catch (ex: IOException) {
        Either.Left(ServerError("Could not read $zipPath: ${ex.message}"))
    }

    /** [decode] returns null for a line whose bytes are not text; by default lines are already text. */
    private fun <T> readLines(
        reader: BufferedReader,
        onLine: (DwcaLine<T>) -> Boolean,
        toRow: ((String) -> String?) -> T?,
        decode: (String) -> String? = { it },
    ) {
        val header = reader.readLine() ?: return
        val columns = header.split('\t').withIndex().associate { (index, name) -> name.trim() to index }
        while (true) {
            val raw = reader.readLine() ?: break
            if (raw.isEmpty()) continue
            val line = decode(raw)
            val fields = (line ?: lenientUtf8(raw)).split('\t')
            val cell = { name: String -> columns[name]?.let { fields.getOrNull(it) }?.trim()?.ifEmpty { null } }
            val row = if (line == null || fields.size < columns.size) null else toRow(cell)
            val result = if (row != null) DwcaLine.Row(row) else
                DwcaLine.Malformed(cell("gbifID")?.toLongOrNull(), cell("identifier"), cell("license"))
            if (!onLine(result)) break
        }
    }

    private fun strictUtf8(raw: String): String? = try {
        StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw.toByteArray(StandardCharsets.ISO_8859_1))).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun lenientUtf8(raw: String) = String(raw.toByteArray(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8)

    private companion object {
        const val OCCURRENCE_ENTRY = "occurrence.txt"
        const val MULTIMEDIA_ENTRY = "multimedia.txt"
        const val MAX_LINE_BYTES = 1024 * 1024
        const val SPACE_CHECK_STEP = 64L * 1024 * 1024
        val QUIZ_OCCURRENCE_HEADERS = setOf("gbifID", "datasetKey", "eventDate", "occurrenceStatus", "license")
    }
}
