package org.plantaludum.base.server.ingest

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.server.seeder.SeederTestSupport
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import picocli.CommandLine
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The `ingest` command tree against a migrated Testcontainers PostgreSQL and a tiny generated archive.
 *
 * The context is rebuilt before this class: `ModuleApiRegistry` is static for the whole JVM, so the
 * import API would otherwise resolve to the context of whichever test class booted last, and write
 * into that class's database instead of this one (analyze A12).
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class IngestCliTest : SeederTestSupport() {

    @Autowired lateinit var factory: CommandLine.IFactory
    @Autowired lateinit var ingestCommand: IngestCommand
    @Autowired lateinit var jdbcTemplate: JdbcTemplate

    @TempDir
    lateinit var archive: Path

    private fun writeArchive() {
        Files.writeString(
            archive.resolve("NameUsage.tsv"),
            listOf(
                "col:ID\tcol:parentID\tcol:status\tcol:rank\tcol:scientificName\tcol:authorship\tcol:genus",
                "CLIG1\t\taccepted\tgenus\tClitestia\tL.\t",
                "CLIS1\tCLIG1\taccepted\tspecies\tClitestia alba\tL.\tClitestia",
                "CLIS2\tCLIG1\taccepted\tspecies\tClitestia nigra\tL.\tClitestia",
                "CLIX1\tCLIS1\tsynonym\tspecies\tClitestia old\t\t",
            ).joinToString("\n", postfix = "\n"),
        )
        Files.writeString(
            archive.resolve("VernacularName.tsv"),
            "col:taxonID\tcol:sourceID\tcol:name\tcol:language\nCLIS1\t1\tClitestie blanche\tfra\n",
        )
    }

    private fun run(vararg args: String): Pair<Int, String> {
        val out = ByteArrayOutputStream()
        val original = System.out
        val exit = try {
            System.setOut(PrintStream(out, true))
            CommandLine(ingestCommand, factory).execute(*args)
        } finally {
            System.setOut(original)
        }
        return exit to out.toString()
    }

    private fun cliTaxa(): Int =
        jdbcTemplate.queryForObject("select count(*) from taxon where id like 'CLI%'", Int::class.java)!!

    @Test
    fun `coldp dry-run counts the archive and writes nothing`() {
        writeArchive()

        val (exit, out) = run("coldp", "--path", archive.toString(), "--dry-run")

        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("name_usage_lines            4")
        assertThat(out).contains("usages_retained             3")
        assertThat(out).contains("usages_skipped[not accepted] 1")
        assertThat(cliTaxa()).isEqualTo(0)
    }

    @Test
    fun `coldp imports, then a second run changes nothing, and limit stops early`() {
        writeArchive()
        jdbcTemplate.update("delete from taxon where id like 'CLI%'")

        val (limitedExit, limited) = run("coldp", "--path", archive.toString(), "--limit", "2")
        assertThat(limitedExit).isEqualTo(0)
        assertThat(limited).contains("taxa_inserted               2")

        val (exit, out) = run("coldp", "--path", archive.toString())
        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("taxa_inserted               1")
        assertThat(out).contains("vernacular_names_written    1")
        assertThat(cliTaxa()).isEqualTo(3)

        val (_, again) = run("coldp", "--path", archive.toString())
        assertThat(again).contains("taxa_inserted               0")
        assertThat(again).contains("taxa_unchanged              3")
    }

    @Test
    fun `coldp fails with exit 1 on a missing archive`() {
        val (exit, _) = run("coldp", "--path", archive.resolve("missing").toString())

        assertThat(exit).isEqualTo(1)
    }

    @Test
    fun `coldp without a path is a usage error`() {
        val (exit, _) = run("coldp")

        assertThat(exit).isEqualTo(CommandLine.ExitCode.USAGE)
    }
}
