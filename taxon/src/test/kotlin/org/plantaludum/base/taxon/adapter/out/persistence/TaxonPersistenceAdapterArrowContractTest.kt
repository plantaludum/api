package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import java.sql.DriverManager
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.plantaludum.base.taxon.application.port.`in`.EnsureColSubspeciesCommand
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.domain.TaxonSearchTerm
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.types.LanguagePreference
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

// Boots a minimal local context instead of TaxonModuleConfig (in the config package) so this
// adapter-package test doesn't cross the "adapter must not depend on config" ArchUnit boundary.
@Configuration
@EnableAutoConfiguration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.taxon.adapter.out.persistence"])
internal class TestPersistenceConfig {
  @Bean
  fun taxonPersistenceAdapter(
    taxonRepository: TaxonRepository,
    jdbcClient: JdbcClient,
  ): TaxonPersistenceAdapter = TaxonPersistenceAdapter(taxonRepository, jdbcClient)
}

@Testcontainers
@SpringBootTest(classes = [TestPersistenceConfig::class])
class TaxonPersistenceAdapterArrowContractTest {

  companion object {
    @Container
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine")

    @DynamicPropertySource
    @JvmStatic
    fun registerProperties(registry: DynamicPropertyRegistry) {
      registry.add("spring.datasource.url", postgres::getJdbcUrl)
      registry.add("spring.datasource.username", postgres::getUsername)
      registry.add("spring.datasource.password", postgres::getPassword)
    }

    // Spring Boot no longer runs Liquibase migrations automatically on startup (schema
    // management for this project happens through the liquibase-maven-plugin, a build-time
    // step, not a runtime autoconfiguration). Run the taxon changelog directly against the
    // container before the Spring context boots.
    @JvmStatic
    @BeforeAll
    fun runMigrations() {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Liquibase("db/changelog/taxon/db.changelog-taxon.yaml", ClassLoaderResourceAccessor(), database)
          .update(Contexts())
      }
    }
  }

  @Autowired
  private lateinit var taxonPersistenceAdapter: TaxonPersistenceAdapter

  @Autowired
  private lateinit var jdbcClient: JdbcClient

  private fun taxonId(value: Long) = either { TaxonId.of(value.toString()) }.getOrNull()!!

  /** Inserts a taxon row, with [vernacularName] as its preferred French name. */
  private fun insertTaxon(
    id: String,
    canonical: String,
    vernacularName: String? = null,
    rank: String = "species",
    parentId: String? = null,
    family: String? = null,
  ) {
    jdbcClient.sql(
      "insert into taxon (id, scientific_name_full, scientific_name_canonical, scientific_name_authorship, rank, status, " +
        "parent_id, kingdom, family) values (:id, :full, :canonical, 'L.', :rank, 'accepted', :parent, 'Plantae', :family)",
    )
      .param("id", id).param("full", "$canonical L.").param("canonical", canonical).param("rank", rank)
      .param("parent", parentId).param("family", family)
      .update()
    vernacularName?.let { addVernacular(id, "fra", it, preferred = true) }
  }

  private fun insertTaxon(id: Long, canonical: String, vernacularName: String? = null, rank: String = "species", parentId: Long? = null) =
    insertTaxon(id.toString(), canonical, vernacularName, rank, parentId?.toString())

  @Test
  fun `finds a stored taxon by its id`() {
      runBlocking {
          insertTaxon("3170048", "Papaver rhoeas", family = "Papaveraceae")

          val taxonById = (taxonPersistenceAdapter.findById(taxonId(3170048L)) as Either.Right).value
          assertThat(taxonById).isNotNull()
          assertThat(taxonById!!.id.value).isEqualTo("3170048")
          assertThat(taxonById.rank.value).isEqualTo("species")
          assertThat(taxonById.status).isEqualTo("accepted")
          assertThat(taxonById.classification.family).isEqualTo("Papaveraceae")
      }
  }

  @Test
  fun `an alphanumeric id is found`() {
      runBlocking {
          insertTaxon("3W7ZK", "Papaver rhoeas")

          val taxon = (taxonPersistenceAdapter.findById(either { TaxonId.of("3W7ZK") }.getOrNull()!!) as Either.Right).value
          assertThat(taxon?.id?.value).isEqualTo("3W7ZK")
      }
  }

  @Test
  fun `findById returns null for an unknown id`() {
      runBlocking {
          val result = taxonPersistenceAdapter.findById(taxonId(Long.MAX_VALUE))
          assertThat(result.isRight()).isTrue()
          assertThat((result as Either.Right).value).isEqualTo(null)
      }
  }

  @Test
  fun `reads the preferred French name of a taxon`() {
      runBlocking {
          insertTaxon(3170049L, "Papaver rhoeas", vernacularName = "Coquelicot")

          val taxon = (taxonPersistenceAdapter.findById(taxonId(3170049L), LanguagePreference.of("fra")) as Either.Right).value!!
          assertThat(taxon.vernacularNames).hasSize(1)
          assertThat(taxon.vernacularNames.first().name.value).isEqualTo("Coquelicot")
          assertThat(taxon.vernacularNames.first().language).isEqualTo("fra")
          assertThat(taxon.vernacularNames.first().preferred).isTrue()
      }
  }

  @Test
  fun `a taxon without a vernacular name is read with none`() {
      runBlocking {
          insertTaxon(3170050L, "Papaver rhoeas")

          val taxon = (taxonPersistenceAdapter.findById(taxonId(3170050L), LanguagePreference.of("fra")) as Either.Right).value!!
          assertThat(taxon.vernacularNames).isEmpty()
      }
  }

  private fun storedNames(taxonId: String): List<String> =
    jdbcClient.sql("select language || ':' || name || ':' || preferred from taxon_vernacular_name where taxon_id = :id order by 1")
      .param("id", taxonId).query(String::class.java).list().filterNotNull()

  // The names carry a prefix of their own, so that no search test of this class matches them.
  @Test
  fun `reads all the names of a taxon in every language but und, and writes nothing`() {
      runBlocking {
          insertTaxon("3170060", "Qallnames alpha", vernacularName = "Qvn beta")
          addVernacular("3170060", "fra", "Qvn delta", preferred = false)
          addVernacular("3170060", "eng", "Qvn alpha", preferred = true)
          addVernacular("3170060", "deu", "Qvn gamma", preferred = false)
          addVernacular("3170060", "und", "Qvn epsilon", preferred = false)
          insertTaxon("3170061", "Qallnames beta", vernacularName = "Qvn other taxon")
          val before = storedNames("3170060")

          val names = (taxonPersistenceAdapter.findVernacularNames(taxonId(3170060L)) as Either.Right).value

          assertThat(names.map { Triple(it.language, it.name.value, it.preferred) }.sortedBy { it.second }).containsExactly(
              Triple("eng", "Qvn alpha", true),
              Triple("fra", "Qvn beta", true),
              Triple("fra", "Qvn delta", false),
              Triple("deu", "Qvn gamma", false),
          )
          assertThat(before).hasSize(5)
          assertThat(storedNames("3170060")).isEqualTo(before)
      }
  }

  @Test
  fun `a taxon without a name and an unknown taxon have no names`() {
      runBlocking {
          insertTaxon("3170062", "Qallnames gamma")

          assertThat((taxonPersistenceAdapter.findVernacularNames(taxonId(3170062L)) as Either.Right).value).isEmpty()
          assertThat((taxonPersistenceAdapter.findVernacularNames(taxonId(Long.MAX_VALUE)) as Either.Right).value).isEmpty()
      }
  }

  // Search tests share the container with the tests above, so each one inserts its own taxa
  // under a canonical name made unique by a per-test prefix, and searches for that prefix.

  private fun addVernacular(taxonId: String, language: String, name: String, preferred: Boolean) {
    jdbcClient.sql("insert into taxon_vernacular_name (taxon_id, language, name, preferred) values (:id, :language, :name, :preferred)")
      .param("id", taxonId).param("language", language).param("name", name).param("preferred", preferred)
      .update()
  }

  private fun addVernacular(taxonId: Long, language: String, name: String, preferred: Boolean) =
    addVernacular(taxonId.toString(), language, name, preferred)

  private fun search(term: String, excluded: Set<Long> = emptySet(), page: Int = 0, size: Int = 20, language: String = "fra") = runBlocking {
    val criteria = either {
      TaxonSearchCriteria(
        TaxonSearchTerm.of(term), excluded.map { taxonId(it) }.toSet(), PageQuery(page, size), LanguagePreference.of(language),
      )
    }.getOrNull()!!
    taxonPersistenceAdapter.search(criteria).fold({ error(it.toString()) }, { it })
  }

  // The test ids are numeric strings, so they read back as numbers to keep the assertions short.
  private fun ids(term: String, excluded: Set<Long> = emptySet(), language: String = "fra") =
    search(term, excluded, language = language).items.map { it.id.value.toLong() }

  @Test
  fun `search matches the canonical name as a prefix or a substring, ignoring case`() {
    insertTaxon(910_001, "Qcanon papaver")
    insertTaxon(910_002, "Qcanon bellis")

    assertThat(ids("QCANON")).containsExactly(910_002L, 910_001L)
    assertThat(ids("canon pap")).containsExactly(910_001L)
  }

  @Test
  fun `search matches a French name, preferred or not, ignoring accents both ways`() {
    insertTaxon(910_011, "Qfrench alpha", vernacularName = "Pâquerette qfr")
    insertTaxon(910_012, "Qfrench beta")
    addVernacular(910_012, "fra", "Marguerite qfr", preferred = false)

    assertThat(ids("PAQUERETTE QFR")).containsExactly(910_011L)
    assertThat(ids("pâquerette qfr")).containsExactly(910_011L)
    assertThat(ids("marguerite qfr")).containsExactly(910_012L)
  }

  @Test
  fun `a name in a language that was not requested is not searched, English always is`() {
    insertTaxon(910_021, "Qlang alpha")
    addVernacular(910_021, "deu", "Qlangmohn", preferred = true)
    insertTaxon(910_022, "Qlang beta")
    addVernacular(910_022, "eng", "Qlangpoppy", preferred = true)

    assertThat(ids("qlangmohn")).isEmpty()
    assertThat(ids("qlangmohn", language = "deu")).containsExactly(910_021L)
    assertThat(ids("qlangpoppy", language = "deu")).containsExactly(910_022L)
  }

  @Test
  fun `a name of undetermined language is never searched`() {
    insertTaxon(910_023, "Qundet alpha")
    addVernacular(910_023, "und", "Qundetname", preferred = true)

    assertThat(ids("qundetname", language = "und")).isEmpty()
  }

  @Test
  fun `punctuation and LIKE wildcards only separate words`() {
    insertTaxon(910_031, "Qwild abc")
    insertTaxon(910_032, "Qwild a_c")

    assertThat(ids("qwild a_c")).containsExactly(910_032L, 910_031L)
    assertThat(ids("qwild %")).containsExactly(910_032L, 910_031L)
    assertThat(ids("!! %_")).isEmpty()
    assertThat(search("!! %_").totalElements).isEqualTo(0L)
  }

  @Test
  fun `results with the same match quality are ordered by name length, name, then id`() {
    insertTaxon(910_043, "Qorder Beta")
    insertTaxon(910_042, "Qorder alpha")
    insertTaxon(910_041, "qorder alpha")

    assertThat(ids("qorder")).containsExactly(910_043L, 910_041L, 910_042L)
  }

  @Test
  fun `a fragment in the middle of a word is found from three characters on`() {
    insertTaxon(910_301, "Qfrag alpha")
    addVernacular(910_301, "fra", "Coquelicot", preferred = true)

    assertThat(ids("quelicot")).containsExactly(910_301L)
  }

  @Test
  fun `several words match beginnings or fragments of one same name, in any order, without accents`() {
    insertTaxon(910_311, "Qwords alpha", vernacularName = "Fleur des prés qwords")
    insertTaxon(910_312, "Qwords beta", vernacularName = "Fleur qwords")
    addVernacular(910_312, "fra", "Herbe des prés", preferred = false)
    insertTaxon(910_313, "Qpapaver rhoeas")

    assertThat(ids("pres fleur")).containsExactly(910_311L)
    assertThat(ids("PRÉS qwords")).containsExactly(910_311L)
    assertThat(ids("qpapav rho")).containsExactly(910_313L)
  }

  @Test
  fun `two-character words match word beginnings only`() {
    insertTaxon(910_321, "Qshort alpha", vernacularName = "Zygo premier")
    insertTaxon(910_322, "Qshort beta", vernacularName = "Amazyne")

    assertThat(ids("zy")).containsExactly(910_321L)
    assertThat(ids("zy pr")).containsExactly(910_321L)
  }

  @Test
  fun `the exact name comes first, then the name beginning, then word beginnings, then fragments`() {
    insertTaxon(910_331, "Qtier fragment", vernacularName = "Superqtiernom")
    insertTaxon(910_332, "Qtier words", vernacularName = "Grand qtiernom rouge")
    insertTaxon(910_333, "Qtier beginning", vernacularName = "Qtiernom des champs")
    insertTaxon(910_334, "Qtier exact", vernacularName = "Qtiernom")

    assertThat(ids("qtiernom")).containsExactly(910_334L, 910_333L, 910_332L, 910_331L)
  }

  @Test
  fun `the best name of a species decides its rank and it appears once`() {
    insertTaxon(910_341, "Qbest alpha", vernacularName = "Grande qbestnom")
    addVernacular(910_341, "eng", "Qbestnom", preferred = true)
    insertTaxon(910_342, "Qbest beta", vernacularName = "Qbestnom rouge")

    val page = search("qbestnom")

    assertThat(page.items.map { it.id.value }).containsExactly("910341", "910342")
    assertThat(page.totalElements).isEqualTo(2L)
  }

  @Test
  fun `a name in a script without spaces is found by its beginning`() {
    insertTaxon(910_351, "Qcjk alpha")
    addVernacular(910_351, "zho", "虞美人草", preferred = true)

    assertThat(ids("虞美", language = "zho")).containsExactly(910_351L)
    assertThat(ids("美人草", language = "zho")).containsExactly(910_351L)
    assertThat(ids("美人", language = "zho")).isEmpty()
  }

  @Test
  fun `the fragment and prefix searches are served by their indexes`() {
    insertTaxon(910_361, "Qplan alpha", vernacularName = "Coquelicot qplan")
    // Without enough rows and statistics the planner prefers any other index to the searched ones.
    // The names are hexadecimal digits, so that no search of another test can match them.
    jdbcClient.sql(
      "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status) " +
        "select 'F' || i, md5(i::text), md5(i::text), 'species', 'accepted' from generate_series(1, 20000) i",
    ).update()
    jdbcClient.sql(
      "insert into taxon_vernacular_name (taxon_id, language, name, preferred) " +
        "select 'F' || i, (array['fra','eng','deu','zho'])[1 + i % 4], md5((-i)::text), false from generate_series(1, 20000) i",
    ).update()
    jdbcClient.sql("analyze").update()

    val fragmentPlan = plan(FoldedTerm("quelicot", listOf("quelicot")))
    val prefixPlan = plan(FoldedTerm("co", listOf("co")))

    assertThat(fragmentPlan).contains("idx_taxon_search_name")
    assertThat(fragmentPlan).contains("idx_taxon_vernacular_name_search_name")
    assertThat(prefixPlan).contains("idx_taxon_search_vector")
    assertThat(prefixPlan).contains("idx_taxon_vernacular_name_search_vector")
  }

  // The test tables are tiny, so sequential scans are disabled to see whether an index can serve.
  private fun plan(term: FoldedTerm): String =
    DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
      connection.createStatement().use { statement ->
        statement.execute("SET enable_seqscan = off")
        val query = "EXPLAIN (ANALYZE, BUFFERS) ${searchMatching(term, LanguagePreference.of("fra"))} SELECT id FROM best"
        statement.executeQuery(query).use { rows -> buildString { while (rows.next()) appendLine(rows.getString(1)) } }
      }
    }

  @Test
  fun `excluded taxa are removed before pagination and from the total`() {
    (1L..8L).forEach { insertTaxon(910_100 + it, "Qexcl $it") }

    val first = search("qexcl", excluded = setOf(910_101, 910_103), size = 5)
    val second = search("qexcl", excluded = setOf(910_101, 910_103), page = 1, size = 5)

    assertThat(first.items.map { it.id.value.toLong() }).containsExactly(910_102L, 910_104L, 910_105L, 910_106L, 910_107L)
    assertThat(first.totalElements).isEqualTo(6L)
    assertThat(first.totalPages).isEqualTo(2)
    assertThat(second.items.map { it.id.value.toLong() }).containsExactly(910_108L)
  }

  @Test
  fun `a search returns the full aggregate with its French name`() {
    insertTaxon(910_051, "Qagg alpha", vernacularName = "Coquelicot qagg")

    val taxon = search("qagg").items.single()

    assertThat(taxon.scientificName.full.value).isEqualTo("Qagg alpha L.")
    assertThat(taxon.vernacularNames.single().name.value).isEqualTo("Coquelicot qagg")
  }

  @Test
  fun `an unknown term gives an empty page`() {
    val page = search("qnothingmatches")

    assertThat(page.items).isEmpty()
    assertThat(page.totalElements).isEqualTo(0L)
  }

  @Test
  fun `a second French name in the same language is kept, but not a second preferred one`() {
    insertTaxon(910_061, "Qmulti alpha", vernacularName = "Premier qmulti")
    addVernacular(910_061, "fra", "Second qmulti", preferred = false)

    val taxon = search("qmulti").items.single()
    assertThat(taxon.vernacularNames.map { it.name.value }).containsExactly("Premier qmulti", "Second qmulti")

    val secondPreferred = runCatching { addVernacular(910_061, "fra", "Troisieme qmulti", preferred = true) }
    assertThat(secondPreferred.isFailure).isTrue()
  }

  @Test
  fun `finds accepted species by exact canonical name only`() {
    insertTaxon(910_071, "Qcanonical exact")
    insertTaxon(910_072, "Qcanonical", rank = "genus")

    val found = runBlocking {
      taxonPersistenceAdapter.findSpeciesByCanonicalNames(listOf("Qcanonical exact", "Qcanonical", "Qcanonical ex"))
    }.getOrNull()!!

    assertThat(found.map { it.id.value }).containsExactly("910071")
  }

  @Test
  fun `finds accepted taxa of any rank by exact canonical name, and never a synonym`() {
    insertTaxon(910_401, "Qanyrankaceae", rank = "family")
    insertTaxon(910_402, "Qanyrank", rank = "genus")
    insertTaxon(910_403, "Qanyrank alpha")
    insertTaxon(910_404, "Qanyrank alpha subsp. beta", rank = "subspecies", parentId = 910_403)
    insertTaxon(910_405, "Qanyrank shared")
    insertTaxon(910_406, "Qanyrank shared", rank = "genus")
    insertTaxon(910_407, "Qanyrank former")
    jdbcClient.sql("update taxon set status = 'synonym' where id = '910407'").update()

    val found = runBlocking {
      taxonPersistenceAdapter.findAcceptedByCanonicalNames(
        listOf("Qanyrankaceae", "Qanyrank", "Qanyrank alpha subsp. beta", "Qanyrank shared", "Qanyrank former", "Qanyrank alph"),
      )
    }.getOrNull()!!

    assertThat(found.map { it.id.value }).containsExactly("910401", "910402", "910404", "910405", "910406")
  }

  @Test
  fun `resolves the species of a taxon by walking up its parents`() {
    insertTaxon(910_081, "Qresolve", rank = "genus")
    insertTaxon(910_082, "Qresolve alpha", parentId = 910_081)
    insertTaxon(910_083, "Qresolve alpha var. beta", rank = "variety", parentId = 910_082)
    insertTaxon(910_084, "Qresolve alpha var. beta f. gamma", rank = "form", parentId = 910_083)

    val resolved = runBlocking {
      taxonPersistenceAdapter.resolveSpecies(listOf(910_081L, 910_082L, 910_083L, 910_084L, 910_089L).map { taxonId(it) })
    }.getOrNull()!!

    assertThat(resolved.mapKeys { it.key.value }.mapValues { it.value?.value }).isEqualTo(
      mapOf("910081" to null, "910082" to "910082", "910083" to "910082", "910084" to "910082"),
    )
  }

  @Test
  fun `search returns species only, even when a genus or a variety matches`() {
    insertTaxon(910_091, "Qrankpapaver", rank = "genus")
    insertTaxon(910_092, "Qrankpapaver alba")
    insertTaxon(910_093, "Qrankpapaver alba var. minor", rank = "variety")
    insertTaxon(910_094, "Qrankpapaver group", rank = "unranked")

    assertThat(ids("qrankpapaver")).containsExactly(910_092L)
    assertThat(search("qrankpapaver").totalElements).isEqualTo(1L)
  }

  @Test
  fun `a French name of a non-species taxon does not bring it into the results`() {
    insertTaxon(910_095, "Qrankgenus", rank = "genus", vernacularName = "Genre qrankfr")
    insertTaxon(910_096, "Qrankgenus beta", vernacularName = "Espece qrankfr")

    assertThat(ids("qrankfr")).containsExactly(910_096L)
  }

  @Test
  fun `a quote in the term is matched literally`() {
    insertTaxon(910_097, "Qquote o'neilii")

    assertThat(ids("o'neil")).containsExactly(910_097L)
    assertThat(ids("qquote' OR '1'='1")).isEmpty()
  }

  @Test
  fun `a page past the end is empty and still reports the total`() {
    (1L..3L).forEach { insertTaxon(910_200 + it, "Qpastend $it") }

    val page = search("qpastend", page = 5, size = 2)

    assertThat(page.items).isEmpty()
    assertThat(page.totalElements).isEqualTo(3L)
  }

  @Test
  fun `a subspecies is created under its species once, even when two writers race, and resolves to that species`() {
      runBlocking {
          insertTaxon("SPEC1", "Papaver rhoeas")
          insertTaxon("SPEC2", "Papaver rhoeas")
          val command = EnsureColSubspeciesCommand("SUBS1", "SPEC1", "Papaver rhoeas subsp. test", "Auth.")

          val results = (1..4).map { async(Dispatchers.Default) { taxonPersistenceAdapter.ensureColSubspecies(command) } }.awaitAll()

          assertThat(results.all { it == Either.Right(true) }).isTrue()
          assertThat(jdbcClient.sql("SELECT count(*) FROM taxon WHERE id = 'SUBS1'").query(Long::class.java).single()).isEqualTo(1L)
          val resolved = (taxonPersistenceAdapter.resolveSpecies(listOf(either { TaxonId.of("SUBS1") }.getOrNull()!!)) as Either.Right).value
          assertThat(resolved.values.map { it?.value }).isEqualTo(listOf("SPEC1"))
          assertThat(taxonPersistenceAdapter.ensureColSubspecies(command.copy(speciesId = "SPEC2"))).isEqualTo(Either.Right(false))
          assertThat(taxonPersistenceAdapter.ensureColSubspecies(command.copy(taxonId = "SUBS2", speciesId = "MISSING"))).isEqualTo(Either.Right(false))
      }
  }
}
