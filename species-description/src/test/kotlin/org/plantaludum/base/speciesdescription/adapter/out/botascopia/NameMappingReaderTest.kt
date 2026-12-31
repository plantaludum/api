package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class NameMappingReaderTest {

    @TempDir
    lateinit var directory: Path

    private val reader = NameMappingReader()

    private fun file(content: String): String = directory.resolve("names.csv").also { Files.writeString(it, content) }.toString()

    @Test
    fun `reads each name with its taxon id`() {
        val mapping = reader.read(file("name,taxon_id\nMutarda arvensis,6TGBC\n\"Fragaria × ananassa\", 3GQ8M \n")).getOrNull()

        assertThat(mapping).isEqualTo(mapOf("Mutarda arvensis" to "6TGBC", "Fragaria × ananassa" to "3GQ8M"))
    }

    @Test
    fun `a file with only its header maps nothing`() {
        assertThat(reader.read(file("taxon_id,name\n")).getOrNull()).isEqualTo(emptyMap())
    }

    @Test
    fun `a missing file, a missing column, an incomplete line and a name with two ids are refused`() {
        assertThat(reader.read(directory.resolve("absent.csv").toString()).leftOrNull()!!.message).contains("not found")
        assertThat(reader.read(file("name,id\nA b,X\n")).leftOrNull()!!.message).contains("needs the columns name and taxon_id")
        assertThat(reader.read(file("name,taxon_id\nA b,\n")).leftOrNull()!!.message).contains("line 2")
        assertThat(reader.read(file("name,taxon_id\nA b,X\nA b,Y\n")).leftOrNull()!!.message).contains("A b has two taxon ids")
    }
}
