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
import org.plantaludum.base.taxon.application.port.`in`.ClassificationDtoIn
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.domain.TaxonSearchTerm
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.types.LanguagePreference
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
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
    jdbcAggregateOperations: JdbcAggregateOperations,
    jdbcClient: JdbcClient,
  ): TaxonPersistenceAdapter = TaxonPersistenceAdapter(taxonRepository, jdbcAggregateOperations, jdbcClient)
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

  private fun taxonDtoInFixture(id: Long, vernacularName: String? = null, rank: String = "species", parentId: Long? = null) = TaxonDtoIn(
      id = id.toString(),
      scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
      rank = rank,
      parentId = parentId?.toString(),
      classification = ClassificationDtoIn(kingdom = "Plantae", family = "Papaveraceae", genus = "Papaver"),
      vernacularName = vernacularName,
  )

  @Test
  fun `handle registration stores the taxon under its id, then finds it by id`() {
      runBlocking {
          val dto = taxonDtoInFixture(3170048L)

          val registered = taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = dto.id, taxonDto = dto))
          assertThat(registered.isRight()).isTrue()

          val taxonById = (taxonPersistenceAdapter.findById(taxonId(3170048L)) as Either.Right).value
          assertThat(taxonById).isNotNull()
          assertThat(taxonById!!.id.value).isEqualTo("3170048")
          assertThat(taxonById.rank.value).isEqualTo("species")
          assertThat(taxonById.status).isEqualTo("accepted")
          assertThat(taxonById.classification.family).isEqualTo("Papaveraceae")
      }
  }

  @Test
  fun `an alphanumeric id round-trips`() {
      runBlocking {
          val dto = taxonDtoInFixture(1L).copy(id = "3W7ZK")
          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = dto.id, taxonDto = dto))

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
  fun `persists the French vernacular name and reads it back`() {
      runBlocking {
          val usageKey = 3170049L
          val dto = taxonDtoInFixture(usageKey, vernacularName = "Coquelicot")

          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey.toString(), taxonDto = dto))

          val taxon = (taxonPersistenceAdapter.findById(taxonId(usageKey), LanguagePreference.of("fra")) as Either.Right).value!!
          assertThat(taxon.vernacularNames).hasSize(1)
          assertThat(taxon.vernacularNames.first().name.value).isEqualTo("Coquelicot")
          assertThat(taxon.vernacularNames.first().language).isEqualTo("fra")
          assertThat(taxon.vernacularNames.first().preferred).isTrue()
      }
  }

  @Test
  fun `persists a taxon without any vernacular name`() {
      runBlocking {
          val usageKey = 3170050L

          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey.toString(), taxonDto = taxonDtoInFixture(usageKey)))

          val taxon = (taxonPersistenceAdapter.findById(taxonId(usageKey), LanguagePreference.of("fra")) as Either.Right).value!!
          assertThat(taxon.vernacularNames).isEmpty()
      }
  }

  // Search tests share the container with the tests above, so each one registers its own taxa
  // under a canonical name made unique by a per-test prefix, and searches for that prefix.

  private fun register(id: Long, canonical: String, vernacularName: String? = null, rank: String = "species", parentId: Long? = null) = runBlocking {
    val dto = TaxonDtoIn(
      id = id.toString(),
      scientificName = ScientificNameDtoIn(full = "$canonical L.", canonical = canonical, authorship = "L."),
      rank = rank,
      parentId = parentId?.toString(),
      classification = ClassificationDtoIn(kingdom = "Plantae"),
      vernacularName = vernacularName,
    )
    taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = dto.id, taxonDto = dto)).fold({ error(it.toString()) }, { it })
  }

  private fun addVernacular(taxonId: Long, language: String, name: String, preferred: Boolean) {
    jdbcClient.sql("insert into taxon_vernacular_name (taxon_id, language, name, preferred) values (:id, :language, :name, :preferred)")
      .param("id", taxonId.toString()).param("language", language).param("name", name).param("preferred", preferred)
      .update()
  }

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
    register(910_001, "Qcanon papaver")
    register(910_002, "Qcanon bellis")

    assertThat(ids("QCANON")).containsExactly(910_002L, 910_001L)
    assertThat(ids("canon pap")).containsExactly(910_001L)
  }

  @Test
  fun `search matches a French name, preferred or not, ignoring accents both ways`() {
    register(910_011, "Qfrench alpha", vernacularName = "Pâquerette qfr")
    register(910_012, "Qfrench beta")
    addVernacular(910_012, "fra", "Marguerite qfr", preferred = false)

    assertThat(ids("PAQUERETTE QFR")).containsExactly(910_011L)
    assertThat(ids("pâquerette qfr")).containsExactly(910_011L)
    assertThat(ids("marguerite qfr")).containsExactly(910_012L)
  }

  @Test
  fun `a name in a language that was not requested is not searched, English always is`() {
    register(910_021, "Qlang alpha")
    addVernacular(910_021, "deu", "Qlangmohn", preferred = true)
    register(910_022, "Qlang beta")
    addVernacular(910_022, "eng", "Qlangpoppy", preferred = true)

    assertThat(ids("qlangmohn")).isEmpty()
    assertThat(ids("qlangmohn", language = "deu")).containsExactly(910_021L)
    assertThat(ids("qlangpoppy", language = "deu")).containsExactly(910_022L)
  }

  @Test
  fun `a name of undetermined language is never searched`() {
    register(910_023, "Qundet alpha")
    addVernacular(910_023, "und", "Qundetname", preferred = true)

    assertThat(ids("qundetname", language = "und")).isEmpty()
  }

  @Test
  fun `punctuation and LIKE wildcards only separate words`() {
    register(910_031, "Qwild abc")
    register(910_032, "Qwild a_c")

    assertThat(ids("qwild a_c")).containsExactly(910_032L, 910_031L)
    assertThat(ids("qwild %")).containsExactly(910_032L, 910_031L)
    assertThat(ids("!! %_")).isEmpty()
    assertThat(search("!! %_").totalElements).isEqualTo(0L)
  }

  @Test
  fun `results with the same match quality are ordered by name length, name, then id`() {
    register(910_043, "Qorder Beta")
    register(910_042, "Qorder alpha")
    register(910_041, "qorder alpha")

    assertThat(ids("qorder")).containsExactly(910_043L, 910_041L, 910_042L)
  }

  @Test
  fun `a fragment in the middle of a word is found from three characters on`() {
    register(910_301, "Qfrag alpha")
    addVernacular(910_301, "fra", "Coquelicot", preferred = true)

    assertThat(ids("quelicot")).containsExactly(910_301L)
  }

  @Test
  fun `several words match beginnings or fragments of one same name, in any order, without accents`() {
    register(910_311, "Qwords alpha", vernacularName = "Fleur des prés qwords")
    register(910_312, "Qwords beta", vernacularName = "Fleur qwords")
    addVernacular(910_312, "fra", "Herbe des prés", preferred = false)
    register(910_313, "Qpapaver rhoeas")

    assertThat(ids("pres fleur")).containsExactly(910_311L)
    assertThat(ids("PRÉS qwords")).containsExactly(910_311L)
    assertThat(ids("qpapav rho")).containsExactly(910_313L)
  }

  @Test
  fun `two-character words match word beginnings only`() {
    register(910_321, "Qshort alpha", vernacularName = "Zygo premier")
    register(910_322, "Qshort beta", vernacularName = "Amazyne")

    assertThat(ids("zy")).containsExactly(910_321L)
    assertThat(ids("zy pr")).containsExactly(910_321L)
  }

  @Test
  fun `the exact name comes first, then the name beginning, then word beginnings, then fragments`() {
    register(910_331, "Qtier fragment", vernacularName = "Superqtiernom")
    register(910_332, "Qtier words", vernacularName = "Grand qtiernom rouge")
    register(910_333, "Qtier beginning", vernacularName = "Qtiernom des champs")
    register(910_334, "Qtier exact", vernacularName = "Qtiernom")

    assertThat(ids("qtiernom")).containsExactly(910_334L, 910_333L, 910_332L, 910_331L)
  }

  @Test
  fun `the best name of a species decides its rank and it appears once`() {
    register(910_341, "Qbest alpha", vernacularName = "Grande qbestnom")
    addVernacular(910_341, "eng", "Qbestnom", preferred = true)
    register(910_342, "Qbest beta", vernacularName = "Qbestnom rouge")

    val page = search("qbestnom")

    assertThat(page.items.map { it.id.value }).containsExactly("910341", "910342")
    assertThat(page.totalElements).isEqualTo(2L)
  }

  @Test
  fun `a name in a script without spaces is found by its beginning`() {
    register(910_351, "Qcjk alpha")
    addVernacular(910_351, "zho", "虞美人草", preferred = true)

    assertThat(ids("虞美", language = "zho")).containsExactly(910_351L)
    assertThat(ids("美人草", language = "zho")).containsExactly(910_351L)
    assertThat(ids("美人", language = "zho")).isEmpty()
  }

  @Test
  fun `the fragment and prefix searches are served by their indexes`() {
    register(910_361, "Qplan alpha", vernacularName = "Coquelicot qplan")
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
    (1L..8L).forEach { register(910_100 + it, "Qexcl $it") }

    val first = search("qexcl", excluded = setOf(910_101, 910_103), size = 5)
    val second = search("qexcl", excluded = setOf(910_101, 910_103), page = 1, size = 5)

    assertThat(first.items.map { it.id.value.toLong() }).containsExactly(910_102L, 910_104L, 910_105L, 910_106L, 910_107L)
    assertThat(first.totalElements).isEqualTo(6L)
    assertThat(first.totalPages).isEqualTo(2)
    assertThat(second.items.map { it.id.value.toLong() }).containsExactly(910_108L)
  }

  @Test
  fun `a search returns the full aggregate with its French name`() {
    register(910_051, "Qagg alpha", vernacularName = "Coquelicot qagg")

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
    register(910_061, "Qmulti alpha", vernacularName = "Premier qmulti")
    addVernacular(910_061, "fra", "Second qmulti", preferred = false)

    val taxon = search("qmulti").items.single()
    assertThat(taxon.vernacularNames.map { it.name.value }).containsExactly("Premier qmulti", "Second qmulti")

    val secondPreferred = runCatching { addVernacular(910_061, "fra", "Troisieme qmulti", preferred = true) }
    assertThat(secondPreferred.isFailure).isTrue()
  }

  @Test
  fun `finds accepted species by exact canonical name only`() {
    register(910_071, "Qcanonical exact")
    register(910_072, "Qcanonical", rank = "genus")

    val found = runBlocking {
      taxonPersistenceAdapter.findSpeciesByCanonicalNames(listOf("Qcanonical exact", "Qcanonical", "Qcanonical ex"))
    }.getOrNull()!!

    assertThat(found.map { it.id.value }).containsExactly("910071")
  }

  @Test
  fun `resolves the species of a taxon by walking up its parents`() {
    register(910_081, "Qresolve", rank = "genus")
    register(910_082, "Qresolve alpha", parentId = 910_081)
    register(910_083, "Qresolve alpha var. beta", rank = "variety", parentId = 910_082)
    register(910_084, "Qresolve alpha var. beta f. gamma", rank = "form", parentId = 910_083)

    val resolved = runBlocking {
      taxonPersistenceAdapter.resolveSpecies(listOf(910_081L, 910_082L, 910_083L, 910_084L, 910_089L).map { taxonId(it) })
    }.getOrNull()!!

    assertThat(resolved.mapKeys { it.key.value }.mapValues { it.value?.value }).isEqualTo(
      mapOf("910081" to null, "910082" to "910082", "910083" to "910082", "910084" to "910082"),
    )
  }

  @Test
  fun `search returns species only, even when a genus or a variety matches`() {
    register(910_091, "Qrankpapaver", rank = "genus")
    register(910_092, "Qrankpapaver alba")
    register(910_093, "Qrankpapaver alba var. minor", rank = "variety")
    register(910_094, "Qrankpapaver group", rank = "unranked")

    assertThat(ids("qrankpapaver")).containsExactly(910_092L)
    assertThat(search("qrankpapaver").totalElements).isEqualTo(1L)
  }

  @Test
  fun `a French name of a non-species taxon does not bring it into the results`() {
    register(910_095, "Qrankgenus", rank = "genus", vernacularName = "Genre qrankfr")
    register(910_096, "Qrankgenus beta", vernacularName = "Espece qrankfr")

    assertThat(ids("qrankfr")).containsExactly(910_096L)
  }

  @Test
  fun `a quote in the term is matched literally`() {
    register(910_097, "Qquote o'neilii")

    assertThat(ids("o'neil")).containsExactly(910_097L)
    assertThat(ids("qquote' OR '1'='1")).isEmpty()
  }

  @Test
  fun `a page past the end is empty and still reports the total`() {
    (1L..3L).forEach { register(910_200 + it, "Qpastend $it") }

    val page = search("qpastend", page = 5, size = 2)

    assertThat(page.items).isEmpty()
    assertThat(page.totalElements).isEqualTo(3L)
  }

  @Test
  fun `a subspecies is created under its species once, even when two writers race, and resolves to that species`() {
      runBlocking {
          val species = taxonDtoInFixture(1L).copy(id = "SPEC1")
          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = species.id, taxonDto = species))
          val other = taxonDtoInFixture(1L).copy(id = "SPEC2")
          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = other.id, taxonDto = other))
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
