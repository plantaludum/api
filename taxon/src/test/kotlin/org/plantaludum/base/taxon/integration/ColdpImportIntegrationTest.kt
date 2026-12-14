package org.plantaludum.base.taxon.integration

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsAll
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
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
import org.plantaludum.base.taxon.adapter.out.coldp.ColdpFileReader
import org.plantaludum.base.taxon.adapter.out.persistence.TaxonBulkLoader
import org.plantaludum.base.taxon.application.port.`in`.ColdpImportCounters
import org.plantaludum.base.taxon.application.port.`in`.ImportColdpCommand
import org.plantaludum.base.taxon.application.workflows.ImportColdpUseCase
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager

/**
 * The ColDP import end to end, on a generated mini archive (about 160 usages and 20 names) and a
 * real PostgreSQL 17: file reader, staging by COPY, merge SQL, deferred indexes. No test reads the
 * real archive under `inputs/`.
 *
 * It lives outside the hexagonal packages because it wires a workflow to two adapters, which the
 * architecture rules forbid inside the module packages.
 */
class ColdpImportIntegrationTest {

  companion object {
    private val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine").apply { start() }

    init {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Liquibase("db/changelog/taxon/db.changelog-taxon.yaml", ClassLoaderResourceAccessor(), database).update(Contexts())
      }
    }

