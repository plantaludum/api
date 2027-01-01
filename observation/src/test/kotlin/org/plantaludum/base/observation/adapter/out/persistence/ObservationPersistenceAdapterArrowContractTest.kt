package org.plantaludum.base.observation.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import liquibase.Contexts
import liquibase.Liquibase
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.resource.ClassLoaderResourceAccessor
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.base.observation.domain.displayImage
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.time.LocalDate
import java.time.LocalTime

// Boots a minimal local context instead of ObservationModuleConfig (in the config package) so
// this adapter-package test doesn't cross the "adapter must not depend on config" ArchUnit boundary.
@Configuration
@EnableAutoConfiguration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.observation.adapter.out.persistence"])
internal class TestPersistenceConfig {
  @Bean
  fun observationPersistenceAdapter(
    observationRepository: ObservationRepository, jdbcClient: JdbcClient, manager: PlatformTransactionManager,
  ): ObservationPersistenceAdapter = ObservationPersistenceAdapter(observationRepository, jdbcClient, manager)

  @Bean
  fun mediaRefreshStateAdapter(
    taxonMediaRefreshRepository: TaxonMediaRefreshRepository,
    jdbcClient: JdbcClient,
  ): MediaRefreshStateAdapter = MediaRefreshStateAdapter(taxonMediaRefreshRepository, jdbcClient)
}

@Testcontainers
@SpringBootTest(classes = [TestPersistenceConfig::class])
class ObservationPersistenceAdapterArrowContractTest {

