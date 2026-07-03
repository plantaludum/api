package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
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
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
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
  fun taxonPersistenceAdapter(taxonRepository: TaxonRepository): TaxonPersistenceAdapter =
    TaxonPersistenceAdapter(taxonRepository)
}

@Testcontainers
@SpringBootTest(classes = [TestPersistenceConfig::class])
class TaxonPersistenceAdapterArrowContractTest {

  companion object {
    @Container
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:16-alpine")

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

  private fun taxonDtoInFixture(usageKey: Long) = TaxonDtoIn(
      scientificName = ScientificNameDtoIn(full = "Papaver rhoeas L.", canonical = "Papaver rhoeas", authorship = "L."),
      lineage = listOf(
          TaxonRefDtoIn(key = 6L, name = "Plantae", rank = "KINGDOM"),
          TaxonRefDtoIn(key = 220L, name = "Papaveraceae", rank = "FAMILY"),
      ),
      gbifReference = GbifReferenceDtoIn(usageKey = usageKey, nubKey = usageKey, parentKey = null, acceptedKey = null),
  )

  @Test
  fun `handle registration then find by id and gbif usage key`() {
      runBlocking {
          val usageKey = 3170048L
          val dto = taxonDtoInFixture(usageKey)

          val registered = taxonPersistenceAdapter.handle(TaxonRegisteredEvent(taxonId = 0L, taxonDto = dto))
          assertThat(registered.isRight()).isTrue()
          val registeredId = (registered as Either.Right).value.taxonId

          val byId = taxonPersistenceAdapter.findById(registeredId)
          assertThat(byId.isRight()).isTrue()
          val taxonById = (byId as Either.Right).value
          assertThat(taxonById).isNotNull()
          assertThat(taxonById!!.id.value).isEqualTo(registeredId)
          assertThat(taxonById.gbifReference.usageKey).isEqualTo(usageKey)

          val byUsageKey = taxonPersistenceAdapter.findByGbifUsageKey(usageKey)
          assertThat(byUsageKey.isRight()).isTrue()
          val taxonByUsageKey = (byUsageKey as Either.Right).value
          assertThat(taxonByUsageKey!!.id.value).isEqualTo(registeredId)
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
}