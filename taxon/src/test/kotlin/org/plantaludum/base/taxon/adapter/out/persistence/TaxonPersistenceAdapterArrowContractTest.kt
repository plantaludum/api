package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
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
import org.plantaludum.base.taxon.application.port.`in`.GbifReferenceDtoIn
import org.plantaludum.base.taxon.application.port.`in`.ScientificNameDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRefDtoIn
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameEnrichedEvent
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.domain.TaxonSearchTerm
import org.plantaludum.common.application.pagination.PageQuery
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

  @Bean
  fun taxonEnrichmentStateAdapter(jdbcClient: JdbcClient): TaxonEnrichmentStateAdapter =
    TaxonEnrichmentStateAdapter(jdbcClient)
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
        // The search uses plantaludum_unaccent, which the quiz and user changelogs declare. This
        // copy of the quiz-4 body stands in for them, because only the taxon changelog runs here.
        // Liquibase leaves auto-commit off on this connection, so the DDL below is committed explicitly.
        connection.createStatement().use { statement ->
          statement.execute("CREATE EXTENSION IF NOT EXISTS unaccent")
          statement.execute(
            """
            CREATE OR REPLACE FUNCTION plantaludum_unaccent(value text)
            RETURNS text
            LANGUAGE sql
            IMMUTABLE STRICT PARALLEL SAFE
            SET search_path = pg_catalog, public
            AS $$
              SELECT public.unaccent('public.unaccent'::regdictionary, value)
            $$
            """.trimIndent()
          )
        }
        connection.commit()
      }
    }
  }

  @Autowired
  private lateinit var taxonPersistenceAdapter: TaxonPersistenceAdapter

  @Autowired
  private lateinit var taxonEnrichmentStateAdapter: TaxonEnrichmentStateAdapter

  @Autowired
  private lateinit var jdbcClient: JdbcClient

  private fun taxonDtoInFixture(usageKey: Long, vernacularName: String? = null) = TaxonDtoIn(
      scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
      lineage = listOf(
          TaxonRefDtoIn(key = 6L, name = "Plantae", rank = "KINGDOM"),
          TaxonRefDtoIn(key = 220L, name = "Papaveraceae", rank = "FAMILY"),
      ),
      gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = null, acceptedKey = null),
      vernacularName = vernacularName,
  )

  @Test
  fun `handle registration assigns the gbif usage key as the taxon id, then finds it by id`() {
      runBlocking {
          val usageKey = 3170048L
          val dto = taxonDtoInFixture(usageKey)

          val registered = taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey, taxonDto = dto))
          assertThat(registered.isRight()).isTrue()
          val registeredId = (registered as Either.Right).value.taxonId
          assertThat(registeredId).isEqualTo(usageKey)

          val byId = taxonPersistenceAdapter.findById(registeredId)
          assertThat(byId.isRight()).isTrue()
          val taxonById = (byId as Either.Right).value
          assertThat(taxonById).isNotNull()
          assertThat(taxonById!!.id.value).isEqualTo(usageKey)
          assertThat(taxonById.gbifReference.usageKey).isEqualTo(usageKey)
      }
  }

  @Test
  fun `findById returns null for an unknown id`() {
      runBlocking {
          val result = taxonPersistenceAdapter.findById(Long.MAX_VALUE)
          assertThat(result.isRight()).isTrue()
          assertThat((result as Either.Right).value).isEqualTo(null)
      }
  }

  @Test
  fun `persists the French vernacular name and reads it back`() {
      runBlocking {
          val usageKey = 3170049L
          val dto = taxonDtoInFixture(usageKey, vernacularName = "Coquelicot")

          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey, taxonDto = dto))

          val taxon = (taxonPersistenceAdapter.findById(usageKey) as Either.Right).value!!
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

          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey, taxonDto = taxonDtoInFixture(usageKey)))

          val taxon = (taxonPersistenceAdapter.findById(usageKey) as Either.Right).value!!
          assertThat(taxon.vernacularNames).isEmpty()
      }
  }

  @Test
  fun `enrichment adds a French name without touching the ancestors`() {
      runBlocking {
          val usageKey = 3170051L
          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey, taxonDto = taxonDtoInFixture(usageKey)))

          val handled = taxonPersistenceAdapter.handle(
              TaxonVernacularNameEnrichedEvent(taxonId = usageKey, vernacularName = "Barbe de capucin")
          )
          assertThat(handled.isRight()).isTrue()

          val taxon = (taxonPersistenceAdapter.findById(usageKey) as Either.Right).value!!
          assertThat(taxon.vernacularNames).hasSize(1)
          assertThat(taxon.vernacularNames.first().name.value).isEqualTo("Barbe de capucin")
          // The DTO carries two ranks; Spring Data JDBC deletes/reinserts children on update, so
          // this asserts the ancestor collection survives the aggregate update.
          assertThat(taxon.lineage.ancestors).hasSize(2)
      }
  }

  @Test
  fun `enrichment never overwrites an existing French name`() {
      runBlocking {
          val usageKey = 3170052L
          taxonPersistenceAdapter.handle(
              TaxonRegisteredEvent(taxonId = usageKey, taxonDto = taxonDtoInFixture(usageKey, vernacularName = "Chicorée sauvage"))
          )

          taxonPersistenceAdapter.handle(
              TaxonVernacularNameEnrichedEvent(taxonId = usageKey, vernacularName = "Barbe de capucin")
          )

          val taxon = (taxonPersistenceAdapter.findById(usageKey) as Either.Right).value!!
          assertThat(taxon.vernacularNames.single().name.value).isEqualTo("Chicorée sauvage")
      }
  }

  @Test
  fun `records and reads back the vernacular lookup state`() {
      runBlocking {
          val usageKey = 3170053L
          taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey, taxonDto = taxonDtoInFixture(usageKey)))
          val at = java.time.Instant.parse("2026-11-30T10:00:00Z")

          taxonEnrichmentStateAdapter.record(usageKey, at, org.plantaludum.common.enrichment.RefreshOutcome.NOTHING_AT_SOURCE)
              .onLeft { throw AssertionError("record failed: ${it.message}") }
          val attempt = taxonEnrichmentStateAdapter.find(usageKey)
              .onLeft { throw AssertionError("find failed: ${it.message}") }
              .getOrNull()!!

          assertThat(attempt.at).isEqualTo(at)
          assertThat(attempt.outcome).isEqualTo(org.plantaludum.common.enrichment.RefreshOutcome.NOTHING_AT_SOURCE)
      }
  }

  // Search tests share the container with the tests above, so each one registers its own taxa
  // under a canonical name made unique by a per-test prefix, and searches for that prefix.

  private fun register(usageKey: Long, canonical: String, vernacularName: String? = null) = runBlocking {
    val dto = TaxonDtoIn(
      scientificName = ScientificNameDtoIn(full = "$canonical L.", canonical = canonical, authorship = "L."),
      lineage = listOf(TaxonRefDtoIn(key = 6L, name = "Plantae", rank = "KINGDOM")),
      gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = null, acceptedKey = null),
      vernacularName = vernacularName,
    )
    taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = usageKey, taxonDto = dto)).fold({ error(it.toString()) }, { it })
  }

  private fun addVernacular(taxonId: Long, language: String, name: String, preferred: Boolean) {
    jdbcClient.sql("insert into taxon_vernacular_name (taxon_id, language, name, preferred) values (:id, :language, :name, :preferred)")
      .param("id", taxonId).param("language", language).param("name", name).param("preferred", preferred)
      .update()
  }

  private fun search(term: String, excluded: Set<Long> = emptySet(), page: Int = 0, size: Int = 20) = runBlocking {
    val criteria = either { TaxonSearchCriteria(TaxonSearchTerm.of(term), excluded, PageQuery(page, size)) }.getOrNull()!!
    taxonPersistenceAdapter.search(criteria).fold({ error(it.toString()) }, { it })
  }

  private fun ids(term: String, excluded: Set<Long> = emptySet()) = search(term, excluded).items.map { it.id.value }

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
  fun `search ignores a vernacular name in another language`() {
    register(910_021, "Qlang alpha")
    addVernacular(910_021, "eng", "Qlangdaisy", preferred = true)

    assertThat(ids("qlangdaisy")).isEmpty()
  }

  @Test
  fun `LIKE wildcards in the term match literally`() {
    register(910_031, "Qwild abc")
    register(910_032, "Qwild a_c")

    assertThat(ids("qwild a_c")).containsExactly(910_032L)
    assertThat(ids("qwild %")).isEmpty()
    assertThat(ids("qwild \\")).isEmpty()
  }

  @Test
  fun `results are ordered by lower-cased canonical name, then id`() {
    register(910_043, "Qorder Beta")
    register(910_042, "Qorder alpha")
    register(910_041, "qorder alpha")

    assertThat(ids("qorder")).containsExactly(910_041L, 910_042L, 910_043L)
  }

  @Test
  fun `excluded taxa are removed before pagination and from the total`() {
    (1L..8L).forEach { register(910_100 + it, "Qexcl $it") }

    val first = search("qexcl", excluded = setOf(910_101, 910_103), size = 5)
    val second = search("qexcl", excluded = setOf(910_101, 910_103), page = 1, size = 5)

    assertThat(first.items.map { it.id.value }).containsExactly(910_102L, 910_104L, 910_105L, 910_106L, 910_107L)
    assertThat(first.totalElements).isEqualTo(6L)
    assertThat(first.totalPages).isEqualTo(2)
    assertThat(second.items.map { it.id.value }).containsExactly(910_108L)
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
}