  companion object {
    // JUnit builds one instance per test, so the counter lives with the shared container.
    private val nextGbifId = java.util.concurrent.atomic.AtomicLong(880_000_000L)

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
    // step, not a runtime autoconfiguration). Run the observation changelog directly against
    // the container before the Spring context boots.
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

  @Autowired
  private lateinit var observationPersistenceAdapter: ObservationPersistenceAdapter

  @Autowired
  private lateinit var mediaRefreshStateAdapter: MediaRefreshStateAdapter

  @Autowired
  private lateinit var jdbcClient: JdbcClient

  private fun observationFixture(gbifId: Long, taxonId: String = "1", speciesTaxonId: String? = null) = either {
    CachedObservation.of(
      id = 0L,
      taxonId = taxonId,
      speciesTaxonId = speciesTaxonId,
      gbifRef = GbifReference.of(gbifId),
      eventDate = LocalDate.of(2024, 5, 1),
      recordedBy = "jdoe",
      location = Location(decimalLatitude = 48.85, decimalLongitude = 2.35, countryCode = "FR"),
      media = listOf(
        MediaItem.of(
          id = 0L,
          taxonId = taxonId,
          type = MediaType.STILL_IMAGE,
          url = "https://example.org/$gbifId.jpg",
          license = License(type = LicenseType.CC_BY, rightsHolder = "asmith"),
        ),
        MediaItem.of(
          id = 0L,
          taxonId = taxonId,
          type = MediaType.STILL_IMAGE,
          url = "https://example.org/$gbifId-2.jpg",
          license = License(type = LicenseType.ALL_RIGHTS_RESERVED),
        ),
      ),
    )
  }.getOrNull()!!

  @Test
  fun `saves observations and finds them by gbifId and taxonId`() {
    runBlocking {
      val gbifId = 9001L
      val observation = observationFixture(gbifId = gbifId, taxonId = "501")

      val saved = observationPersistenceAdapter.saveAll(listOf(observation))
      assertThat(saved.isRight()).isTrue()
      val savedObservation = (saved as Either.Right).value.first()
      assertThat(savedObservation.media).hasSize(2)

      val byGbifId = observationPersistenceAdapter.findByGbifId(gbifId)
      assertThat(byGbifId.isRight()).isTrue()
      assertThat((byGbifId as Either.Right).value?.id?.value).isEqualTo(savedObservation.id.value)

      val byTaxonId = (observationPersistenceAdapter.findDisplayCandidates(listOf("501"), perTaxon = 3) as Either.Right).value
      assertThat(byTaxonId.getValue("501")).hasSize(1)
      assertThat((observationPersistenceAdapter.findByGbifIds(listOf(gbifId, 1L)) as Either.Right).value).hasSize(1)
    }
  }

  @Test
  fun `findImagesByTaxonId filters to reusable licenses only when requested`() {
    runBlocking {
      val taxonId = "502"
      observationPersistenceAdapter.saveAll(listOf(observationFixture(gbifId = 9002L, taxonId = taxonId)))

      val reusableOnly = observationPersistenceAdapter.findImagesByTaxonId(taxonId, limit = 10, reuse = MediaReusePolicy.REUSABLE_ONLY)
      assertThat(reusableOnly.isRight()).isTrue()
      assertThat((reusableOnly as Either.Right).value).hasSize(1)

      val any = observationPersistenceAdapter.findImagesByTaxonId(taxonId, limit = 10, reuse = MediaReusePolicy.ANY)
      assertThat(any.isRight()).isTrue()
      assertThat((any as Either.Right).value).hasSize(2)
    }
  }

  @Test
  fun `findByGbifId returns null for an unknown gbifId`() {
    runBlocking {
      val result = observationPersistenceAdapter.findByGbifId(Long.MAX_VALUE)
      assertThat(result.isRight()).isTrue()
      assertThat((result as Either.Right).value).isNull()
    }
  }

  @Test
  fun `a legacy fill based on a stale read cannot replace newer media`() = runBlocking {
    val gbifId = 9190L
    val before = requireNotNull(observationPersistenceAdapter.saveAll(listOf(observationFixture(gbifId, "503"))).getOrNull()).single()
    val laterUrl = "https://example.test/added-by-a-concurrent-writer.jpg"
    jdbcClient.sql(
      """
      INSERT INTO observation_media(observation_id, type, url, license_type, license_rights_holder)
      VALUES (:id,'STILL_IMAGE',:url,'CC_BY','Later writer')
      """.trimIndent(),
    ).param("id", before.id.value).param("url", laterUrl).update()
    val stale = before.withMedia(before.reusableImages())
    assertThat(observationPersistenceAdapter.refreshIfUnchanged(before, stale).getOrNull()).isEqualTo(false)
    val stored = requireNotNull(observationPersistenceAdapter.findByGbifId(gbifId).getOrNull())
    assertThat(stored.media.first { it.url.value == laterUrl }.license.rightsHolder).isEqualTo("Later writer")
  }

  @Test
  fun `a refresh waits for an import that is prohibiting a media and never writes it back`() = runBlocking {
    val gbifId = 9191L
    val before = requireNotNull(observationPersistenceAdapter.saveAll(listOf(observationFixture(gbifId, "504"))).getOrNull()).single()
    val forbidden = "https://example.org/$gbifId.jpg"
    DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { importer ->
      importer.autoCommit = false
      importer.createStatement().use {
        it.execute("SELECT pg_advisory_xact_lock(-1 - ($gbifId % 256))")
        it.execute("INSERT INTO observation_media_permanent_denial(gbif_id,url) VALUES ($gbifId, '$forbidden')")
        it.execute("DELETE FROM observation_media WHERE url = '$forbidden'")
      }
      val refresh = async(Dispatchers.IO) { observationPersistenceAdapter.refreshIfUnchanged(before, before) }
      delay(1_500)
      importer.commit()
      refresh.await()
    }
    val stored = requireNotNull(observationPersistenceAdapter.findByGbifId(gbifId).getOrNull())
    assertThat(stored.media.map { it.url.value }).isEqualTo(listOf("https://example.org/$gbifId-2.jpg"))
  }

  @Test
  fun `a cached observation is retained but its only reusable photo is hidden after ND evidence`() = runBlocking {
    val gbifId = 9192L
    val before = requireNotNull(observationPersistenceAdapter.saveAll(listOf(observationFixture(gbifId, "NDFIX"))).getOrNull()).single()
    val type = requireNotNull(LicenseType.parse("CC BY-ND 4.0"))
    val corrected = before.withMedia(before.reusableImages().map { it.withLicense(License(type)) })
    assertThat(observationPersistenceAdapter.refreshIfUnchanged(before, corrected).getOrNull()).isEqualTo(true)
    assertThat(observationPersistenceAdapter.findByGbifId(gbifId).getOrNull()?.id?.value).isEqualTo(before.id.value)
    assertThat(observationPersistenceAdapter.findImagesByTaxonId("NDFIX", 5, MediaReusePolicy.REUSABLE_ONLY).getOrNull())
      .isEqualTo(emptyList())
    val hidden = requireNotNull(observationPersistenceAdapter.findByGbifId(gbifId).getOrNull())
    val second = observationFixture(gbifId + 100, "NDFIX").reusableImages().single().withLicense(License(type))
    assertThat(observationPersistenceAdapter.refreshIfUnchanged(hidden, hidden.withMedia(hidden.media + second)).getOrNull())
      .isEqualTo(true)
    val reloaded = requireNotNull(observationPersistenceAdapter.findByGbifId(gbifId).getOrNull())
    assertThat(reloaded.media.map { it.url.value }.toSet()).isEqualTo(setOf(corrected.media.single().url.value, second.url.value))
    assertThat(reloaded.reusableImages()).isEqualTo(emptyList())
  }

  @Test
  fun `refreshAll keeps the observation id and replaces its media rows`() {
    runBlocking {
      val gbifId = 9100L
      val taxonId = "503"
      val saved = (observationPersistenceAdapter.saveAll(listOf(observationFixture(gbifId, taxonId))) as Either.Right).value.first()

      val refreshedMedia = listOf(
        either {
          MediaItem.of(
            id = 0L,
            taxonId = taxonId,
            type = MediaType.STILL_IMAGE,
            url = "https://example.org/$gbifId.jpg",
            license = License(type = LicenseType.CC_BY_NC, rightsHolder = "new-holder"),
          )
        }.getOrNull()!!,
      )
      val result = observationPersistenceAdapter.refreshAll(listOf(saved.withMedia(refreshedMedia)))
      assertThat(result.isRight()).isTrue()

      val reread = (observationPersistenceAdapter.findByGbifId(gbifId) as Either.Right).value!!
      assertThat(reread.id.value).isEqualTo(saved.id.value)
      assertThat(reread.media).hasSize(1)
      assertThat(reread.media.first().license.type).isEqualTo(LicenseType.CC_BY_NC)
      assertThat(reread.media.first().license.rightsHolder).isEqualTo("new-holder")
    }
  }

  @Test
  fun `records and reads back the media refresh attempt state`() {
    runBlocking {
      val at = java.time.Instant.parse("2026-11-30T10:00:00Z")
      mediaRefreshStateAdapter.record("504", at, RefreshOutcome.NOTHING_AT_SOURCE, 0, 2)
        .onLeft { throw AssertionError("record failed: ${it.message}") }

      val attempt = mediaRefreshStateAdapter.find("504")
        .onLeft { throw AssertionError("find failed: ${it.message}") }
        .getOrNull()!!

      assertThat(attempt.at).isEqualTo(at)
      assertThat(attempt.outcome).isEqualTo(RefreshOutcome.NOTHING_AT_SOURCE)
    }
  }

  @Test
  fun `stores and reads back the occurrence detail`() {
    runBlocking {
      val gbifId = 9200L
      val base = observationFixture(gbifId, taxonId = "505")
      val detailed = base.withOccurrenceDetail(
        either {
          CachedObservation.of(
            id = 0L,
            taxonId = "505",
            gbifRef = GbifReference.of(gbifId, institutionCode = "iNaturalist", sourceUrl = "https://example.org/o/9200"),
            eventDate = LocalDate.of(2024, 5, 1),
            location = Location(locality = "Marroquina, 28030 Madrid, España"),
            media = base.media,
            eventTime = LocalTime.of(10, 59, 13),
          )
        }.getOrNull()!!,
      )
      observationPersistenceAdapter.saveAll(listOf(detailed)).onLeft { throw AssertionError(it.message) }

      val reread = (observationPersistenceAdapter.findByGbifId(gbifId) as Either.Right).value!!
      assertThat(reread.eventTime).isEqualTo(LocalTime.of(10, 59, 13))
      assertThat(reread.location.locality).isEqualTo("Marroquina, 28030 Madrid, España")
      assertThat(reread.location.countryCode).isEqualTo("FR")
      assertThat(reread.gbifRef.institutionCode).isEqualTo("iNaturalist")
      assertThat(reread.gbifRef.sourceUrl).isEqualTo("https://example.org/o/9200")
    }
  }

  @Test
  fun `stores the dataset once in the dictionary and reads its key back`() {
    runBlocking {
      val plantnet = "7a3679ef-5582-4aaa-81f0-8c2545cafc81"
      val other = "50c9509d-22c7-4a22-a47d-8c48425ef4a7"
      val observations = listOf(97001L to plantnet, 97002L to plantnet, 97003L to other).map { (gbifId, datasetKey) ->
        val base = observationFixture(gbifId, taxonId = "506")
        either { CachedObservation.of(0L, "506", gbifRef = GbifReference.of(gbifId, datasetKey), eventDate = base.eventDate, location = base.location, media = base.media) }.getOrNull()!!
      }
      observationPersistenceAdapter.saveAll(observations).onLeft { throw AssertionError(it.message) }

      val reread = (observationPersistenceAdapter.findByGbifIds(listOf(97001L, 97002L, 97003L)) as Either.Right).value
      assertThat(reread.associate { it.gbifRef.gbifId to it.gbifRef.datasetKey }).isEqualTo(mapOf(97001L to plantnet, 97002L to plantnet, 97003L to other))
      val rows = jdbcClient.sql("SELECT count(*) FROM gbif_observation_dataset WHERE dataset_key IN (:keys)")
        .param("keys", listOf(plantnet, other)).query(Int::class.java).single()
      assertThat(rows).isEqualTo(2)
    }
  }

  @Test
  fun `an observation without detail is stored with null columns`() {
    runBlocking {
      val gbifId = 9201L
      observationPersistenceAdapter.saveAll(listOf(observationFixture(gbifId, taxonId = "506"))).onLeft { throw AssertionError(it.message) }

      val reread = (observationPersistenceAdapter.findByGbifId(gbifId) as Either.Right).value!!
      assertThat(reread.eventTime).isNull()
      assertThat(reread.location.locality).isNull()
      assertThat(reread.gbifRef.institutionCode).isNull()
      assertThat(reread.gbifRef.sourceUrl).isNull()
    }
  }

  private fun withOnlyLockedMedia(observation: Observation): Observation = observation.withMedia(
    observation.media.map {
      either {
        MediaItem.of(id = 0L, taxonId = it.taxonId.value, type = MediaType.STILL_IMAGE, url = it.url.value, license = License(type = LicenseType.ALL_RIGHTS_RESERVED))
      }.getOrNull()!!
    },
  )

  private fun countByGbifId(gbifIds: List<Long>): Int = runBlocking {
    gbifIds.count { (observationPersistenceAdapter.findByGbifId(it) as Either.Right).value != null }
  }

  @Test
  fun `saveAll refuses a batch holding an observation without a displayable image and writes nothing`() {
    runBlocking {
      val usable = observationFixture(gbifId = 9300L, taxonId = "507")
      val locked = withOnlyLockedMedia(observationFixture(gbifId = 9301L, taxonId = "507"))

      val result = observationPersistenceAdapter.saveAll(listOf(usable, locked))

      assertThat(result.isLeft()).isTrue()
      assertThat(countByGbifId(listOf(9300L, 9301L))).isEqualTo(0)
    }
  }

  @Test
  fun `refreshAll refuses a rewrite that would leave an observation without a displayable image`() {
    runBlocking {
      val saved = (observationPersistenceAdapter.saveAll(listOf(observationFixture(9302L, "508"))) as Either.Right).value.first()

      val result = observationPersistenceAdapter.refreshAll(listOf(withOnlyLockedMedia(saved)))

      assertThat(result.isLeft()).isTrue()
      val reread = (observationPersistenceAdapter.findByGbifId(9302L) as Either.Right).value!!
      assertThat(reread.hasUsableMedia()).isTrue()
    }
  }

  @Test
  fun `a stored row without a displayable image stays readable and untouched`() {
    runBlocking {
      // Rows such as observation 201 predate the rule: they are read like any other row.
      val saved = (observationPersistenceAdapter.saveAll(listOf(observationFixture(9303L, "509"))) as Either.Right).value.first()
      jdbcClient.sql("update observation_media set license_type = 'ALL_RIGHTS_RESERVED' where observation_id = :id")
        .param("id", saved.id.value).update()

      val reread = (observationPersistenceAdapter.findByIds(listOf(saved.id.value)) as Either.Right).value.single()
      assertThat(reread.id.value).isEqualTo(saved.id.value)
      assertThat(reread.hasUsableMedia()).isEqualTo(false)
    }
  }

  /** Inserts [count] observations of [taxonId], each with one reusable image, in one statement. */
  private fun bulkInsert(taxonId: String, speciesTaxonId: String?, count: Int, firstGbifId: Long) {
    jdbcClient.sql(
      """
      WITH o AS (
        INSERT INTO observation (taxon_id, species_taxon_id, gbif_id, event_date)
        SELECT :taxonId, :speciesTaxonId, :first + n, DATE '2024-05-01' FROM generate_series(0, :count - 1) n
        RETURNING id, gbif_id
      )
      INSERT INTO observation_media (observation_id, type, url, license_type)
      SELECT id, 'STILL_IMAGE', 'https://example.org/' || gbif_id || '.jpg', 'CC_BY_SA' FROM o
      """.trimIndent()
    ).param("taxonId", taxonId).param("speciesTaxonId", speciesTaxonId).param("first", firstGbifId).param("count", count).update()
  }

  @Test
  fun `a taxon with 500 observations loads only the requested number`() {
    runBlocking {
      bulkInsert("BULK1", null, 500, 7_000_000L)

      val candidates = (observationPersistenceAdapter.findDisplayCandidates(listOf("BULK1"), perTaxon = 3) as Either.Right).value
      val images = (observationPersistenceAdapter.findImagesByTaxonId("BULK1", limit = 5, reuse = MediaReusePolicy.REUSABLE_ONLY) as Either.Right).value

      assertThat(candidates.getValue("BULK1")).hasSize(3)
      assertThat(candidates.getValue("BULK1").map { it.gbifRef.gbifId }).isEqualTo(listOf(7_000_000L, 7_000_001L, 7_000_002L))
      assertThat(images).hasSize(5)
      assertThat((observationPersistenceAdapter.countByTaxonId("BULK1") as Either.Right).value).isEqualTo(500)
    }
  }

  @Test
  fun `a species reads the observations of its infraspecific taxa, and the exact taxon reads its own`() {
    runBlocking {
      observationPersistenceAdapter.saveAll(listOf(observationFixture(9400L, taxonId = "SPX")))
      observationPersistenceAdapter.saveAll(listOf(observationFixture(9401L, taxonId = "VARX", speciesTaxonId = "SPX")))
      observationPersistenceAdapter.saveAll(listOf(observationFixture(9402L, taxonId = "SPX", speciesTaxonId = "SPX")))

      val candidates = (observationPersistenceAdapter.findDisplayCandidates(listOf("SPX", "VARX", "NONE"), perTaxon = 10) as Either.Right).value

      assertThat(candidates.getValue("SPX").map { it.gbifRef.gbifId }).isEqualTo(listOf(9400L, 9401L, 9402L))
      assertThat(candidates.getValue("VARX").map { it.gbifRef.gbifId }).isEqualTo(listOf(9401L))
      assertThat(candidates.getValue("NONE")).isEmpty()
      assertThat((observationPersistenceAdapter.countByTaxonId("SPX") as Either.Right).value).isEqualTo(3)
      val variety = (observationPersistenceAdapter.findByGbifId(9401L) as Either.Right).value!!
      assertThat(variety.speciesTaxonId?.value).isEqualTo("SPX")
    }
  }

  @Test
  fun `the five Creative Commons media licences are displayable, all-rights-reserved is not`() {
    runBlocking {
      val reusable = listOf(LicenseType.CC0, LicenseType.CC_BY, LicenseType.CC_BY_NC, LicenseType.CC_BY_SA, LicenseType.CC_BY_NC_SA)
      (reusable + LicenseType.ALL_RIGHTS_RESERVED).forEachIndexed { index, licence ->
        val gbifId = 9500L + index
        val saved = (observationPersistenceAdapter.saveAll(listOf(observationFixture(gbifId, taxonId = "LIC$index"))) as Either.Right).value.single()
        jdbcClient.sql("update observation_media set license_type = :licence where observation_id = :id")
          .param("licence", licence.name).param("id", saved.id.value).update()
      }

      val candidates = (observationPersistenceAdapter.findDisplayCandidates((0..5).map { "LIC$it" }, perTaxon = 1) as Either.Right).value

      assertThat((0..4).all { candidates.getValue("LIC$it").size == 1 }).isTrue()
      assertThat(candidates.getValue("LIC5")).isEmpty()
    }
  }

  /** One stored observation with one image under [license]; returns the observation id. */
  private fun insertPhoto(taxonId: String, speciesTaxonId: String? = null, license: String = "CC_BY"): Long {
    val gbifId = nextGbifId.getAndIncrement()
    val id = jdbcClient.sql(
      "INSERT INTO observation (taxon_id, species_taxon_id, gbif_id, event_date, institution_code) " +
        "VALUES (:taxon, :species, :gbif, '2024-05-01', 'iNaturalist') RETURNING id",
    ).param("taxon", taxonId).param("species", speciesTaxonId).param("gbif", gbifId).query(Long::class.java).single()
    jdbcClient.sql(
      "INSERT INTO observation_media (observation_id, type, url, license_type, license_rights_holder) " +
        "VALUES (:observation, 'STILL_IMAGE', :url, :license, 'Jane Doe')",
    ).param("observation", id).param("url", "https://example.org/$gbifId.jpg").param("license", license).update()
    return id
  }

  private fun draw(taxonId: String, perTaxon: Int, seen: List<Long> = emptyList()): List<Long> = runBlocking {
    (observationPersistenceAdapter.drawDisplayCandidates(listOf(taxonId), perTaxon, mapOf(taxonId to seen)) as Either.Right)
      .value.getValue(taxonId).map { it.id.value }
  }

  @Test
  fun `a draw gives different photos of the species, and two draws differ`() {
    val ids = List(200) { insertPhoto("DRAW-MANY") }

    val draws = List(5) { draw("DRAW-MANY", 6) }

    draws.forEach { drawn ->
      assertThat(drawn.size).isEqualTo(6)
      assertThat(drawn.toSet().size).isEqualTo(6)
      assertThat(ids.containsAll(drawn)).isTrue()
    }
    assertThat(draws.toSet().size > 1).isTrue()
    assertThat(draws.any { it != ids.take(6) }).isTrue()
  }

  @Test
  fun `a species with fewer photos than asked gives them all, and one without a photo gives none`() {
    val ids = List(2) { insertPhoto("DRAW-FEW") }

    assertThat(draw("DRAW-FEW", 6).toSet()).isEqualTo(ids.toSet())
    assertThat(draw("DRAW-NONE", 6)).isEmpty()
    assertThat(draw("DRAW-FEW", 0)).isEmpty()
  }

  @Test
  fun `photos never seen are served before the seen ones`() {
    val ids = List(20) { insertPhoto("DRAW-SEEN") }
    val seen = ids.take(10)

    repeat(5) {
      val drawn = draw("DRAW-SEEN", 6, seen)
      assertThat(drawn.size).isEqualTo(6)
      assertThat(drawn.none { it in seen }).isTrue()
    }
  }

  @Test
  fun `too few new photos are completed with the seen ones, the oldest seen first`() {
    val ids = List(8) { insertPhoto("DRAW-SHORT") }
    val fresh = ids.take(2)
    val seen = ids.drop(2).reversed()

    val drawn = draw("DRAW-SHORT", 4, seen)

    assertThat(drawn.take(2).toSet()).isEqualTo(fresh.toSet())
    assertThat(drawn.drop(2)).isEqualTo(seen.take(2))
  }

  @Test
  fun `when every photo was seen the ones seen the longest ago come back, a photo seen twice at its latest rank`() {
    val (a, b, c, d) = List(4) { insertPhoto("DRAW-ALL-SEEN") }

    assertThat(draw("DRAW-ALL-SEEN", 2, listOf(c, a, d, b))).isEqualTo(listOf(c, a))
    assertThat(draw("DRAW-ALL-SEEN", 3, listOf(c, a, d, b, c))).isEqualTo(listOf(a, d, b))
    assertThat(draw("DRAW-ALL-SEEN", 6, listOf(c, a, d, b))).isEqualTo(listOf(c, a, d, b))
  }

  @Test
  fun `a seen id that is unknown or belongs to another species is ignored`() {
    val own = insertPhoto("DRAW-OWN")
    val foreign = insertPhoto("DRAW-FOREIGN")

    assertThat(draw("DRAW-OWN", 6, listOf(999_999_999L, foreign, own))).isEqualTo(listOf(own))
    assertThat(draw("DRAW-FOREIGN", 6, emptyList())).isEqualTo(listOf(foreign))
  }

  @Test
  fun `a photo under a forbidden licence is never drawn, even when it was seen and is the only one`() {
    val reserved = insertPhoto("DRAW-LICENCE", license = "ALL_RIGHTS_RESERVED")
    val noDerivatives = insertPhoto("DRAW-LICENCE", license = "NO_DERIVATIVES")
    val unknown = insertPhoto("DRAW-LICENCE", license = "UNKNOWN")
    val open = insertPhoto("DRAW-LICENCE", license = "CC0")

    repeat(5) { assertThat(draw("DRAW-LICENCE", 6)).isEqualTo(listOf(open)) }
    assertThat(draw("DRAW-LICENCE", 6, listOf(reserved, noDerivatives, unknown, open))).isEqualTo(listOf(open))

    val onlyForbidden = insertPhoto("DRAW-FORBIDDEN", license = "ALL_RIGHTS_RESERVED")
    assertThat(draw("DRAW-FORBIDDEN", 6, listOf(onlyForbidden))).isEmpty()
  }

  @Test
  fun `a photo of a variety counts for its species, once`() {
    val ofSpecies = insertPhoto("DRAW-SPECIES", speciesTaxonId = "DRAW-SPECIES")
    val ofVariety = insertPhoto("DRAW-VARIETY", speciesTaxonId = "DRAW-SPECIES")

    val drawn = draw("DRAW-SPECIES", 6)
    assertThat(drawn.size).isEqualTo(2)
    assertThat(drawn.toSet()).isEqualTo(setOf(ofSpecies, ofVariety))
    assertThat(draw("DRAW-VARIETY", 6)).isEqualTo(listOf(ofVariety))
    assertThat(draw("DRAW-SPECIES", 6, listOf(ofSpecies, ofVariety))).isEqualTo(listOf(ofSpecies, ofVariety))
  }

  @Test
  fun `several species are drawn in one call, each with its own seen photos`() {
    val first = List(3) { insertPhoto("DRAW-BATCH-1") }
    val second = List(3) { insertPhoto("DRAW-BATCH-2") }

    val drawn = runBlocking {
      observationPersistenceAdapter.drawDisplayCandidates(
        listOf("DRAW-BATCH-1", "DRAW-BATCH-2", "DRAW-BATCH-3"), 2, mapOf("DRAW-BATCH-1" to first.take(2), "DRAW-BATCH-2" to first),
      )
    }.getOrNull()!!.mapValues { (_, observations) -> observations.map { it.id.value } }

    assertThat(drawn.getValue("DRAW-BATCH-1")).isEqualTo(listOf(first[2], first[0]))
    assertThat(second.containsAll(drawn.getValue("DRAW-BATCH-2"))).isTrue()
    assertThat(drawn.getValue("DRAW-BATCH-2").size).isEqualTo(2)
    assertThat(drawn.getValue("DRAW-BATCH-3")).isEmpty()
  }

  /** One stored observation of [date] with one image per licence of [licenses], in this order; returns its id. */
  private fun insertDated(taxonId: String, date: String, speciesTaxonId: String? = null, licenses: List<String> = listOf("CC_BY")): Long {
    val gbifId = nextGbifId.getAndIncrement()
    val id = jdbcClient.sql(
      "INSERT INTO observation (taxon_id, species_taxon_id, gbif_id, event_date) VALUES (:taxon, :species, :gbif, :date::date) RETURNING id",
    ).param("taxon", taxonId).param("species", speciesTaxonId).param("gbif", gbifId).param("date", date).query(Long::class.java).single()
    licenses.forEachIndexed { index, license ->
      jdbcClient.sql(
        "INSERT INTO observation_media (observation_id, type, url, license_type, license_rights_holder) " +
          "VALUES (:observation, 'STILL_IMAGE', :url, :license, 'Jane Doe')",
      ).param("observation", id).param("url", "https://example.org/$gbifId-$index.jpg").param("license", license).update()
    }
    return id
  }

  private fun photosPage(taxonId: String, page: Int = 0, size: Int = 20) = runBlocking {
    (observationPersistenceAdapter.findDisplayablePage(taxonId, PageQuery(page, size)) as Either.Right).value
  }

  @Test
  fun `the photos of a taxon are its displayable observations, the most recent first then the highest id, the same at each read`() {
    val old = insertDated("PAGE-ORDER", "2020-03-01")
    val sameDayFirst = insertDated("PAGE-ORDER", "2024-06-10")
    val sameDaySecond = insertDated("PAGE-ORDER", "2024-06-10")
    val recent = insertDated("PAGE-ORDER", "2025-01-05")
    insertDated("PAGE-ORDER", "2026-01-01", licenses = listOf("ALL_RIGHTS_RESERVED", "NO_DERIVATIVES"))

    val first = photosPage("PAGE-ORDER")
    val second = photosPage("PAGE-ORDER")

    assertThat(first.items.map { it.id.value }).isEqualTo(listOf(recent, sameDaySecond, sameDayFirst, old))
    assertThat(first.totalElements).isEqualTo(4L)
    assertThat(second.items.map { it.id.value }).isEqualTo(first.items.map { it.id.value })
  }

  @Test
  fun `an observation with several photos is one item, shown with its reusable image of lowest id`() {
    val id = insertDated("PAGE-MEDIA", "2024-06-10", licenses = listOf("ALL_RIGHTS_RESERVED", "CC_BY_NC", "CC0"))
    val reusableMediaIds = jdbcClient
      .sql("SELECT id FROM observation_media WHERE observation_id = :id AND license_type <> 'ALL_RIGHTS_RESERVED' ORDER BY id")
      .param("id", id).query(Long::class.java).list()

    val page = photosPage("PAGE-MEDIA")

    assertThat(page.items.map { it.id.value }).isEqualTo(listOf(id))
    assertThat(page.totalElements).isEqualTo(1L)
    val image = page.items.single().displayImage()!!
    assertThat(image.id).isEqualTo(reusableMediaIds.first())
    assertThat(image.license.type).isEqualTo(LicenseType.CC_BY_NC)
  }

  @Test
  fun `the photos of a variety count for its species, and an unknown taxon has an empty page`() {
    val ofSpecies = insertDated("PAGE-SPECIES", "2024-05-01", speciesTaxonId = "PAGE-SPECIES")
    val ofVariety = insertDated("PAGE-VARIETY", "2024-05-02", speciesTaxonId = "PAGE-SPECIES")

    assertThat(photosPage("PAGE-SPECIES").items.map { it.id.value }).isEqualTo(listOf(ofVariety, ofSpecies))
    assertThat(photosPage("PAGE-SPECIES").totalElements).isEqualTo(2L)
    assertThat(photosPage("PAGE-VARIETY").items.map { it.id.value }).isEqualTo(listOf(ofVariety))
    val unknown = photosPage("PAGE-NONE")
    assertThat(unknown.items).isEmpty()
    assertThat(unknown.totalElements).isEqualTo(0L)
    assertThat(unknown.totalPages).isEqualTo(0)
  }

  @Test
  fun `the photos of a taxon are cut in pages that keep the total, also after the last page`() {
    val ids = (1..5).map { insertDated("PAGE-CUT", "2024-05-0$it") }.reversed()

    val first = photosPage("PAGE-CUT", page = 0, size = 2)
    val last = photosPage("PAGE-CUT", page = 2, size = 2)
    val after = photosPage("PAGE-CUT", page = 3, size = 2)
    val clamped = photosPage("PAGE-CUT", page = -1, size = 500)

    assertThat(first.items.map { it.id.value }).isEqualTo(ids.take(2))
    assertThat(first.totalElements).isEqualTo(5L)
    assertThat(first.totalPages).isEqualTo(3)
    assertThat(last.items.map { it.id.value }).isEqualTo(ids.drop(4))
    assertThat(after.items).isEmpty()
    assertThat(after.totalElements).isEqualTo(5L)
    assertThat(clamped.page).isEqualTo(0)
    assertThat(clamped.size).isEqualTo(100)
    assertThat(clamped.items.map { it.id.value }).isEqualTo(ids)
  }
}
