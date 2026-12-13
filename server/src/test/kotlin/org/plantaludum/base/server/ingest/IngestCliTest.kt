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
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * The `ingest` command tree against a migrated Testcontainers PostgreSQL and a tiny generated archive.
 *
 * The context is rebuilt before this class: `ModuleApiRegistry` is static for the whole JVM, so the
 * import API would otherwise resolve to the context of whichever test class booted last, and write
 * into that class's database instead of this one (analyze A12).
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class IngestCliTest : SeederTestSupport() {

    companion object {
        private val gbifRequests: MutableList<String> = Collections.synchronizedList(mutableListOf())

        // GBIF stub: every occurrence search answers the live count of the Pl@ntNet dataset.
        private val gbif: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                gbifRequests += "${exchange.requestMethod} ${exchange.requestURI}"
                val body = """{"offset":0,"limit":0,"endOfRecords":false,"count":2592699,"results":[]}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun gbifStub(registry: DynamicPropertyRegistry) {
            registry.add("observation.gbif.base-url") { "http://127.0.0.1:${gbif.address.port}" }
            registry.add("observation.ingest.gbif.username") { "" }
            registry.add("observation.ingest.gbif.password") { "" }
        }
    }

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

    @Test
    fun `gbif status prints the live count, the maximum and the predicate`() {
        val (exit, out) = run("gbif", "status")

        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("records       2592699")
        assertThat(out).contains("max_records   3000000")
        assertThat(out).contains("\"checklistKey\":\"7ddf754f-d193-4cc9-b351-99906754a03b\"")
        assertThat(gbifRequests.last()).contains("taxonKey=P")
    }

    @Test
    fun `gbif request without an account fails with exit 1 and requests nothing`() {
        val (exit, _) = run("gbif", "request")

        assertThat(exit).isEqualTo(1)
        assertThat(gbifRequests.none { it.startsWith("POST") }).isEqualTo(true)
    }

    @Test
    fun `gbif from-zip imports a DWCA archive, and dry-run writes nothing`() {
        jdbcTemplate.update(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
                "values ('GBZS1', 'Gbzipia alba L.', 'Gbzipia alba', 'species', 'accepted') on conflict do nothing",
        )
        val zip = archive.resolve("download.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            out.putNextEntry(ZipEntry("occurrence.txt"))
            out.write(
                (listOf("gbifID\teventDate\ttaxonKey\tacceptedTaxonKey\tlicense\tcountryCode") +
                    (1..3).map { "${8_800_000 + it}\t2024-05-0$it\tGBZS1\t\tCC_BY_4_0\tFR" })
                    .joinToString("\n", postfix = "\n").toByteArray(),
            )
            out.closeEntry()
            out.putNextEntry(ZipEntry("multimedia.txt"))
            out.write(
                (listOf("gbifID\ttype\tidentifier\tlicense\trightsHolder\tcreator\tcreated") +
                    (1..3).map { "${8_800_000 + it}\tStillImage\thttps://example.org/$it.jpg\tAlex (cc-by-sa)\t\tAlex\t" })
                    .joinToString("\n", postfix = "\n").toByteArray(),
            )
            out.closeEntry()
        }

        val (dryExit, dry) = run("gbif", "from-zip", zip.toString(), "--dry-run")
        assertThat(dryExit).isEqualTo(0)
        assertThat(dry).contains("occurrence_lines            3")

        val (exit, out) = run("gbif", "from-zip", zip.toString())
        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("observations_inserted       3")
        assertThat(jdbcTemplate.queryForObject("select count(*) from observation where taxon_id = 'GBZS1'", Int::class.java)).isEqualTo(3)
    }

    @Test
    fun `gbif request --dry-run prints the predicate with the checklist on the taxon filter and requests nothing`() {
        val (exit, out) = run("gbif", "request", "--dry-run")

        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("records       2592699")
        assertThat(out).contains("""{"type":"equals","key":"TAXON_KEY","value":"P","checklistKey":"7ddf754f-d193-4cc9-b351-99906754a03b"}""")
        assertThat(out).contains("""{"type":"equals","key":"DATASET_KEY","value":"7a3679ef-5582-4aaa-81f0-8c2545cafc81"}""")
        assertThat(gbifRequests.none { it.startsWith("POST") }).isEqualTo(true)
    }
}
