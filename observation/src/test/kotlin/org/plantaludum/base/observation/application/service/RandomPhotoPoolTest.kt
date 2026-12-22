package org.plantaludum.base.observation.application.service

import arrow.core.Either
import arrow.core.raise.either
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.runBlocking
import org.plantaludum.base.observation.application.port.`in`.GetRandomImagesQuery
import org.plantaludum.base.observation.application.port.out.FindRandomPhotosPort
import org.plantaludum.base.observation.application.workflows.GetRandomImagesUseCase
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.SpeciesPhoto
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.application.error.ValidationApplicationError
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class RandomPhotoPoolTest {

  private class MutableClock(var now: Instant = Instant.parse("2026-12-21T10:00:00Z")) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
  }

  private class FakeRandomPhotos(var photos: List<SpeciesPhoto>) : FindRandomPhotosPort {
    var calls = 0
    var failing = false

    override suspend fun findRandomSpeciesPhotos(count: Int): Either<WorkflowError, List<SpeciesPhoto>> {
      calls++
      return if (failing) Either.Left(ServerError("database down")) else Either.Right(photos.take(count))
    }
  }

  private fun photo(species: String, index: Int = 0): SpeciesPhoto = either {
    SpeciesPhoto(
      speciesId = TaxonId.of(species),
      image = MediaItem.of(
        id = index.toLong(),
        taxonId = species,
        type = MediaType.STILL_IMAGE,
        url = "https://example.org/$species-$index.jpg",
        license = License(LicenseType.CC_BY, rightsHolder = "Jane Doe"),
      ),
    )
  }.getOrNull()!!

  private fun species(count: Int) = (1..count).map { photo("SP$it") }

  private fun RandomPhotoPool.drawn(count: Int): List<SpeciesPhoto> = runBlocking { (draw(count) as Either.Right).value }

  @Test
  fun `the pool is read once while it is fresh, and draws still differ`() {
    val source = FakeRandomPhotos(species(50))
    val clock = MutableClock()
    val pool = RandomPhotoPool(source, clock)

    val draws = List(5) {
      clock.now = clock.now.plus(Duration.ofMinutes(10))
      pool.drawn(8).map { it.speciesId.value }
    }

    assertThat(source.calls).isEqualTo(1)
    assertThat(draws.map { it.toSet() }.toSet().size > 1).isTrue()
  }

  @Test
  fun `the pool is rebuilt once it is one hour old`() {
    val source = FakeRandomPhotos(species(10))
    val clock = MutableClock()
    val pool = RandomPhotoPool(source, clock)

    pool.drawn(8)
    clock.now = clock.now.plus(Duration.ofMinutes(59))
    pool.drawn(8)
    assertThat(source.calls).isEqualTo(1)

    source.photos = listOf(photo("NEW"))
    clock.now = clock.now.plus(Duration.ofMinutes(1))
    assertThat(pool.drawn(8).map { it.speciesId.value }).isEqualTo(listOf("NEW"))
    assertThat(source.calls).isEqualTo(2)
  }

  @Test
  fun `a draw holds distinct species, at most the count asked, fewer when the pool holds fewer`() {
    val source = FakeRandomPhotos(listOf(photo("SP1", 1), photo("SP1", 2), photo("SP2"), photo("SP3")))
    val pool = RandomPhotoPool(source, MutableClock())

    repeat(10) {
      val drawn = pool.drawn(8)
      assertThat(drawn.map { it.speciesId.value }.sorted()).isEqualTo(listOf("SP1", "SP2", "SP3"))
    }
    assertThat(RandomPhotoPool(FakeRandomPhotos(species(30)), MutableClock()).drawn(8).map { it.speciesId }.toSet().size)
      .isEqualTo(8)
  }

  @Test
  fun `a failed rebuild keeps the previous pool, and fails without one`() {
    val source = FakeRandomPhotos(species(3))
    val clock = MutableClock()
    val pool = RandomPhotoPool(source, clock)
    pool.drawn(8)

    source.failing = true
    clock.now = clock.now.plus(Duration.ofHours(2))

    assertThat(pool.drawn(8).size).isEqualTo(3)
    assertThat(runBlocking { RandomPhotoPool(source, clock).draw(8) }.isLeft()).isTrue()
  }

  @Test
  fun `the query accepts a limit from 1 to 20, 8 by default`() {
    val useCase = GetRandomImagesUseCase(RandomPhotoPool(FakeRandomPhotos(species(30)), MutableClock()))
    fun images(query: GetRandomImagesQuery) = runBlocking { useCase.getRandomImages(query) }

    listOf(0, -1, 21).forEach { limit ->
      assertThat(images(GetRandomImagesQuery(limit)).leftOrNull() is ValidationApplicationError).isTrue()
    }
    assertThat(images(GetRandomImagesQuery()).getOrNull()!!.images.size).isEqualTo(8)
    assertThat(images(GetRandomImagesQuery(1)).getOrNull()!!.images.size).isEqualTo(1)
    assertThat(images(GetRandomImagesQuery(20)).getOrNull()!!.images.size).isEqualTo(20)
    assertThat(images(GetRandomImagesQuery(20)).getOrNull()!!.images.first().attributionText).isEqualTo("Jane Doe — CC_BY")
  }
}