    private const val SPECIES_COUNT = 150
  }

  @TempDir
  lateinit var archive: Path

  private val dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
  private val jdbc = JdbcTemplate(dataSource)
  private val useCase = ImportColdpUseCase(ColdpFileReader(), TaxonBulkLoader(dataSource))

  @BeforeEach
  fun generateArchiveAndEmptyTables() {
    jdbc.execute("TRUNCATE taxon CASCADE")
    val usages = buildList {
      add(usage("P", "CS5HF", "accepted", "kingdom", "Plantae", "", kingdom = ""))
      add(usage("F1", "P", "accepted", "family", "Papaveraceae", "Juss."))
      add(usage("G1", "F1", "accepted", "genus", "Papaver", "L.", family = "Papaveraceae"))
      add(usage("4QHKG", "G1", "accepted", "species", "Papaver rhoeas", "L.", family = "Papaveraceae", genus = "Papaver"))
      (1..SPECIES_COUNT).forEach { n ->
        add(usage("S%03d".format(n), "G1", "accepted", "species", "Papaver sp%03d".format(n), "Auct.", family = "Papaveraceae", genus = "Papaver"))
      }
      add(usage("V1", "S001", "accepted", "variety", "Papaver sp001 var. alba", "", family = "Papaveraceae", genus = "Papaver"))
      add(usage("PROV1", "G1", "provisionally accepted", "species", "Papaver dubious", "", family = "Papaveraceae", genus = "Papaver"))
      add(usage("VP1", "PROV1", "accepted", "variety", "Papaver dubious var. x", "", family = "Papaveraceae", genus = "Papaver"))
      add(usage("U1", "G1", "accepted", "Unranked", "Papaver unranked group", ""))
      add(usage("SYN1", "S001", "synonym", "species", "Papaver oldname", ""))
      add(usage("bad_id", "G1", "accepted", "species", "Papaver badid", ""))
      add(usage("S002", "G1", "accepted", "species", "Papaver duplicate", ""))
      add("SHORT\taccepted")
    }
    Files.writeString(
      archive.resolve("NameUsage.tsv"),
      (listOf("col:ID\tcol:parentID\tcol:status\tcol:rank\tcol:scientificName\tcol:authorship\tcol:kingdom\tcol:family\tcol:genus") + usages)
        .joinToString("\n", postfix = "\n"),
    )
    val names = listOf(
      name("4QHKG", "30", "grand coquelicot", "fra"),
      name("4QHKG", "10", "coquelicot des champs", "fra"),
      name("4QHKG", "40", "Coquelicot", "fra"),
      name("4QHKG", "40", "Coquelicot", "fra"),
      name("4QHKG", "1", "corn poppy", "eng"),
      name("4QHKG", "2", "poppy", ""),
      name("S003", "20", "trèfle blanc", "fra"),
      name("S003", "5", "trefle rampant", "fra"),
      name("S003", "30", "trèfle", "fra"),
      name("S004", "", "Nom sans source", "fra"),
      name("SYN1", "1", "ancien nom", "fra"),
      name("4QHKG", "1", "", "fra"),
    )
    Files.writeString(
      archive.resolve("VernacularName.tsv"),
      (listOf("col:taxonID\tcol:sourceID\tcol:name\tcol:language") + names).joinToString("\n", postfix = "\n"),
    )
  }

  private fun usage(
    id: String, parent: String, status: String, rank: String, name: String, authorship: String,
    kingdom: String = "Plantae", family: String = "", genus: String = "",
  ) = listOf(id, parent, status, rank, name, authorship, kingdom, family, genus).joinToString("\t")

  private fun name(taxon: String, source: String, name: String, language: String) = listOf(taxon, source, name, language).joinToString("\t")

  private fun import(limit: Int? = null, dryRun: Boolean = false, root: String? = null): ColdpImportCounters = runBlocking {
    useCase.execute(ImportColdpCommand(archive.toString(), rootTaxonId = root, limit = limit, dryRun = dryRun))
  }.fold({ error("import failed: ${it.message}") }, { it.counters })

  private fun taxonCount() = jdbc.queryForObject("SELECT count(*) FROM taxon", Long::class.java)!!
  private fun column(id: String, column: String): String? =
    jdbc.queryForList("SELECT $column FROM taxon WHERE id = ?", String::class.java, id).singleOrNull()
  private fun preferred(taxon: String, language: String): String? =
    jdbc.queryForList("SELECT name FROM taxon_vernacular_name WHERE taxon_id = ? AND language = ? AND preferred", String::class.java, taxon, language).singleOrNull()

  // P, F1, G1, 4QHKG, the species, V1, VP1 and U1; S002 is counted once.
  private val acceptedCount = 4L + SPECIES_COUNT + 3

  @Test
  fun `imports the accepted usages of every rank and counts what it skips`() {
    val counters = import()

    assertThat(counters.usagesRetained).isEqualTo(acceptedCount)
    assertThat(counters.taxaInserted).isEqualTo(acceptedCount)
    assertThat(taxonCount()).isEqualTo(acceptedCount)
    assertThat(counters.usagesSkipped).isEqualTo(
      mapOf("not accepted" to 2L, "invalid id" to 1L, "malformed line" to 1L, "duplicate id" to 1L),
    )
    assertThat(column("U1", "rank")).isEqualTo("unranked")
    assertThat(column("4QHKG", "scientific_name_full")).isEqualTo("Papaver rhoeas L.")
    assertThat(column("4QHKG", "scientific_name_canonical")).isEqualTo("Papaver rhoeas")
    assertThat(column("PROV1", "id")).isNull()
  }

  @Test
  fun `the parent is the closest accepted ancestor, and the root has none`() {
    import()

    assertThat(column("4QHKG", "parent_id")).isEqualTo("G1")
    assertThat(column("V1", "parent_id")).isEqualTo("S001")
    assertThat(column("VP1", "parent_id")).isEqualTo("G1")
    assertThat(column("P", "parent_id")).isNull()
  }

  @Test
  fun `a taxon of one of the six ranks carries its own name in its column`() {
    import()

    assertThat(column("G1", "genus")).isEqualTo("Papaver")
    assertThat(column("G1", "family")).isEqualTo("Papaveraceae")
    assertThat(column("F1", "family")).isEqualTo("Papaveraceae")
    assertThat(column("P", "kingdom")).isEqualTo("Plantae")
    assertThat(column("4QHKG", "genus")).isEqualTo("Papaver")
  }

  @Test
  fun `keeps every language, picks one preferred name per language by content, and dedupes`() {
    val counters = import()

    assertThat(preferred("4QHKG", "fra")).isEqualTo("Coquelicot")
    assertThat(preferred("4QHKG", "eng")).isEqualTo("corn poppy")
    assertThat(preferred("4QHKG", "und")).isEqualTo("poppy")
    assertThat(preferred("S003", "fra")).isEqualTo("trèfle")
    assertThat(preferred("S004", "fra")).isEqualTo("Nom sans source")
    assertThat(jdbc.queryForObject("SELECT count(*) FROM taxon_vernacular_name WHERE taxon_id = '4QHKG' AND language = 'fra'", Long::class.java))
      .isEqualTo(3L)
    assertThat(counters.vernacularSkipped).isEqualTo(mapOf("blank name" to 1L, "taxon not imported" to 1L, "duplicate name" to 1L))
    assertThat(counters.vernacularNamesWritten).isEqualTo(9L)
  }

  @Test
  fun `a second run changes nothing and keeps the indexes`() {
    import()
    val second = import()

    assertThat(second.taxaInserted).isEqualTo(0L)
    assertThat(second.taxaUpdated).isEqualTo(0L)
    assertThat(second.taxaUnchanged).isEqualTo(acceptedCount)
    assertThat(taxonCount()).isEqualTo(acceptedCount)
    assertThat(jdbc.queryForObject("SELECT count(*) FROM taxon_vernacular_name", Long::class.java)).isEqualTo(9L)
    val indexes = jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE tablename IN ('taxon', 'taxon_vernacular_name')", String::class.java)
    assertThat(indexes).containsAll(
      "idx_taxon_search_name", "idx_taxon_parent_id", "idx_taxon_rank_canonical",
      "uq_taxon_vernacular_name_preferred", "idx_taxon_vernacular_name_search_name",
      "idx_taxon_search_vector", "idx_taxon_vernacular_name_search_vector",
    )
  }

  @Test
  fun `an initial load fills the word search vectors and recreates the partial index`() {
    import()

    assertThat(jdbc.queryForObject("SELECT count(*) FROM taxon WHERE search_vector IS NULL", Long::class.java)).isEqualTo(0L)
    assertThat(jdbc.queryForObject("SELECT count(*) FROM taxon_vernacular_name WHERE search_vector IS NULL", Long::class.java)).isEqualTo(0L)
    assertThat(column("4QHKG", "search_vector::text")).isEqualTo("'papaver':1 'rhoeas':2")
    assertThat(jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_taxon_search_vector'", String::class.java)!!)
      .contains("species")
  }

  @Test
  fun `a changed archive updates only what changed`() {
    import()
    Files.writeString(
      archive.resolve("NameUsage.tsv"),
      Files.readString(archive.resolve("NameUsage.tsv")).replace("Papaver rhoeas\tL.", "Papaver rhoeas\tL. emend."),
    )

    val second = import()

    assertThat(second.taxaUpdated).isEqualTo(1L)
    assertThat(column("4QHKG", "scientific_name_full")).isEqualTo("Papaver rhoeas L. emend.")
  }

  @Test
  fun `limit stops after that many accepted usages and leaves an unloaded parent empty`() {
    val counters = import(limit = 5)

    assertThat(counters.usagesRetained).isEqualTo(5L)
    assertThat(taxonCount()).isEqualTo(5L)
    assertThat(column("S001", "parent_id")).isEqualTo("G1")
  }

  @Test
  fun `dry-run reads and counts without writing`() {
    val counters = import(dryRun = true)

    assertThat(counters.dryRun).isTrue()
    assertThat(counters.nameUsageLines).isEqualTo(SPECIES_COUNT + 12L)
    assertThat(counters.vernacularLines).isEqualTo(12L)
    assertThat(taxonCount()).isEqualTo(0L)
  }

  @Test
  fun `a root keeps only its descendants`() {
    val counters = import(root = "F1")

    assertThat(column("P", "id")).isNull()
    assertThat(column("F1", "parent_id")).isNull()
    assertThat(counters.usagesSkipped["outside root"]).isEqualTo(1L)
    assertThat(taxonCount()).isEqualTo(acceptedCount - 1)
  }

  @Test
  fun `taxa absent from the archive are kept and counted`() {
    jdbc.update("INSERT INTO taxon (id, scientific_name_full, scientific_name_canonical, rank, status) VALUES ('ZZZ1', 'Kept L.', 'Kept', 'species', 'accepted')")

    val counters = import()

    assertThat(column("ZZZ1", "id")).isEqualTo("ZZZ1")
    assertThat(counters.taxaKeptOutsideArchive).isEqualTo(1L)
  }

  @Test
  // A blocked COPY never returns: the separate thread lets the test fail instead of hanging the build.
  @Timeout(value = 60, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  fun `an archive larger than one COPY buffer per file loads, and loads again`() {
    val count = 3_000
    Files.writeString(
      archive.resolve("NameUsage.tsv"),
      (listOf("col:ID\tcol:parentID\tcol:status\tcol:rank\tcol:scientificName\tcol:authorship\tcol:kingdom\tcol:family\tcol:genus") +
        usage("P", "", "accepted", "kingdom", "Plantae", "", kingdom = "") +
        (1..count).map { n -> usage("BIG%05d".format(n), "P", "accepted", "species", "Bigarchivia species%05d".format(n), "Auct. long authorship", family = "Bigarchiviaceae", genus = "Bigarchivia") })
        .joinToString("\n", postfix = "\n"),
    )
    Files.writeString(
      archive.resolve("VernacularName.tsv"),
      (listOf("col:taxonID\tcol:sourceID\tcol:name\tcol:language") +
        (1..count).map { n -> name("BIG%05d".format(n), "$n", "grande plante numéro $n des archives volumineuses", "fra") })
        .joinToString("\n", postfix = "\n"),
    )

    val first = import()
    val second = import()

    assertThat(first.taxaInserted).isEqualTo(count + 1L)
    assertThat(first.vernacularNamesWritten).isEqualTo(count.toLong())
    assertThat(second.taxaUnchanged).isEqualTo(count + 1L)
    assertThat(taxonCount()).isEqualTo(count + 1L)
  }
}
