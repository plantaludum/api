package org.plantaludum.base.observation.integration

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.observation.adapter.out.dwca.DwcaZipReader
import org.plantaludum.base.observation.adapter.out.persistence.ObservationBulkLoader
import org.plantaludum.base.observation.application.port.`in`.DwcaImportCounters
import org.plantaludum.base.observation.application.port.`in`.ImportDwcaCommand
import org.plantaludum.base.observation.application.workflows.FakeTaxonResolutionPort
import org.plantaludum.base.observation.application.workflows.ImportDwcaUseCase
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The DWCA import end to end, on a generated mini archive (100 occurrences and their media, plus
 * edge cases) and a real PostgreSQL 17. The taxon referential is a fake that knows three taxa. No
 * test reads a real GBIF download.
 *
 * It lives outside the hexagonal packages because it wires a workflow to two adapters, which the
 * architecture rules forbid inside the module packages.
 */
class DwcaImportIntegrationTest {

  companion object {
    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }

    init {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database).update(Contexts())
      }
    }

    private const val OCCURRENCE_HEADER =
      "gbifID\tdatasetKey\toccurrenceID\tlicense\trecordedBy\teventDate\teventTime\tcountryCode\tstateProvince\tlocality\tverbatimLocality\t" +
        "decimalLatitude\tdecimalLongitude\tinstitutionCode\treferences\ttaxonKey\tacceptedTaxonKey"
    private const val MEDIA_HEADER = "gbifID\ttype\tformat\tidentifier\treferences\ttitle\tcreated\tcreator\tlicense\trightsHolder"
    private const val CC_BY = "http://creativecommons.org/licenses/by/4.0/legalcode"
    private const val CC_BY_NC = "http://creativecommons.org/licenses/by-nc/4.0/legalcode"
  }

  @TempDir
  lateinit var dir: Path

  private val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
  private val jdbc = JdbcTemplate(dataSource)
  private val referential = FakeTaxonResolutionPort(mapOf("SP1" to "SP1", "VAR1" to "SP1", "GEN1" to null))

  private fun useCase(batchSize: Int = 30) = ImportDwcaUseCase(DwcaZipReader(), ObservationBulkLoader(dataSource), referential, batchSize)

  @BeforeEach
  fun emptyTables() {
    jdbc.execute("TRUNCATE observation, observation_media")
  }

  private fun occurrence(
    id: Long, taxon: String?, accepted: String? = null, eventDate: String = "2024-05-01T10:20:00",
    license: String = CC_BY, locality: String = "", verbatimLocality: String = "Bois de Vincennes", references: String = "",
  ) = listOf(
    id, "7a3679ef-5582-4aaa-81f0-8c2545cafc81", "https://identify.plantnet.org/o/$id", license, "Alex", eventDate, "", "FR",
    "Île-de-France", locality, verbatimLocality, "48.85", "2.35", "Pl@ntNet", references, taxon.orEmpty(), accepted.orEmpty(),
  ).joinToString("\t")

  private fun media(id: Long, n: Int = 1, type: String = "StillImage", url: String = "https://bs.plantnet.org/$id-$n.jpg",
                    license: String = "Susan Brown (cc-by-sa)", rightsHolder: String = "", creator: String = "Susan Brown") =
    listOf(id, type, "image/jpeg", url, "", "", "2024-05-01", creator, license, rightsHolder).joinToString("\t")

  /** 100 occurrences: 88 ordinary ones and 12 edge cases, described next to each line. */
  private fun archive(occurrenceKeys: (Long) -> String = { if (it % 2 == 0L) "SP1" else "VAR1" }): Path {
    val occurrences = mutableListOf<String>()
    val medias = mutableListOf<String>()
    (1L..88L).forEach { id ->
      occurrences += occurrence(id, occurrenceKeys(id))
      medias += media(id)
      if (id > 80) medias += media(id, n = 2)
    }
    occurrences += occurrence(89, "SP1", eventDate = "")
    medias += media(89)
    occurrences += occurrence(90, "NOTINREF", accepted = "SP1")
    medias += media(90)
    occurrences += occurrence(91, "NOTINREF")
    medias += media(91)
    occurrences += occurrence(92, "SP1")
    medias += media(92, license = "All rights reserved")
    occurrences += occurrence(93, "SP1", license = CC_BY_NC)
    medias += media(93, license = "")
    occurrences += occurrence(94, "SP1")
    medias += media(94, type = "Sound")
    occurrences += occurrence(95, "SP1")
    medias += media(95, url = "ftp://example.org/95.jpg")
    occurrences += occurrence(96, "GEN1")
    medias += media(96)
    occurrences += occurrence(97, "SP1", locality = "Parc Montsouris", references = "https://identify.plantnet.org/r/97")
    medias += media(97, rightsHolder = "Muséum")
    occurrences += occurrence(98, "SP1", license = "")
    medias += media(98, license = "")
    occurrences += occurrence(99, "SP1")
    occurrences += occurrence(100, "", accepted = "")
    occurrences += "short line"
    val zip = dir.resolve("download.zip")
    ZipOutputStream(Files.newOutputStream(zip)).use { out ->
      out.putNextEntry(ZipEntry("occurrence.txt"))
      out.write((listOf(OCCURRENCE_HEADER) + occurrences).joinToString("\n", postfix = "\n").toByteArray())
      out.closeEntry()
      out.putNextEntry(ZipEntry("multimedia.txt"))
      out.write((listOf(MEDIA_HEADER) + medias).joinToString("\n", postfix = "\n").toByteArray())
      out.closeEntry()
      out.putNextEntry(ZipEntry("meta.xml"))
      out.write("<archive/>".toByteArray())
      out.closeEntry()
    }
    return zip
  }

  private fun import(zip: Path, limit: Int? = null, dryRun: Boolean = false): DwcaImportCounters =
    runBlocking { useCase().execute(ImportDwcaCommand(zip.toString(), limit = limit, dryRun = dryRun)) }
      .fold({ error("import failed: ${it.message}") }, { it.counters })

  private fun count(sql: String, vararg args: Any): Long = jdbc.queryForObject(sql, Long::class.java, *args)!!
  private fun value(sql: String, vararg args: Any): String? = jdbc.queryForList(sql, String::class.java, *args).singleOrNull()

  // The 88 ordinary occurrences, plus 90 (accepted key), 93 (record licence), 96 (genus) and 97.
  private val written = 88L + 4

  @Test
  fun `imports the occurrences with a reusable still image and counts every skip`() {
    val counters = import(archive())

    assertThat(counters.observationsInserted).isEqualTo(written)
    assertThat(count("SELECT count(*) FROM observation")).isEqualTo(written)
    assertThat(counters.occurrencesSkipped).isEqualTo(
      mapOf(
        "no usable eventDate" to 1L,
        "no taxon key" to 1L,
        "malformed line" to 1L,
        "taxon not in the referential" to 1L,
        "no reusable still image" to 5L,
      ),
    )
    assertThat(counters.mediaSkipped).isEqualTo(mapOf("not a still image" to 1L, "no web url" to 1L))
    // 88 + 8 second images, then 90, 93, 96 and 97.
    assertThat(counters.mediaWritten).isEqualTo(88L + 8 + 4)
    assertThat(counters.withoutSpecies).isEqualTo(1L)
  }

  @Test
  fun `attaches the exact taxon and its species, falling back on the accepted key`() {
    import(archive())

    assertThat(value("SELECT taxon_id || '/' || species_taxon_id FROM observation WHERE gbif_id = 1")).isEqualTo("VAR1/SP1")
    assertThat(value("SELECT taxon_id || '/' || species_taxon_id FROM observation WHERE gbif_id = 2")).isEqualTo("SP1/SP1")
    assertThat(value("SELECT taxon_id || '/' || species_taxon_id FROM observation WHERE gbif_id = 90")).isEqualTo("SP1/SP1")
    assertThat(value("SELECT taxon_id || '/' || coalesce(species_taxon_id, '-') FROM observation WHERE gbif_id = 96")).isEqualTo("GEN1/-")
  }

  @Test
  fun `maps the place, the time, the source page, the licence and the credit`() {
    import(archive())

    assertThat(value("SELECT locality FROM observation WHERE gbif_id = 1")).isEqualTo("Bois de Vincennes")
    assertThat(
      value("SELECT d.dataset_key FROM observation o JOIN gbif_observation_dataset d ON d.id = o.dataset_id WHERE o.gbif_id = 1"),
    ).isEqualTo("7a3679ef-5582-4aaa-81f0-8c2545cafc81")
    assertThat(value("SELECT locality FROM observation WHERE gbif_id = 97")).isEqualTo("Parc Montsouris")
    assertThat(value("SELECT event_time::text FROM observation WHERE gbif_id = 1")).isEqualTo("10:20:00")
    assertThat(value("SELECT source_url FROM observation WHERE gbif_id = 97")).isEqualTo("https://identify.plantnet.org/r/97")
    assertThat(value("SELECT source_url FROM observation WHERE gbif_id = 1")).isEqualTo("https://identify.plantnet.org/o/1")
    val media1 = "SELECT %s FROM observation_media m JOIN observation o ON o.id = m.observation_id WHERE o.gbif_id = ?"
    assertThat(value(media1.format("license_type"), 1)).isEqualTo("CC_BY_SA")
    assertThat(value(media1.format("license_rights_holder"), 1)).isEqualTo("Susan Brown")
    assertThat(value(media1.format("license_type"), 93)).isEqualTo("CC_BY_NC")
    assertThat(value(media1.format("license_rights_holder"), 97)).isEqualTo("Muséum")
  }

  @Test
  fun `a second run writes the same rows again and keeps the observation ids`() {
    val zip = archive()
    import(zip)
    val ids = jdbc.queryForList("SELECT id FROM observation ORDER BY gbif_id", Long::class.java)

    val second = import(zip)

    assertThat(second.observationsInserted).isEqualTo(0L)
    assertThat(second.observationsUpdated).isEqualTo(written)
    assertThat(jdbc.queryForList("SELECT id FROM observation ORDER BY gbif_id", Long::class.java)).isEqualTo(ids)
    assertThat(count("SELECT count(*) FROM observation_media")).isEqualTo(100L)
  }

  @Test
  fun `limit stages only that many occurrences and their media`() {
    val counters = import(archive(), limit = 10)

    assertThat(counters.observationsInserted).isEqualTo(10L)
    assertThat(count("SELECT count(*) FROM observation_media")).isEqualTo(10L)
  }

  @Test
  fun `dry-run reads and counts without writing`() {
    val counters = import(archive(), dryRun = true)

    assertThat(counters.dryRun).isTrue()
    assertThat(counters.occurrenceLines).isEqualTo(101L)
    assertThat(counters.mediaLines).isEqualTo(106L)
    assertThat(count("SELECT count(*) FROM observation")).isEqualTo(0L)
  }

  @Test
  fun `an archive with numeric backbone keys is refused and nothing is written`() {
    val result = runBlocking { useCase().execute(ImportDwcaCommand(archive { (5_000_000 + it).toString() }.toString())) }

    assertThat(result.leftOrNull()!!.message).contains("checklistKey")
    assertThat(count("SELECT count(*) FROM observation")).isEqualTo(0L)
  }

  @Test
  fun `an archive whose taxa the referential mostly ignores is refused`() {
    val result = runBlocking { useCase().execute(ImportDwcaCommand(archive { "UNKNOWN$it" }.toString())) }

    assertThat(result.leftOrNull()!!.message).contains("unknown")
    assertThat(count("SELECT count(*) FROM observation")).isEqualTo(0L)
  }

  @Test
  // A blocked COPY never returns: the separate thread lets the test fail instead of hanging the build.
  @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  fun `an archive larger than one COPY buffer per file loads, and loads again`() {
    val count = 2_000L
    val zip = dir.resolve("big.zip")
    ZipOutputStream(Files.newOutputStream(zip)).use { out ->
      out.putNextEntry(ZipEntry("occurrence.txt"))
      out.write((listOf(OCCURRENCE_HEADER) + (1..count).map { occurrence(1_000_000 + it, "SP1") }).joinToString("\n", postfix = "\n").toByteArray())
      out.closeEntry()
      out.putNextEntry(ZipEntry("multimedia.txt"))
      out.write((listOf(MEDIA_HEADER) + (1..count).map { media(1_000_000 + it) }).joinToString("\n", postfix = "\n").toByteArray())
      out.closeEntry()
    }

    val first = import(zip)
    val second = import(zip)

    assertThat(first.observationsInserted).isEqualTo(count)
    assertThat(first.mediaWritten).isEqualTo(count)
    assertThat(second.observationsUpdated).isEqualTo(count)
    assertThat(count("SELECT count(*) FROM observation_media")).isEqualTo(count)
  }
}

