package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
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
import java.sql.DriverManager

// Boots a minimal local context instead of TaxonModuleConfig (in the config package) so this
// adapter-package test doesn't cross the "adapter must not depend on config" ArchUnit boundary.
@Configuration
@EnableAutoConfiguration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.taxon.adapter.out.persistence"])
internal class TestPersistenceConfig {
  @Bean
  fun taxonPersistenceAdapter(taxonRepository: TaxonRepository, jdbcAggregateOperations: JdbcAggregateOperations): TaxonPersistenceAdapter =
    TaxonPersistenceAdapter(taxonRepository, jdbcAggregateOperations)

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
      }
    }
  }

  @Autowired
  private lateinit var taxonPersistenceAdapter: TaxonPersistenceAdapter

  @Autowired
  private lateinit var taxonEnrichmentStateAdapter: TaxonEnrichmentStateAdapter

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
}
