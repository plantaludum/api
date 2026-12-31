package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.NameMappingPort
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** Reads the name mapping file: a UTF-8 CSV with the columns `name` and `taxon_id`. */
internal class NameMappingReader : NameMappingPort {

    override fun read(path: String): Either<DescriptionFailure, Map<String, String>> {
        val file = Path.of(path)
        if (!Files.isRegularFile(file)) return DescriptionFailure.InvalidInput("Name mapping file not found: $path").left()
        return try {
            Files.newBufferedReader(file, StandardCharsets.UTF_8).use { reader ->
                val records = CsvRecords(reader)
                val header = records.next()?.map { it.orEmpty().removePrefix(BYTE_ORDER_MARK).trim() }
                    ?: return DescriptionFailure.InvalidInput("Name mapping file is empty: $path").left()
                val name = header.indexOf(NAME)
                val taxonId = header.indexOf(TAXON_ID)
                if (name < 0 || taxonId < 0) {
                    return DescriptionFailure.InvalidInput("Name mapping file needs the columns $NAME and $TAXON_ID").left()
                }
                val mapping = LinkedHashMap<String, String>()
                while (true) {
                    val cells = records.next() ?: break
                    val mappedName = cells.getOrNull(name)?.trim().orEmpty()
                    val mappedId = cells.getOrNull(taxonId)?.trim().orEmpty()
                    if (mappedName.isEmpty() || mappedId.isEmpty()) {
                        return DescriptionFailure.InvalidInput("Name mapping file, line ${records.recordLine}: a name and a taxon id are required").left()
                    }
                    val previous = mapping.put(mappedName, mappedId)
                    if (previous != null && previous != mappedId) {
                        return DescriptionFailure.InvalidInput("Name mapping file, line ${records.recordLine}: $mappedName has two taxon ids").left()
                    }
                }
                mapping.right()
            }
        } catch (ex: IOException) {
            DescriptionFailure.InvalidInput("Name mapping file cannot be read: ${ex.javaClass.simpleName}").left()
        }
    }

    private companion object {
        const val NAME = "name"
        const val TAXON_ID = "taxon_id"
        const val BYTE_ORDER_MARK = "\uFEFF"
    }
}
