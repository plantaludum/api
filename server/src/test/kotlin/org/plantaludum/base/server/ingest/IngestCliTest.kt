package org.plantaludum.base.server.ingest

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory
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

    // --- Botascopia descriptions ---

    private val descriptionTables = listOf(
        "description_schema", "description_node", "description_option", "description_label",
        "taxon_description_value", "description_source", "taxon_description_value_source",
    )

    private fun cleanDescriptions() {
        jdbcTemplate.execute("truncate table ${descriptionTables.joinToString()} restart identity cascade")
        jdbcTemplate.update(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) values " +
                "('BOTF1', 'Botatestiaceae Juss.', 'Botatestiaceae', 'family', 'accepted'), " +
                "('BOTS1', 'Botatestia alba L.', 'Botatestia alba', 'species', 'accepted'), " +
                "('BOTS2', 'Botatestia nigra L.', 'Botatestia nigra', 'species', 'accepted') on conflict do nothing",
        )
    }

    private fun count(table: String, where: String = "true"): Int =
        jdbcTemplate.queryForObject("select count(*) from $table where $where", Int::class.java)!!

    private fun schemaFile(transform: (String) -> String = { it }): String =
        archive.resolve("schema.json")
            .also { Files.writeString(it, transform(javaClass.getResource("/botascopia/schema.json")!!.readText())) }
            .toString()

    // Every line names its contributors as the export does; none of them may leave the file.
    private fun writeExport(): String {
        val agnes = "[148: agnes.contributor@contributors.test]"
        val both = "[148: agnes.contributor@contributors.test];[7: \"Paul, C.\" <paul@contributors.test>]"
        fun quoted(cell: String) = "\"" + cell.replace("\"", "\"\"") + "\""
        val lines = listOf(
            "Latin,Path,Value,Author,Source,Verified,Family",
            "Botatestia alba L.,morphology.life-mode.milieu,[terrestrial:1],$agnes,isbn:9782410013184,true,Botatestiaceae",
            "Botatestia alba L.,morphology.outlook.maximal-height,(10 - 60),${quoted(both)},isbn:9782410013184;url:https://flora.test/alba,false,Botatestiaceae",
            "Botatestia alba L.,morphology.outlook.illustration.photo,${quoted("\"Botatestia_photo.jpeg\"")},$agnes,${quoted("img:\"Agnes\" (CC-BY-SA)")},true,Botatestiaceae",
            "Botatestia alba L.,properties.anecdote,${quoted("\"propri\\195\\169t\\195\\169s\"")},$agnes,obs:Obs. pers.;web:ailleurs,false,Botatestiaceae",
            "Botatestiaceae ,morphology.life-mode.milieu,[terrestrial:0.5 aquatic:0.5],${quoted(both)},,true,Botatestiaceae",
            "Botatestia vetus Auct.,ecology.eive.light,6.7,$agnes,doi:10.12705/624.10,false,Botatestiaceae",
            "Botatestia ignota L.,morphology.life-mode.milieu,[terrestrial:1],$agnes,,false,Botatestiaceae",
            "Botatestia ignota L.,ecology.eive.light,6.7,$agnes,,false,Botatestiaceae",
            "Botatestia alba L.,morphology.life-mode.milieu,[lunar:1],$agnes,,false,Botatestiaceae",
            "Botatestia alba L.,morphology.life-mode.dev-type,[annual:-0.33 biennial:0.33],$agnes,,false,Botatestiaceae",
            "Botatestia alba L.,morphology.nowhere,[x:1],$agnes,,false,Botatestiaceae",
            "Botatestia alba L.,morphology.life-mode.dev-type.perennial,[short:0.5 long:0.5],$agnes,,false,Botatestiaceae",
        )
        return archive.resolve("export.csv").also { Files.writeString(it, lines.joinToString("\n", postfix = "\n")) }.toString()
    }

    private fun writeNames(): String =
        archive.resolve("names.csv").also { Files.writeString(it, "name,taxon_id\nBotatestia vetus,BOTS2\n") }.toString()

    /** Runs the command and returns its exit status with everything it printed and logged. */
    private fun runCaptured(vararg args: String): Pair<Int, String> {
        val out = ByteArrayOutputStream()
        val originalOut = System.out
        val originalErr = System.err
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val module = LoggerFactory.getLogger("org.plantaludum.base.speciesdescription") as Logger
        val moduleLevel = module.level
        val logs = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(logs)
        module.level = Level.TRACE
        val exit = try {
            System.setOut(PrintStream(out, true))
            System.setErr(PrintStream(out, true))
            CommandLine(ingestCommand, factory).execute(*args)
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
            root.detachAppender(logs)
            module.level = moduleLevel
        }
        val logged = logs.list.joinToString("\n") { event ->
            listOfNotNull(event.formattedMessage, event.throwableProxy?.message, event.mdcPropertyMap?.toString()).joinToString(" ")
        }
        return exit to "$out\n$logged"
    }

    @Test
    fun `botascopia schema dry-run reports a first load and writes nothing`() {
        cleanDescriptions()

        val (exit, out) = run("botascopia", "schema", "--file", schemaFile(), "--dry-run")

        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("Botascopia schema dry-run (nothing written)")
        assertThat(out).contains("fields_added                13")
        assertThat(count("description_schema")).isEqualTo(0)
        assertThat(count("description_label")).isEqualTo(0)
    }

    @Test
    fun `botascopia schema loads a file, reports the same version unchanged, then the differences of a newer one`() {
        cleanDescriptions()

        val (exit, out) = run("botascopia", "schema", "--file", schemaFile())
        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("Botascopia schema load")
        assertThat(out).contains("source_ref                  production")
        assertThat(out).contains("source_commit               580e655ddcb1a9e04f72f5ff9d860448e25a4803")
        assertThat(out).contains("source_committed_at         2026-12-02T15:17:12Z")
        assertThat(out).contains("nodes                       24")
        assertThat(out).contains("fields                      13")
        assertThat(out).contains("options                     14")
        assertThat(out).contains("fields_added                13")
        assertThat(out).contains("options_added               14")
        assertThat(out).contains("values_not_defined          0")
        assertThat(count("description_schema", "current")).isEqualTo(1)
        assertThat(count("description_node")).isEqualTo(24)
        assertThat(count("description_label", "origin = 'BOTASCOPIA' and language = 'fra'")).isEqualTo(45)

        val (_, again) = run("botascopia", "schema", "--file", schemaFile())
        assertThat(again).contains("Botascopia schema unchanged (nothing written)")
        assertThat(count("description_schema")).isEqualTo(1)

        jdbcTemplate.update(
            "insert into taxon_description_value (taxon_id, path, field_path, value, verified, origin, updated_at) " +
                "values ('BOTS1', 'properties.human-toxicity', 'properties.human-toxicity', '[{\"key\": \"no\", \"weight\": 1}]', false, 'BOTASCOPIA', now())",
        )
        val newer = schemaFile {
            it.replace("580e655ddcb1a9e04f72f5ff9d860448e25a4803", "b".repeat(40))
                .replace(Regex(""",\s*\{\s*"key": "no",\s*"label": "non",\s*"help": null,\s*"defaultWeight": 1\s*}"""), "")
        }
        val (newerExit, newerOut) = run("botascopia", "schema", "--file", newer)
        assertThat(newerExit).isEqualTo(0)
        assertThat(newerOut).contains("source_commit               ${"b".repeat(40)}")
        assertThat(newerOut).contains("fields_added                0")
        assertThat(newerOut).contains("options_removed             1")
        assertThat(newerOut).contains("values_not_defined          1")
        assertThat(newerOut).contains("values_not_defined[option removed] 1")
        assertThat(count("description_schema")).isEqualTo(2)
        assertThat(count("description_schema", "current and source_commit = '${"b".repeat(40)}'")).isEqualTo(1)
        assertThat(count("taxon_description_value")).isEqualTo(1)
    }

    @Test
    fun `botascopia schema refuses an invalid file with exit 1, names the problem and keeps the schema`() {
        cleanDescriptions()
        run("botascopia", "schema", "--file", schemaFile())

        val (exit, out) = runCaptured("botascopia", "schema", "--file", schemaFile { it.replace("\"kind\": \"TAXON_NAME\",", "") })

        assertThat(exit).isEqualTo(1)
        assertThat(out).contains("FAILED")
        assertThat(out).contains("field not-confuse.confusion-threat.yes[].name has no kind")
        assertThat(count("description_schema")).isEqualTo(1)

        val (missingExit, _) = runCaptured("botascopia", "schema", "--file", archive.resolve("missing.json").toString())
        assertThat(missingExit).isEqualTo(1)
    }

    @Test
    fun `botascopia data fails with exit 1 and asks for a schema while none is loaded`() {
        cleanDescriptions()

        val (exit, out) = runCaptured("botascopia", "data", "--file", writeExport())

        assertThat(exit).isEqualTo(1)
        assertThat(out).contains("load a schema first")
        assertThat(count("taxon_description_value")).isEqualTo(0)
    }

    @Test
    fun `botascopia data dry-runs, imports, then a second run changes nothing`() {
        cleanDescriptions()
        run("botascopia", "schema", "--file", schemaFile())
        val export = writeExport()

        val (dryExit, dry) = run("botascopia", "data", "--file", export, "--names", writeNames(), "--dry-run")
        assertThat(dryExit).isEqualTo(0)
        assertThat(dry).contains("Botascopia data dry-run (nothing written)")
        assertThat(dry).contains("lines_read                  12")
        assertThat(dry).contains("values_accepted             5")
        assertThat(dry.contains("values_inserted")).isEqualTo(false)
        assertThat(count("taxon_description_value")).isEqualTo(0)

        val (exit, out) = run("botascopia", "data", "--file", export, "--names", writeNames())
        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("Botascopia data import")
        assertThat(out).contains("lines_read                  12")
        assertThat(out).contains("values_accepted             5")
        assertThat(out).contains("lines_skipped[unresolved name] 2")
        assertThat(out).contains("lines_skipped[unknown option] 1")
        assertThat(out).contains("lines_skipped[invalid weight] 1")
        assertThat(out).contains("lines_skipped[unknown path] 1")
        assertThat(out).contains("lines_skipped[wrong shape] 1")
        assertThat(out).contains("photos_skipped              1")
        assertThat(out).contains("sources_left_out            1")
        assertThat(out).contains("taxa_matched                3")
        assertThat(out).contains("unresolved_names            1")
        assertThat(out).contains("unresolved_name[Botatestia ignota] 2")
        assertThat(out).contains("values_inserted             5")
        assertThat(out).contains("values_updated              0")
        assertThat(out).contains("values_unchanged            0")
        assertThat(out).contains("values_kept_outside_file    0")
        assertThat(out).contains("duration_ms")

        assertThat(count("taxon_description_value", "taxon_id = 'BOTS1'")).isEqualTo(3)
        assertThat(count("taxon_description_value", "taxon_id = 'BOTF1' and verified")).isEqualTo(1)
        assertThat(count("taxon_description_value", "taxon_id = 'BOTS2' and path = 'ecology.eive.light' and value = '{\"min\": 6.7, \"max\": 6.7}'")).isEqualTo(1)
        assertThat(count("taxon_description_value", "path = 'properties.anecdote' and value = '{\"text\": \"propriétés\"}'")).isEqualTo(1)
        assertThat(count("taxon_description_value", "path like '%photo%'")).isEqualTo(0)
        assertThat(count("description_source")).isEqualTo(4)
        assertThat(count("taxon_description_value_source")).isEqualTo(5)

        val (_, again) = run("botascopia", "data", "--file", export, "--names", writeNames())
        assertThat(again).contains("values_inserted             0")
        assertThat(again).contains("values_updated              0")
        assertThat(again).contains("values_unchanged            5")
        assertThat(count("taxon_description_value")).isEqualTo(5)
    }

    @Test
    fun `botascopia data without the mapping file leaves the synonym unresolved, and limit stops early`() {
        cleanDescriptions()
        run("botascopia", "schema", "--file", schemaFile())

        val (exit, out) = run("botascopia", "data", "--file", writeExport(), "--dry-run")
        assertThat(exit).isEqualTo(0)
        assertThat(out).contains("unresolved_names            2")
        assertThat(out).contains("unresolved_name[Botatestia vetus] 1")
        assertThat(out).contains("values_accepted             4")

        val (limitedExit, limited) = run("botascopia", "data", "--file", writeExport(), "--limit", "3")
        assertThat(limitedExit).isEqualTo(0)
        assertThat(limited).contains("lines_read                  3")
        assertThat(limited).contains("values_inserted             2")
        assertThat(limited).contains("photos_skipped              1")
    }

    @Test
    fun `no e-mail address of the export is in the database, the output or the logs`() {
        cleanDescriptions()
        run("botascopia", "schema", "--file", schemaFile())
        val export = writeExport()
        val broken = archive.resolve("broken.csv")
            .also { Files.writeString(it, "Latin,Path,Author\nBotatestia alba L.,morphology.life-mode.milieu,[148: agnes.contributor@contributors.test]\n") }
            .toString()

        val printed = listOf(
            runCaptured("botascopia", "data", "--file", export, "--names", writeNames(), "--dry-run"),
            runCaptured("botascopia", "data", "--file", export, "--names", writeNames()),
            runCaptured("botascopia", "data", "--file", export),
            runCaptured("botascopia", "data", "--file", broken),
        )

        assertThat(printed.map { it.first }).isEqualTo(listOf(0, 0, 0, 1))
        assertThat(printed[1].second).contains("values_inserted             5")
        assertThat(printed[3].second).contains("no column Value")
        printed.forEach { (_, text) ->
            assertThat(text).doesNotContain("contributors.test")
            assertThat(text).doesNotContain("agnes")
            assertThat(text).doesNotContain("Paul, C.")
        }
        val stored = descriptionTables.joinToString("\n") { table ->
            jdbcTemplate.queryForList("select t::text from $table t", String::class.java).joinToString("\n")
        }
        assertThat(stored).contains("9782410013184")
        assertThat(stored).doesNotContain("contributors.test")
        assertThat(stored).doesNotContain("agnes")
        assertThat(stored).doesNotContain("Paul")
    }

    @Test
    fun `botascopia used incorrectly is a usage error`() {
        assertThat(runCaptured("botascopia").first).isEqualTo(CommandLine.ExitCode.USAGE)
        assertThat(runCaptured("botascopia", "schema").first).isEqualTo(CommandLine.ExitCode.USAGE)
        assertThat(runCaptured("botascopia", "data").first).isEqualTo(CommandLine.ExitCode.USAGE)
        assertThat(runCaptured("botascopia", "data", "--file", "export.csv", "--limit", "0").first).isEqualTo(CommandLine.ExitCode.USAGE)
        assertThat(runCaptured("botascopia", "data", "--file", "export.csv", "--limit", "-3").first).isEqualTo(CommandLine.ExitCode.USAGE)
    }
}
