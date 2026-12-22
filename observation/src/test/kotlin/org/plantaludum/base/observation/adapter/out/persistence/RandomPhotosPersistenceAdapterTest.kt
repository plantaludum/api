package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.domain.SpeciesPhoto
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager

@Testcontainers
class RandomPhotosPersistenceAdapterTest {

  companion object {
    @Container
    @JvmStatic
    val postgres: PostgreSQLContainer<*> = PostgreSQLContainer("postgres:17-alpine")

    @JvmStatic
    @BeforeAll
    fun runMigrations() {
      DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
        val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
        Liquibase("db/changelog/observation/db.changelog-observation.yaml", ClassLoaderResourceAccessor(), database)
          .update(Contexts())
      }
    }
  }

  private val jdbcClient by lazy { JdbcClient.create(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)) }

  private var nextGbifId = 1L

  @BeforeEach
  fun emptyTables() {
    jdbcClient.sql("TRUNCATE observation, observation_media").update()
  }

  private fun insertPhotos(taxonId: String, vararg licenses: String, speciesTaxonId: String? = null, type: String = "STILL_IMAGE") {
    val gbifId = nextGbifId++
    val id = jdbcClient.sql(
      "INSERT INTO observation (taxon_id, species_taxon_id, gbif_id, event_date) VALUES (:taxon, :species, :gbif, '2024-05-01') RETURNING id",
    ).param("taxon", taxonId).param("species", speciesTaxonId).param("gbif", gbifId).query(Long::class.java).single()
    licenses.forEachIndexed { index, license ->
      jdbcClient.sql(
        "INSERT INTO observation_media (observation_id, type, url, license_type, license_rights_holder) " +
          "VALUES (:observation, :type, :url, :license, 'Jane Doe')",
      ).param("observation", id).param("type", type).param("url", "https://example.org/$gbifId-$index-$license.jpg")
        .param("license", license).update()
    }
  }

  private fun draw(count: Int, adapter: RandomPhotosPersistenceAdapter = RandomPhotosPersistenceAdapter(jdbcClient)): List<SpeciesPhoto> =
    runBlocking { (adapter.findRandomSpeciesPhotos(count) as Either.Right).value }

  @Test
  fun `only displayable photos are drawn`() {
    mapOf("RESERVED" to "ALL_RIGHTS_RESERVED", "ND" to "NO_DERIVATIVES", "UNKNOWN" to "UNKNOWN")
      .forEach { (taxon, license) -> insertPhotos("FORBIDDEN-$taxon", license) }
    insertPhotos("VIDEO", "CC_BY", type = "MOVING_IMAGE")
    insertPhotos("OPEN-AFTER-FORBIDDEN", "UNKNOWN", "CC0")
    mapOf("BY" to "CC_BY", "BY-NC" to "CC_BY_NC", "BY-SA" to "CC_BY_SA").forEach { (taxon, license) -> insertPhotos("OPEN-$taxon", license) }

    val drawn = draw(20)

    assertThat(drawn.map { it.speciesId.value }.toSet())
      .isEqualTo(setOf("OPEN-AFTER-FORBIDDEN", "OPEN-BY", "OPEN-BY-NC", "OPEN-BY-SA"))
    assertThat(drawn.all { it.image.isReusableImage() }).isTrue()
    assertThat(drawn.single { it.speciesId.value == "OPEN-AFTER-FORBIDDEN" }.image.license.type.name).isEqualTo("CC0")
  }

  @Test
  fun `at most one photo per species, a variety counting for its species`() {
    repeat(10) { insertPhotos("SP1", "CC_BY", "CC_BY") }
    repeat(5) { insertPhotos("VAR1", "CC_BY", speciesTaxonId = "SP1") }
    repeat(5) { insertPhotos("SP2", "CC_BY") }

    val drawn = draw(20)

    assertThat(drawn.map { it.speciesId.value }.sorted()).isEqualTo(listOf("SP1", "SP2"))
  }

  @Test
  fun `the draw is bounded by the count and is random`() {
    (1..30).forEach { insertPhotos("MANY$it", "CC_BY") }

    val draws = List(5) { draw(8).map { it.speciesId.value } }

    draws.forEach { assertThat(it.toSet().size).isEqualTo(8) }
    assertThat(draws.map { it.toSet() }.toSet().size > 1).isTrue()
  }

  @Test
  fun `fewer photos are drawn when few species are stored`() {
    (1..3).forEach { insertPhotos("FEW$it", "CC_BY") }

    assertThat(draw(8).size).isEqualTo(3)
  }

  @Test
  fun `a sampled draw reads the table sample, and an empty sample falls back to the whole table`() {
    (1..30).forEach { insertPhotos("SAMPLED$it", "CC_BY") }
    jdbcClient.sql("ANALYZE observation").update()

    val wholeSample = RandomPhotosPersistenceAdapter(jdbcClient, sampleFrom = 1, sampledRows = 1_000_000)
    val emptySample = RandomPhotosPersistenceAdapter(jdbcClient, sampleFrom = 1, sampledRows = 0)

    assertThat(draw(8, wholeSample).map { it.speciesId.value }.toSet().size).isEqualTo(8)
    assertThat(draw(8, emptySample).map { it.speciesId.value }.toSet().size).isEqualTo(8)
  }
}
