package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.domain.TEST_VERSION
import org.plantaludum.base.speciesdescription.domain.testLabels
import org.plantaludum.base.speciesdescription.domain.testSections
import java.nio.file.Files
import java.nio.file.Path

class SchemaFileReaderTest {

    @TempDir
    lateinit var directory: Path

    private val reader = SchemaFileReader()
    private val valid: String = javaClass.getResource("/botascopia/schema.json")!!.readText()

    private fun file(content: String): String = directory.resolve("schema.json").also { Files.writeString(it, content) }.toString()

    private fun problemOf(content: String): String {
        val failure = reader.read(file(content)).leftOrNull()
        assertThat(failure is DescriptionFailure.InvalidInput).isEqualTo(true)
        return failure!!.message
    }

    @Test
    fun `reads the version, the tree and the French texts`() {
        val read = reader.read(file(valid)).getOrNull()!!

        assertThat(read.schema.version).isEqualTo(TEST_VERSION)
        assertThat(read.schema.sections).isEqualTo(testSections())
        assertThat(read.labels).containsExactlyInAnyOrder(*testLabels().toTypedArray())
    }

    @Test
    fun `a missing file is refused`() {
        val failure = reader.read(directory.resolve("absent.json").toString()).leftOrNull()

        assertThat(failure!!.message).contains("not found")
    }

    @Test
    fun `a file that is not JSON is refused`() {
        assertThat(problemOf("{ not json")).contains("not valid JSON")
        assertThat(problemOf("[1, 2]")).contains("not a JSON object")
    }

    @Test
    fun `an unknown format version is refused before anything else is read`() {
        assertThat(problemOf(valid.replace("\"formatVersion\": 1", "\"formatVersion\": 2"))).contains("formatVersion 2")
        assertThat(problemOf("""{"sections": []}""")).contains("formatVersion none")
    }

    @Test
    fun `a field without a kind is named`() {
        val problem = problemOf(valid.replace("\"kind\": \"TAXON_NAME\",", ""))

        assertThat(problem).contains("field not-confuse.confusion-threat.yes[].name has no kind")
    }

    @Test
    fun `every problem of the file is reported at once`() {
        val problem = problemOf(
            valid
                .replace("\"kind\": \"TAXON_NAME\"", "\"kind\": \"BARCODE\"")
                .replace("\"path\": \"ecology.eive.light\"", "\"path\": \"ecology.eive\"")
                .replace("\"type\": \"LIST\"", "\"type\": \"TABLE\"")
                .replace("\"commit\": \"580e655ddcb1a9e04f72f5ff9d860448e25a4803\"", "\"commit\": \"production\"")
                .replace("\"language\": \"fra\"", "\"language\": \"eng\""),
        )

        assertThat(problem).contains("field not-confuse.confusion-threat.yes[].name has the unknown kind BARCODE")
        assertThat(problem).contains("ecology.eive is defined twice")
        assertThat(problem).contains("morphology.vegetative.buds has the unknown type TABLE")
        assertThat(problem).contains("source.commit is not a commit hash")
        assertThat(problem).contains("language is eng")
    }

    @Test
    fun `a choice field without options, a missing version and an empty tree are refused`() {
        val noOptions = Regex("\"options\": \\[[^]]*]").replaceFirst(valid, "\"options\": []")
        assertThat(problemOf(noOptions)).contains("choice field morphology.life-mode.milieu has no options")
        assertThat(problemOf(valid.replace("\"committedAt\": \"2026-12-02T15:17:12Z\"", "\"committedAt\": \"yesterday\"")))
            .contains("source.committedAt is not a date")
        assertThat(problemOf("""{"formatVersion": 1, "language": "fra", "sections": []}""")).contains("source is missing")
    }
}
