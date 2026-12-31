package org.plantaludum.base.speciesdescription.adapter.out.botascopia

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.speciesdescription.application.port.out.ExportLine
import org.plantaludum.base.speciesdescription.application.port.out.ExportRecord
import org.plantaludum.base.speciesdescription.application.port.out.ExportedValue
import org.plantaludum.base.speciesdescription.domain.ChosenOption
import org.plantaludum.base.speciesdescription.domain.SourceKind
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class DataExportReaderTest {

    @TempDir
    lateinit var directory: Path

    private val reader = DataExportReader()
    private val header = "Latin,Path,Value,Author,Source,Verified,Family"

    private fun export(vararg lines: String, header: String = this.header): String =
        exportBytes((listOf(header) + lines).joinToString("\n", postfix = "\n").toByteArray(StandardCharsets.UTF_8))

    private fun exportBytes(bytes: ByteArray): String = directory.resolve("export.csv").also { Files.write(it, bytes) }.toString()

    private fun records(path: String): List<ExportRecord> = buildList {
        assertThat(reader.read(path) { add(it); true }.isRight()).isTrue()
    }

    private fun lines(path: String): List<ExportLine> = records(path).map { (it as ExportRecord.Line).line }

    private fun line(csv: String): ExportLine = lines(export(csv)).single()

    private fun option(key: String, weight: String) = ChosenOption(key, BigDecimal(weight))

    @Test
    fun `reads the name, the path, the value, the sources and the verified flag of a line`() {
        val line = line("Geraniaceae ,morphology.life-mode.milieu,[terrestrial:1],[148: someone@example.org],isbn:9782410013184,true,Geraniaceae")

        assertThat(line.lineNumber).isEqualTo(2L)
        assertThat(line.name).isEqualTo("Geraniaceae")
        assertThat(line.path).isEqualTo("morphology.life-mode.milieu")
        assertThat(line.value).isEqualTo(ExportedValue.Choice(listOf(option("terrestrial", "1"))))
        assertThat(line.sources.map { it.kind to it.reference }).containsExactly(SourceKind.ISBN to "9782410013184")
        assertThat(line.verified).isTrue()
    }

    @Test
    fun `the columns are found by name whatever their order, and the author column may be absent`() {
        val path = export(
            "false,obs:obs. pers.,\"(10 - 60)\",morphology.outlook.maximal-height,Bellis perennis L.",
            header = "Verified,Source,Value,Path,Latin",
        )

        val line = lines(path).single()
        assertThat(line.name).isEqualTo("Bellis perennis L.")
        assertThat(line.value).isEqualTo(ExportedValue.Range(BigDecimal("10"), BigDecimal("60")))
        assertThat(line.sources.single().kind).isEqualTo(SourceKind.OBSERVATION)
        assertThat(line.verified).isFalse()
    }

    @Test
    fun `no line holds a contributor`() {
        val path = export(
            "Asteraceae ,morphology.life-mode.dev-type,[annual:0.33 biennial:0.33],[7: agnes@example.org];[0: ],url:https://example.org/,true,Asteraceae",
            "Asteraceae ,properties.anecdote,\"\"\"Une anecdote\"\"\",\"[12: \"\"quoted, name\"\" <paul@example.org>]\",,false,Asteraceae",
        )

        val read = lines(path)
        assertThat(read).hasSize(2)
        read.forEach { line ->
            assertThat(line.toString()).doesNotContain("example.org>")
            assertThat(line.toString()).doesNotContain("agnes")
            assertThat(line.toString()).doesNotContain("paul")
        }
        assertThat(read[1].value).isEqualTo(ExportedValue.Quoted("Une anecdote"))
    }

    @Test
    fun `a choice holds its options in order, with keys that hold signs`() {
        val line = line("Bellis perennis L.,a.b,[capsule:0.5 siliqua:0.5 11+:0.25 connate<50%:1],,,false,")

        assertThat(line.value).isEqualTo(
            ExportedValue.Choice(listOf(option("capsule", "0.5"), option("siliqua", "0.5"), option("11+", "0.25"), option("connate<50%", "1"))),
        )
    }

    @Test
    fun `a negative weight is read as it is written`() {
        val line = line("Bellis perennis L.,a.b,[base:-0.33 inferior:0.33 superior:0.33],,,false,")

        assertThat((line.value as ExportedValue.Choice).options.first()).isEqualTo(option("base", "-0.33"))
    }

    @Test
    fun `a single number in a range field is a range with equal bounds`() {
        assertThat(line("Bellis perennis L.,ecology.eive.light,6.7,,,false,").value)
            .isEqualTo(ExportedValue.Range(BigDecimal("6.7"), BigDecimal("6.7")))
        assertThat(line("Bellis perennis L.,ecology.eive.light,0,,,false,").value)
            .isEqualTo(ExportedValue.Range(BigDecimal("0"), BigDecimal("0")))
        assertThat(line("Bellis perennis L.,ecology.eive.light,(1.5 - 3),,,false,").value)
            .isEqualTo(ExportedValue.Range(BigDecimal("1.5"), BigDecimal("3")))
    }

    @Test
    fun `a text loses its quotes and gets its escaped bytes decoded`() {
        val line = line(
            "Asteraceae ,properties.property,\"\"\"propri\\195\\169t\\195\\169s d\\226\\128\\153une \\\"\"herbe sacr\\195\\169e\\\"\"\\nfin\"\"\",,,false,",
        )

        assertThat(line.value).isEqualTo(ExportedValue.Quoted("propriétés d’une \"herbe sacrée\"\nfin"))
    }

    @Test
    fun `a text written in raw UTF-8 is read as it is`() {
        assertThat(line("Asteraceae ,properties.property,\"\"\"Flore et végétation\"\"\",,,false,").value)
            .isEqualTo(ExportedValue.Quoted("Flore et végétation"))
    }

    @Test
    fun `a byte that is not valid UTF-8 is read as Windows-1252`() {
        val bytes = "$header\nAsteraceae ,properties.property,\"\"\"avant ".toByteArray(StandardCharsets.UTF_8) +
            byteArrayOf(0x97.toByte()) +
            " après é\"\"\",,,false,\n".toByteArray(StandardCharsets.UTF_8)

        assertThat(lines(exportBytes(bytes)).single().value).isEqualTo(ExportedValue.Quoted("avant — après é"))
    }

    @Test
    fun `an empty text and a value of no known shape are kept as such for the checks`() {
        assertThat(line("Asteraceae ,not-confuse.confusion-threat.yes.type0.name,\"\"\"\"\"\",,,false,").value)
            .isEqualTo(ExportedValue.Quoted(""))
        assertThat(line("Asteraceae ,a.b,maybe,,,false,").value).isEqualTo(ExportedValue.Unreadable)
        assertThat(line("Asteraceae ,a.b,[capsule],,,false,").value).isEqualTo(ExportedValue.Unreadable)
        assertThat(line("Asteraceae ,a.b,[capsule:half],,,false,").value).isEqualTo(ExportedValue.Unreadable)
        assertThat(line("Asteraceae ,a.b,,,,false,").value).isEqualTo(ExportedValue.Unreadable)
    }

    @Test
    fun `sources keep their order and their kind`() {
        val line = line(
            "Bellis perennis L.,a.b,[x:1],,isbn:9782889149513;url:https://ucjeps.berkeley.edu/eflora/;doi:10.12705/624.10;obs:observation personnelle,false,",
        )

        assertThat(line.sources.map { it.kind to it.reference }).containsExactly(
            SourceKind.ISBN to "9782889149513",
            SourceKind.URL to "https://ucjeps.berkeley.edu/eflora/",
            SourceKind.DOI to "10.12705/624.10",
            SourceKind.OBSERVATION to "observation personnelle",
        )
        assertThat(line.sourcesLeftOut).isEqualTo(0)
    }

    @Test
    fun `a cited work is stored as its title then its authors`() {
        val line = line(
            "Bellis perennis L.,a.b,[x:1],," +
                "\"ref:\"\"Botanique Syst\\195\\169matique Judd et al. 2002\"\" \"\"\"\";" +
                "ref:\"\"Encyclopédie des plantes alimentaires\"\" \"\"Michel Chauvet\"\";" +
                "ref:\"\"Burrows (1993). \\\"\"Impatiens\\\"\". Journal.\"\" \"\"\"\"\",false,",
        )

        assertThat(line.sources.map { it.reference }).containsExactly(
            "Botanique Systématique Judd et al. 2002",
            "Encyclopédie des plantes alimentaires, Michel Chauvet",
            "Burrows (1993). \"Impatiens\". Journal.",
        )
        assertThat(line.sources.all { it.kind == SourceKind.REFERENCE }).isTrue()
    }

    @Test
    fun `a source that holds a semicolon is written between quotes and is one source`() {
        val line = line(
            "Rosa arvensis Huds.,a.b,[x:1],," +
                "\"url:https://www.tela-botanica.org/;\"\"url:https://flora.example.com/search.pl?action=SPECIES;name=Rosa%20arvensis\"\";" +
                "\"\"ref:\\\"\"Sterile and Fertile; ZHANG Xiao-Ling; REN Yi\\\"\" \\\"\"\\\"\"\"\"\",false,",
        )

        assertThat(line.sources.map { it.kind to it.reference }).containsExactly(
            SourceKind.URL to "https://www.tela-botanica.org/",
            SourceKind.URL to "https://flora.example.com/search.pl?action=SPECIES;name=Rosa%20arvensis",
            SourceKind.REFERENCE to "Sterile and Fertile; ZHANG Xiao-Ling; REN Yi",
        )
    }

    @Test
    fun `a source with another prefix or without reference is left out and counted`() {
        val line = line(
            "Asteraceae ,a.b,[x:1],,\"img:\"\"Derek Ramsey\"\" (CC-BY-SA) [\"\"Wikimedia\"\"];isbn:;isbn:9782410013184;web:example\",true,",
        )

        assertThat(line.sources.map { it.reference }).containsExactly("9782410013184")
        assertThat(line.sourcesLeftOut).isEqualTo(3)
    }

    @Test
    fun `a line without source has none`() {
        val line = line("Ranunculaceae ,properties.allergy,[no:1],,,false,Ranunculaceae")

        assertThat(line.sources).isEmpty()
        assertThat(line.sourcesLeftOut).isEqualTo(0)
    }

    @Test
    fun `only the value true is verified`() {
        assertThat(line("A b,a.b,[x:1],,,true,").verified).isTrue()
        assertThat(line("A b,a.b,[x:1],,,false,").verified).isFalse()
        assertThat(line("A b,a.b,[x:1],,,,").verified).isFalse()
        assertThat(line("A b,a.b,[x:1],,,TRUE,").verified).isFalse()
    }

    @Test
    fun `a line with too few cells is malformed, and reading goes on`() {
        val read = records(export("Asteraceae ,a.b", "Asteraceae ,a.b,[x:1],,,false,"))

        assertThat(read[0]).isEqualTo(ExportRecord.Malformed(2))
        assertThat((read[1] as ExportRecord.Line).line.lineNumber).isEqualTo(3L)
    }

    @Test
    fun `reading stops when the caller says so`() {
        val path = export("A b,a.b,[x:1],,,false,", "A b,a.c,[x:1],,,false,", "A b,a.d,[x:1],,,false,")
        val seen = mutableListOf<ExportRecord>()

        reader.read(path) { seen += it; seen.size < 2 }

        assertThat(seen).hasSize(2)
    }

    @Test
    fun `a file without a required column, an empty file and a missing file are refused`() {
        val noValue = reader.read(export("A b,a.b,,,false,", header = "Latin,Path,Author,Source,Verified,Family")) { true }
        assertThat(noValue.leftOrNull()!!.message).contains("no column Value")

        assertThat(reader.read(exportBytes(ByteArray(0))) { true }.leftOrNull()!!.message).contains("empty")
        assertThat(reader.read(directory.resolve("absent.csv").toString()) { true }.leftOrNull()!!.message).contains("not found")
    }

    @Test
    fun `a file with a byte order mark and Windows line ends reads the same`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "$header\r\nBellis perennis L.,a.b,[x:1],,,true,\r\n".toByteArray(StandardCharsets.UTF_8)

        val line = lines(exportBytes(bytes)).single()
        assertThat(line.name).isEqualTo("Bellis perennis L.")
        assertThat(line.verified).isTrue()
    }
}
