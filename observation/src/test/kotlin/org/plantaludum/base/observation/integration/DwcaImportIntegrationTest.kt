package org.plantaludum.base.observation.integration

import arrow.core.Either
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
import org.plantaludum.base.observation.adapter.out.persistence.addDatasetKey
import org.plantaludum.base.observation.application.port.`in`.DwcaImportCounters
import org.plantaludum.base.observation.application.port.`in`.ImportDwcaCommand
import org.plantaludum.base.observation.adapter.out.persistence.TaxonObservationsEnrichmentBatchStoreAdapter
import org.plantaludum.base.observation.application.workflows.FakeTaxonResolutionPort
import org.plantaludum.base.observation.application.port.out.ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH
import org.plantaludum.base.observation.application.workflows.ImportDwcaUseCase
import org.plantaludum.base.observation.application.port.out.ConfirmedColSubspecies
import org.plantaludum.base.observation.application.port.out.DownloadFailure
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.JdbcTransactionManager
import org.testcontainers.containers.PostgreSQLContainer
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID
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
  private val referential = FakeTaxonResolutionPort(mapOf("SP1" to "SP1", "VAR1" to "SP1", "SP2" to "SP2", "GEN1" to null, "38228" to "38228"))

  private fun useCase(batchSize: Int = 30) = ImportDwcaUseCase(DwcaZipReader(), ObservationBulkLoader(dataSource), referential, batchSize)

  @BeforeEach
  fun emptyTables() {
    jdbc.execute("TRUNCATE observation, observation_media, observation_media_permanent_denial, gbif_batch_species, species_enrichment, gbif_batch CASCADE")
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

  private val iNaturalist = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"

  private fun inatOccurrence(id: Long, taxon: String, license: String = CC_BY) =
    occurrence(id, taxon, license = license).replace("7a3679ef-5582-4aaa-81f0-8c2545cafc81", iNaturalist) + "\tPRESENT"

  private fun enrichmentZip(name: String, occurrences: List<String>, medias: List<String>): Path {
    val zip = dir.resolve(name)
    ZipOutputStream(Files.newOutputStream(zip)).use { output ->
      output.putNextEntry(ZipEntry("occurrence.txt"))
      output.write((listOf("$OCCURRENCE_HEADER\toccurrenceStatus") + occurrences).joinToString("\n", postfix = "\n").toByteArray())
      output.closeEntry()
      output.putNextEntry(ZipEntry("multimedia.txt"))
      output.write((listOf(MEDIA_HEADER) + medias).joinToString("\n", postfix = "\n").toByteArray())
      output.closeEntry()
    }
    return zip
  }

  private fun importTaxonObservationsEnrichmentBatch(
    zip: Path, species: List<String>, onFailure: ((String) -> Unit)? = null,
    dataset: String? = iNaturalist, taxa: TaxonResolutionPort = referential,
    confirm: suspend (String, String) -> Either<DownloadFailure, ConfirmedColSubspecies?> = { _, _ -> Either.Right(null) },
  ): UUID {
    val batch = UUID.randomUUID()
    val source = DwcaZipReader()
    val store = TaxonObservationsEnrichmentBatchStoreAdapter(JdbcClient.create(dataSource), JdbcTransactionManager(dataSource), 100, 1_000, 3_000_000)
    addDatasetKey(JdbcClient.create(dataSource), iNaturalist)
    jdbc.update("INSERT INTO gbif_batch (id,species_ids,filter_sha256,observation_threshold,observation_target,account_slot,state,download_key) VALUES (?,?,repeat('a',64),100,1000,'fixture','READY_TO_SAVE','k-' || ?)",
      batch, org.springframework.jdbc.support.SqlArrayValue("varchar", *species.toTypedArray()), batch.toString())
    species.forEach {
      jdbc.update("INSERT INTO species_enrichment(species_id,batch_id) VALUES (?,?)", it, batch)
      jdbc.update("INSERT INTO gbif_batch_species(batch_id,species_id,initial_observations) VALUES (?,?,0)", batch, it)
    }
    val unpacked = requireNotNull(source.unpack(zip, 3_000_000).getOrNull())
    runBlocking {
      val lease = requireNotNull(store.claimImport())
      val importer = ImportDwcaUseCase(DwcaZipReader(), ObservationBulkLoader(dataSource), taxa, 30)
      val result = importer.importTaxonObservationsEnrichmentBatch(lease, dataset, unpacked, source, confirm)
      if (onFailure == null) assertThat(result.isRight()).isTrue() else onFailure((result.leftOrNull() as? org.plantaludum.common.workflow.ServerError)?.msg.orEmpty()) }
    return batch
  }

  @Test
  fun `an occurrence whose duplicate rows disagree on the licence is not published`() {
    val zip = enrichmentZip(
      "contradiction.zip",
      listOf(inatOccurrence(601, "SP1"), inatOccurrence(601, "SP1", license = "All rights reserved"), inatOccurrence(602, "VAR1")),
      listOf(media(601, license = ""), media(602)),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1", "SP2"))
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id = 601")).isEqualTo(0L)
    assertThat(value("SELECT taxon_id || ':' || species_taxon_id FROM observation WHERE gbif_id = 602")).isEqualTo("VAR1:SP1")
  }

  @Test
  fun `a forbidden media is removed from an observation attached to another species and never returns`() {
    val dataset = iNaturalist
    jdbc.update("INSERT INTO gbif_observation_dataset(dataset_key) VALUES (?) ON CONFLICT DO NOTHING", dataset)
    jdbc.update("INSERT INTO observation(taxon_id,species_taxon_id,gbif_id,event_date,dataset_id) SELECT 'SP1','SP1',600,'2024-05-01',id FROM gbif_observation_dataset WHERE dataset_key = ?", dataset)
    jdbc.update("INSERT INTO observation_media(observation_id,type,url,license_type) SELECT id,'STILL_IMAGE','https://bs.plantnet.org/600-x.jpg','CC_BY' FROM observation WHERE gbif_id = 600")
    val zip = enrichmentZip(
      "cross.zip",
      listOf(inatOccurrence(600, "SP2"), inatOccurrence(603, "SP2").replace(iNaturalist, "7a3679ef-5582-4aaa-81f0-8c2545cafc81")),
      listOf(media(600, url = "https://bs.plantnet.org/600-x.jpg", license = "All rights reserved"), media(600, n = 2), media(603)),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1", "SP2"))
    assertThat(count("SELECT count(*) FROM observation_media m JOIN observation o ON o.id = m.observation_id WHERE o.gbif_id = 600")).isEqualTo(0L)
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = 600")).isEqualTo(1L)
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id = 603")).isEqualTo(0L)
  }

  @Test
  fun `a command line block of twelve thousand occurrences does not exhaust the lock table`() {
    val ids = (1L..12_000L)
    val zip = enrichmentZip("large.zip", ids.map { occurrence(it, "SP1") + "\tPRESENT" }, ids.map { media(it) })
    val counters = runBlocking { ImportDwcaUseCase(DwcaZipReader(), ObservationBulkLoader(dataSource), referential, 20_000).execute(ImportDwcaCommand(zip.toString())) }
      .fold({ error("import failed: ${it.message}") }, { it.counters })
    assertThat(counters.observationsInserted).isEqualTo(12_000L)
  }

  @Test
  fun `a failed second block preserves the cursor and counters and does not hold another species`() = runBlocking {
    val batch = UUID.randomUUID()
    val source = DwcaZipReader()
    val store = TaxonObservationsEnrichmentBatchStoreAdapter(JdbcClient.create(dataSource), JdbcTransactionManager(dataSource), 100, 1_000, 3_000_000)
    val dataset = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"
    val zip = dir.resolve("quiz.zip")
    val occurrences = (1L..503L).map { id ->
      occurrence(id, if (id >= 502L) "SP2" else "VAR1")
        .replace("7a3679ef-5582-4aaa-81f0-8c2545cafc81", dataset) + "\tPRESENT"
    }
    ZipOutputStream(Files.newOutputStream(zip)).use { output ->
      output.putNextEntry(ZipEntry("occurrence.txt"))
      output.write((listOf("$OCCURRENCE_HEADER\toccurrenceStatus") + occurrences + occurrences.first()).joinToString("\n").toByteArray())
      output.closeEntry()
      output.putNextEntry(ZipEntry("multimedia.txt"))
      val mediaRows = (2L..502L).map { media(it) } + listOf(
        media(1, license = CC_BY, creator = ""), media(1, n = 2, license = CC_BY),
        media(503, license = "All rights reserved"),
      )
      output.write((listOf(MEDIA_HEADER) + mediaRows).joinToString("\n").toByteArray())
      output.closeEntry()
    }
    val unpacked = requireNotNull(source.unpack(zip, 3_000_000).getOrNull())
    jdbc.update("INSERT INTO gbif_observation_dataset(dataset_key) VALUES (?) ON CONFLICT DO NOTHING", dataset)
    jdbc.update(
      """
      INSERT INTO observation(taxon_id,species_taxon_id,gbif_id,event_date,dataset_id)
      SELECT 'VAR1','SP1',1,'2024-05-01',id FROM gbif_observation_dataset WHERE dataset_key = ?
      """.trimIndent(),
      dataset,
    )
    val pinned = count("SELECT id FROM observation WHERE gbif_id = 1")
    jdbc.update(
      """
      INSERT INTO observation_media(observation_id,type,url,license_type,license_rights_holder)
      VALUES (?,'STILL_IMAGE','https://bs.plantnet.org/1-1.jpg','CC_BY','Known credit'),
             (?,'STILL_IMAGE','https://bs.plantnet.org/1-2.jpg','ALL_RIGHTS_RESERVED',null)
      """.trimIndent(),
      pinned, pinned,
    )
    jdbc.update("INSERT INTO gbif_batch (id,species_ids,filter_sha256,observation_threshold,observation_target,account_slot,state,download_key) VALUES (?,ARRAY['SP1','SP2'],repeat('a',64),100,1000,'fixture','READY_TO_SAVE','resume-fixture')", batch)
    jdbc.update("INSERT INTO species_enrichment(species_id,batch_id) VALUES ('SP1',?),('SP2',?)", batch, batch)
    jdbc.update("INSERT INTO gbif_batch_species(batch_id,species_id,initial_observations) VALUES (?,'SP1',0),(?,'SP2',0)", batch, batch)
    jdbc.execute(
      """
      CREATE FUNCTION quiz_second_block_failure() RETURNS trigger LANGUAGE plpgsql
      AS ${'$'}${'$'} BEGIN IF NEW.gbif_id = 501 THEN RAISE EXCEPTION 'fixture block failure'; END IF; RETURN NEW; END; ${'$'}${'$'}
      """.trimIndent(),
    )
    jdbc.execute("CREATE TRIGGER quiz_second_block_failure BEFORE INSERT ON observation FOR EACH ROW EXECUTE FUNCTION quiz_second_block_failure()")
    val first = requireNotNull(store.claimImport())
    try {
      assertThat(useCase().importTaxonObservationsEnrichmentBatch(first, dataset, unpacked, source).isRight()).isTrue()
    } finally {
      jdbc.execute("DROP TRIGGER quiz_second_block_failure ON observation")
      jdbc.execute("DROP FUNCTION quiz_second_block_failure()")
    }
    val checkpoint = "SELECT last_gbif_id || ':' || importable_count || ':' || added_count || ':' || written_media FROM gbif_batch_species WHERE batch_id = ? AND species_id='SP1'"
    assertThat(value(checkpoint, batch)).isEqualTo("500:500:499:500")
    assertThat(value("SELECT outcome FROM gbif_batch_species WHERE batch_id = ? AND species_id='SP2'", batch)).isEqualTo("PARTIAL")
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id = 501")).isEqualTo(0L)
    assertThat(value("SELECT license_rights_holder FROM observation_media WHERE observation_id = ?", pinned)).isEqualTo("Known credit")
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = 1")).isEqualTo(1L)
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = 503")).isEqualTo(1L)
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id = 503")).isEqualTo(0L)
    jdbc.update("UPDATE gbif_batch_species SET import_next_attempt_at = clock_timestamp() WHERE batch_id = ? AND species_id = 'SP1'", batch)
    jdbc.update("UPDATE gbif_batch SET next_action_at = clock_timestamp() WHERE id = ?", batch)
    val resumed = requireNotNull(store.claimImport())
    assertThat(first.token == resumed.token).isEqualTo(false)
    assertThat(useCase().importTaxonObservationsEnrichmentBatch(resumed, dataset, unpacked, source).isRight()).isTrue()
    assertThat(value(checkpoint, batch)).isEqualTo("501:501:500:501")
    assertThat(count("SELECT id FROM observation WHERE gbif_id = 1")).isEqualTo(pinned)
    assertThat(value("SELECT state FROM gbif_batch WHERE id = ?", batch)).isEqualTo("DONE")
  }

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

  private fun enrichmentZipBytes(name: String, occurrences: List<ByteArray>, medias: List<ByteArray>): Path {
    val zip = dir.resolve(name)
    ZipOutputStream(Files.newOutputStream(zip)).use { output ->
      output.putNextEntry(ZipEntry("occurrence.txt"))
      output.write("$OCCURRENCE_HEADER\toccurrenceStatus\n".toByteArray())
      occurrences.forEach { output.write(it); output.write(10) }
      output.closeEntry()
      output.putNextEntry(ZipEntry("multimedia.txt"))
      output.write("$MEDIA_HEADER\n".toByteArray())
      medias.forEach { output.write(it); output.write(10) }
      output.closeEntry()
    }
    return zip
  }

  /** A lone continuation byte is not UTF-8; the rest of the line stays readable ASCII. */
  private fun corrupt(line: String) = line.replace("Susan Brown", "Susan ~").toByteArray()
    .map { if (it == '~'.code.toByte()) 0x80.toByte() else it }.toByteArray()

  private fun corruptOccurrence(line: String) = line.replace("Alex", "Al~").toByteArray()
    .map { if (it == '~'.code.toByte()) 0x80.toByte() else it }.toByteArray()

  @Test
  fun `an unreadable media line is counted, deletes no stored photo and does not publish its own address`() {
    jdbc.update("INSERT INTO gbif_observation_dataset(dataset_key) VALUES (?) ON CONFLICT DO NOTHING", iNaturalist)
    jdbc.update("INSERT INTO observation(taxon_id,species_taxon_id,gbif_id,event_date,dataset_id) SELECT 'SP1','SP1',700,'2024-05-01',id FROM gbif_observation_dataset WHERE dataset_key = ?", iNaturalist)
    jdbc.update("INSERT INTO observation_media(observation_id,type,url,license_type) SELECT id,'STILL_IMAGE',u,'CC_BY' FROM observation, (VALUES ('https://bs.plantnet.org/700-1.jpg'),('https://bs.plantnet.org/700-2.jpg')) v(u) WHERE gbif_id = 700")
    val zip = enrichmentZipBytes(
      "bad-media.zip",
      listOf(inatOccurrence(700, "SP1").toByteArray()),
      listOf(corrupt(media(700, n = 1)), media(700, n = 3, creator = "Zoé").toByteArray()),
    )
    val batch = importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(jdbc.queryForList("SELECT m.url FROM observation_media m JOIN observation o ON o.id = m.observation_id WHERE o.gbif_id = 700 ORDER BY m.url", String::class.java))
      .isEqualTo(listOf("https://bs.plantnet.org/700-1.jpg", "https://bs.plantnet.org/700-2.jpg", "https://bs.plantnet.org/700-3.jpg"))
    assertThat(value("SELECT license_rights_holder FROM observation_media WHERE url = 'https://bs.plantnet.org/700-3.jpg'")).isEqualTo("Zoé")
    assertThat(count("SELECT unattributed_count FROM gbif_batch WHERE id = ?", batch)).isEqualTo(1L)
  }

  @Test
  fun `an unreadable occurrence line is counted and leaves the stored observation untouched`() {
    jdbc.update("INSERT INTO gbif_observation_dataset(dataset_key) VALUES (?) ON CONFLICT DO NOTHING", iNaturalist)
    jdbc.update("INSERT INTO observation(taxon_id,species_taxon_id,gbif_id,event_date,dataset_id) SELECT 'SP1','SP1',701,'2020-01-01',id FROM gbif_observation_dataset WHERE dataset_key = ?", iNaturalist)
    jdbc.update("INSERT INTO observation_media(observation_id,type,url,license_type) SELECT id,'STILL_IMAGE','https://bs.plantnet.org/701-1.jpg','CC_BY' FROM observation WHERE gbif_id = 701")
    val zip = enrichmentZipBytes(
      "bad-occurrence.zip",
      listOf(corruptOccurrence(inatOccurrence(701, "SP1")), inatOccurrence(702, "SP1").toByteArray()),
      listOf(media(701).toByteArray(), media(702).toByteArray()),
    )
    val batch = importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(value("SELECT event_date FROM observation WHERE gbif_id = 701")).isEqualTo("2020-01-01")
    assertThat(count("SELECT count(*) FROM observation_media m JOIN observation o ON o.id = m.observation_id WHERE o.gbif_id = 701")).isEqualTo(1L)
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id = 702")).isEqualTo(1L)
    assertThat(count("SELECT unattributed_count FROM gbif_batch WHERE id = ?", batch)).isEqualTo(1L)
  }

  @Test
  fun `a forbidden media on an unreadable line is still denied`() {
    val zip = enrichmentZipBytes(
      "bad-forbidden.zip",
      listOf(inatOccurrence(703, "SP1").toByteArray()),
      listOf(corrupt(media(703, n = 1, license = "All rights reserved")), media(703, n = 2).toByteArray()),
    )
    val batch = importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = 703")).isEqualTo(1L)
    assertThat(count("SELECT unattributed_count FROM gbif_batch WHERE id = ?", batch)).isEqualTo(1L)
  }

  @Test
  fun `an enrichment archive keeps a variety under its species and skips an invalid date or a non web media`() {
    val zip = enrichmentZip(
      "filters.zip",
      listOf(
        inatOccurrence(801, "VAR1"),
        inatOccurrence(802, "SP1").replace("2024-05-01T10:20:00", "not-a-date"),
        inatOccurrence(803, "SP1"),
      ),
      listOf(media(801), media(802), media(803, url = "ftp://example.org/803.jpg")),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(value("SELECT taxon_id || ':' || species_taxon_id FROM observation WHERE gbif_id = 801")).isEqualTo("VAR1:SP1")
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id IN (802, 803)")).isEqualTo(0L)
  }

  @Test
  fun `an enrichment archive made with the GBIF backbone is reported as a taxonomy mismatch`() {
    val zip = enrichmentZip("backbone.zip", listOf(inatOccurrence(901, "3152705")), listOf(media(901)))
    var message: String? = null
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"), onFailure = { message = it })
    assertThat(message).isEqualTo(ENRICHMENT_ARCHIVE_TAXONOMY_MISMATCH)
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id = 901")).isEqualTo(0L)
  }

  private fun storedPhotos(gbifId: Long, vararg urls: String) {
    jdbc.update("INSERT INTO gbif_observation_dataset(dataset_key) VALUES (?) ON CONFLICT DO NOTHING", iNaturalist)
    jdbc.update("INSERT INTO observation(taxon_id,species_taxon_id,gbif_id,event_date,dataset_id) SELECT 'SP1','SP1',?,'2024-05-01',id FROM gbif_observation_dataset WHERE dataset_key = ?", gbifId, iNaturalist)
    urls.forEach { jdbc.update("INSERT INTO observation_media(observation_id,type,url,license_type) SELECT id,'STILL_IMAGE',?,'CC_BY' FROM observation WHERE gbif_id = ?", it, gbifId) }
  }

  private fun photoUrls(gbifId: Long) = jdbc.queryForList(
    "SELECT m.url FROM observation_media m JOIN observation o ON o.id = m.observation_id WHERE o.gbif_id = ? ORDER BY m.url",
    String::class.java, gbifId,
  )

  @Test
  fun `a truncated media line never removes the photo whose address it cut`() {
    storedPhotos(704, "https://bs.plantnet.org/704-1.jpg", "https://bs.plantnet.org/704-2.jpg")
    val zip = enrichmentZipBytes(
      "truncated.zip",
      listOf(inatOccurrence(704, "SP1").toByteArray()),
      listOf("704\tStillImage\timage/jpeg\thttps://bs.plantnet.org/70".toByteArray(), media(704, n = 2).toByteArray()),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(photoUrls(704)).isEqualTo(listOf("https://bs.plantnet.org/704-1.jpg", "https://bs.plantnet.org/704-2.jpg"))
  }

  @Test
  fun `a prohibition is recorded even when the occurrence line itself is unreadable`() {
    storedPhotos(705, "https://bs.plantnet.org/705-1.jpg")
    val zip = enrichmentZipBytes(
      "bad-occurrence-forbidden.zip",
      listOf(corruptOccurrence(inatOccurrence(705, "SP1")), inatOccurrence(706, "SP1").toByteArray()),
      listOf(media(705, license = "All rights reserved").toByteArray(), media(706).toByteArray()),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = 705")).isEqualTo(1L)
    assertThat(photoUrls(705)).isEqualTo(emptyList())
  }

  @Test
  fun `a quiz species whose Catalogue of Life id is all digits is imported`() {
    val zip = enrichmentZip("numeric.zip", listOf(inatOccurrence(902, "38228")), listOf(media(902)))
    importTaxonObservationsEnrichmentBatch(zip, listOf("38228"))
    assertThat(value("SELECT species_taxon_id FROM observation WHERE gbif_id = 902")).isEqualTo("38228")
  }

  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  fun `a load abandoned while rejected lines are being copied still returns`() {
    val result = runBlocking {
      ObservationBulkLoader(dataSource).load<Unit> { session ->
        repeat(10_000) { session.rejectMedia(it.toLong(), "https://bs.plantnet.org/$it.jpg") }
        arrow.core.Either.Left(org.plantaludum.common.workflow.ServerError("abandoned"))
      }
    }
    assertThat(result.isLeft()).isTrue()
  }

  @Test
  fun `a prohibition on an occurrence left out of the import is recorded and removes the stored photo`() {
    storedPhotos(802, "https://bs.plantnet.org/802-1.jpg")
    val zip = enrichmentZip(
      "undated-forbidden.zip",
      listOf(inatOccurrence(802, "SP1").replace("2024-05-01T10:20:00", ""), inatOccurrence(803, "SP1")),
      listOf(media(802, license = "All rights reserved"), media(803)),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = 802")).isEqualTo(1L)
    assertThat(photoUrls(802)).isEqualTo(emptyList())
  }

  @Test
  fun `a kept photo of a damaged occurrence still receives the credit of its readable line`() {
    storedPhotos(804, "https://bs.plantnet.org/804-1.jpg")
    val zip = enrichmentZipBytes(
      "kept-credit.zip",
      listOf(inatOccurrence(804, "SP1").toByteArray()),
      listOf(media(804, n = 1, rightsHolder = "Muséum").toByteArray(), corrupt(media(804, n = 2))),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(value("SELECT license_rights_holder FROM observation_media WHERE url = 'https://bs.plantnet.org/804-1.jpg'")).isEqualTo("Muséum")
    assertThat(value("SELECT license_type FROM observation_media WHERE url = 'https://bs.plantnet.org/804-1.jpg'")).isEqualTo("CC_BY_SA")
  }

  @Test
  fun `a media without its own licence inherits the prohibition of its occurrence`() {
    storedPhotos(805, "https://bs.plantnet.org/805-1.jpg")
    val zip = enrichmentZip(
      "inherited-forbidden.zip",
      listOf(inatOccurrence(805, "SP1", license = "All rights reserved"), inatOccurrence(806, "SP1")),
      listOf(media(805, license = ""), media(806)),
    )
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = 805")).isEqualTo(1L)
    assertThat(photoUrls(805)).isEqualTo(emptyList())
  }

  @Test
  fun `a species awaiting its diagnosis does not restart the import of a species in backoff`() {
    jdbc.execute(
      """
      CREATE FUNCTION quiz_write_failure() RETURNS trigger LANGUAGE plpgsql
      AS ${'$'}${'$'} BEGIN IF NEW.gbif_id = 807 THEN RAISE EXCEPTION 'fixture'; END IF; RETURN NEW; END; ${'$'}${'$'}
      """.trimIndent(),
    )
    jdbc.execute("CREATE TRIGGER quiz_write_failure BEFORE INSERT ON observation FOR EACH ROW EXECUTE FUNCTION quiz_write_failure()")
    val batch = try {
      importTaxonObservationsEnrichmentBatch(enrichmentZip("backoff.zip", listOf(inatOccurrence(807, "SP1")), listOf(media(807))), listOf("SP1", "SP2"))
    } finally {
      jdbc.execute("DROP TRIGGER quiz_write_failure ON observation")
      jdbc.execute("DROP FUNCTION quiz_write_failure()")
    }
    assertThat(value("SELECT state FROM gbif_batch WHERE id = ?", batch)).isEqualTo("IMPORTING")
    assertThat(count("SELECT count(*) FROM gbif_batch WHERE id = ? AND next_action_at > clock_timestamp() + interval '30 seconds'", batch)).isEqualTo(1L)
  }

  @Test
  fun `both archive imports reject ND without persisting a permanent denial`() {
    listOf(false, true).forEach { quiz ->
      val id = if (quiz) 930L else 931L
      val occurrence = if (quiz) inatOccurrence(id, "SP1") else occurrence(id, "SP1") + "\tPRESENT"
      val zip = enrichmentZip(
        "licenses-$quiz.zip",
        listOf(occurrence),
        listOf(media(id, n = 1, license = "CC BY-ND 4.0"), media(id, n = 2, license = "CC BY-NC-SA 4.0")),
      )
      if (quiz) importTaxonObservationsEnrichmentBatch(zip, listOf("SP1")) else import(zip)
      val reusable = "SELECT m.url FROM observation_media m JOIN observation o ON o.id = m.observation_id " +
        "WHERE o.gbif_id = ? AND m.license_type NOT IN ('NO_DERIVATIVES','ALL_RIGHTS_RESERVED')"
      assertThat(jdbc.queryForList(reusable, String::class.java, id)).isEqualTo(listOf("https://bs.plantnet.org/$id-2.jpg"))
      assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = ?", id)).isEqualTo(0L)
      val later = enrichmentZip("no-licence-$quiz.zip", listOf(occurrence), listOf(media(id, n = 1, license = "")))
      if (quiz) {
        jdbc.execute("TRUNCATE gbif_batch_species, species_enrichment, gbif_batch CASCADE")
        importTaxonObservationsEnrichmentBatch(later, listOf("SP1"))
      } else {
        import(later)
      }
      assertThat(jdbc.queryForList(reusable, String::class.java, id)).isEqualTo(listOf("https://bs.plantnet.org/$id-2.jpg"))
    }
  }

  @Test
  fun `a new ND declaration hides the cached photo even if the occurrence has no other photo`() {
    listOf(false, true).forEach { quiz ->
      val id = if (quiz) 932L else 933L
      val url = "https://bs.plantnet.org/$id-1.jpg"
      storedPhotos(id, url)
      val previousId = count("SELECT id FROM observation WHERE gbif_id = ?", id)
      val row = inatOccurrence(id, "SP1")
      val zip = enrichmentZip("recheck-$quiz.zip", listOf(row), listOf(media(id, license = "CC BY-NC-ND 4.0")))
      if (quiz) importTaxonObservationsEnrichmentBatch(zip, listOf("SP1")) else import(zip)
      assertThat(value("SELECT license_type FROM observation_media WHERE url = ?", url)).isEqualTo("NO_DERIVATIVES")
      assertThat(count("SELECT id FROM observation WHERE gbif_id = ?", id)).isEqualTo(previousId)
      assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = ?", id)).isEqualTo(0L)
      val omitted = enrichmentZip("omitted-$quiz.zip", listOf(row), listOf(media(id, license = ""), media(id, n = 2)))
      if (quiz) {
        jdbc.execute("TRUNCATE gbif_batch_species, species_enrichment, gbif_batch CASCADE")
        importTaxonObservationsEnrichmentBatch(omitted, listOf("SP1"))
      } else {
        import(omitted)
      }
      assertThat(value("SELECT license_type FROM observation_media WHERE url = ?", url)).isEqualTo("NO_DERIVATIVES")
    }
  }

  @Test
  fun `a damaged ND duplicate with a missing credit does not make the restriction permanent`() {
    val id = 934L
    val readableNd = media(id, license = "CC BY-ND 4.0", rightsHolder = "Credit")
    val archive = enrichmentZip(
      "damaged-nd-credit.zip",
      listOf(inatOccurrence(id, "SP1")),
      listOf(readableNd, readableNd.substringBeforeLast('\t'), media(id, n = 2)),
    )
    val batch = importTaxonObservationsEnrichmentBatch(archive, listOf("SP1"))
    assertThat(count("SELECT unattributed_count FROM gbif_batch WHERE id = ?", batch)).isEqualTo(1L)
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial WHERE gbif_id = ?", id)).isEqualTo(0L)
  }

  @Test
  fun `a photo with neither licence nor author is left out without a denial and its lone observation is not added`() {
    val zip = enrichmentZip(
      "anonymous.zip",
      listOf(940L, 941L, 942L, 943L, 944L).map { inatOccurrence(it, "SP1") },
      listOf(
        media(940, license = "", creator = ""),
        media(941, license = "", creator = "Ann"),
        media(942, license = "CC BY 4.0", creator = ""),
        media(943, license = "", creator = "  "),
        media(943, n = 2),
        media(944, license = "", creator = "  ", rightsHolder = " "),
      ),
    )
    val batch = importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id IN (940, 944)")).isEqualTo(0L)
    assertThat(photoUrls(941)).isEqualTo(listOf("https://bs.plantnet.org/941-1.jpg"))
    assertThat(value("SELECT m.license_type FROM observation_media m JOIN observation o ON o.id = m.observation_id WHERE o.gbif_id = 941")).isEqualTo("CC_BY")
    assertThat(photoUrls(942)).isEqualTo(listOf("https://bs.plantnet.org/942-1.jpg"))
    assertThat(photoUrls(943)).isEqualTo(listOf("https://bs.plantnet.org/943-2.jpg"))
    assertThat(count("SELECT count(*) FROM observation_media_permanent_denial")).isEqualTo(0L)
    assertThat(diagnostics(batch, "SP1", "rejection_counts->'NO_REUSABLE_MEDIA'")).isEqualTo("2")
  }

  @Test
  fun `a detected occurrence in a GBIF download is imported`() {
    val id = 935L
    val zip = enrichmentZip("detected.zip", listOf(inatOccurrence(id, "SP1").substringBeforeLast('\t') + "\tDETECTED"), listOf(media(id)))
    importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"))
    assertThat(photoUrls(id)).isEqualTo(listOf("https://bs.plantnet.org/$id-1.jpg"))
  }

  @Test
  fun `repeated imports of a known dataset consume no dataset identifier`() {
    fun consumed() = count("SELECT pg_sequence_last_value(pg_get_serial_sequence('gbif_observation_dataset','id')::regclass)")
    import(archive())
    importTaxonObservationsEnrichmentBatch(enrichmentZip("first.zip", listOf(inatOccurrence(903, "SP1")), listOf(media(903))), listOf("SP1"))
    val before = consumed()
    import(archive())
    jdbc.execute("TRUNCATE gbif_batch_species, species_enrichment, gbif_batch CASCADE")
    importTaxonObservationsEnrichmentBatch(enrichmentZip("second.zip", listOf(inatOccurrence(904, "SP1")), listOf(media(904))), listOf("SP1"))
    assertThat(consumed()).isEqualTo(before)
  }

  private val otherDataset = "11111111-aaaa-bbbb-cccc-000000000001"

  private fun richZip(name: String, rows: List<List<String>>, medias: List<String>): Path {
    val zip = dir.resolve(name)
    ZipOutputStream(Files.newOutputStream(zip)).use { output ->
      output.putNextEntry(ZipEntry("occurrence.txt"))
      val header = "$OCCURRENCE_HEADER\toccurrenceStatus\tbasisOfRecord\tspeciesKey\ttaxonRank"
      output.write((listOf(header) + rows.map { it.joinToString("\t") }).joinToString("\n", postfix = "\n").toByteArray())
      output.closeEntry()
      output.putNextEntry(ZipEntry("multimedia.txt"))
      output.write((listOf(MEDIA_HEADER) + medias).joinToString("\n", postfix = "\n").toByteArray())
      output.closeEntry()
    }
    return zip
  }

  private fun rich(
    id: Long, taxon: String, status: String = "PRESENT", basis: String = "HUMAN_OBSERVATION", species: String = "",
    rank: String = "", dataset: String = iNaturalist,
  ) = listOf(occurrence(id, taxon, taxon).replace("7a3679ef-5582-4aaa-81f0-8c2545cafc81", dataset), status, basis, species, rank)

  private fun diagnostics(batch: UUID, species: String, column: String) =
    jdbc.queryForObject("SELECT $column::text FROM gbif_batch_species WHERE batch_id = ? AND species_id = ?", String::class.java, batch, species)

  @Test
  fun `every dataset of human observations is imported and each rejection and raw status is counted`() {
    val zip = richZip(
      "datasets.zip",
      listOf(
        rich(951, "SP1", status = "DETECTED"),
        rich(952, "SP1", dataset = otherDataset),
        rich(953, "SP1", basis = "PRESERVED_SPECIMEN"),
        rich(954, "SP1", status = "ABSENT"),
      ),
      (951L..954L).map { media(it) },
    )
    val batch = importTaxonObservationsEnrichmentBatch(zip, listOf("SP1"), dataset = null)
    assertThat(photoUrls(951)).isEqualTo(listOf("https://bs.plantnet.org/951-1.jpg"))
    assertThat(photoUrls(952)).isEqualTo(listOf("https://bs.plantnet.org/952-1.jpg"))
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id IN (953, 954)")).isEqualTo(0L)
    assertThat(count("SELECT count(DISTINCT dataset_id) FROM observation WHERE gbif_id IN (951, 952)")).isEqualTo(2L)
    assertThat(diagnostics(batch, "SP1", "rejection_counts->'BASIS_OF_RECORD'")).isEqualTo("1")
    assertThat(diagnostics(batch, "SP1", "rejection_counts->'OCCURRENCE_STATUS'")).isEqualTo("1")
    assertThat(diagnostics(batch, "SP1", "raw_status_counts")).isEqualTo("{\"ABSENT\": 1, \"PRESENT\": 2, \"DETECTED\": 1}")
  }

  private class GrowingReferential(known: Map<String, String?>) : TaxonResolutionPort {
    val species = known.toMutableMap()
    val created = mutableListOf<ConfirmedColSubspecies>()
    override suspend fun speciesOf(taxonIds: Collection<String>): Either<WorkflowError, Map<String, String?>> =
      Either.Right(species.filterKeys { it in taxonIds })
    override suspend fun ensureSubspecies(taxon: ConfirmedColSubspecies): Either<WorkflowError, Boolean> {
      created += taxon
      species[taxon.key] = taxon.speciesKey
      return Either.Right(true)
    }
  }

  @Test
  fun `a subspecies missing locally is created once from GBIF confirmation and attached to its species`() {
    val referential = GrowingReferential(mapOf("SP1" to "SP1", "SP2" to "SP2", "VAR1" to "SP1"))
    val zip = richZip(
      "subspecies.zip",
      listOf(
        rich(961, "SUB1", species = "SP1", rank = "SUBSPECIES"),
        rich(962, "SUB1", species = "SP1", rank = "SUBSPECIES"),
        rich(963, "SUB2", species = "SP1", rank = "SUBSPECIES"),
        rich(964, "VAR1", species = "SP2", rank = "VARIETY"),
      ),
      (961L..964L).map { media(it) },
    )
    val batch = importTaxonObservationsEnrichmentBatch(zip, listOf("SP1", "SP2"), dataset = null, taxa = referential) { key, species ->
      Either.Right(if (key == "SUB1") ConfirmedColSubspecies(key, species, "Genus species subsp. one", "Auth.") else null)
    }
    assertThat(referential.created.map { it.key }).isEqualTo(listOf("SUB1"))
    assertThat(value("SELECT taxon_id || ':' || species_taxon_id FROM observation WHERE gbif_id = 961")).isEqualTo("SUB1:SP1")
    assertThat(value("SELECT taxon_id || ':' || species_taxon_id FROM observation WHERE gbif_id = 962")).isEqualTo("SUB1:SP1")
    assertThat(count("SELECT count(*) FROM observation WHERE gbif_id IN (963, 964)")).isEqualTo(0L)
    assertThat(diagnostics(batch, "SP1", "rejection_counts->'TAXON_NOT_CONFIRMED'")).isEqualTo("1")
    assertThat(diagnostics(batch, "SP2", "rejection_counts->'TAXON_CONFLICT'")).isEqualTo("1")
  }
}
