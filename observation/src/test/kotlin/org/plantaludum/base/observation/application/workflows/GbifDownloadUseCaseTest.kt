package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.`in`.RequestGbifDownloadCommand
import org.plantaludum.base.observation.application.port.`in`.SaveGbifDownloadCommand
import org.plantaludum.base.observation.application.port.out.GbifDownloadPort
import org.plantaludum.base.observation.application.port.out.GbifDownloadStatus
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceFilter
import org.plantaludum.common.workflow.WorkflowError
import java.nio.file.Path

class GbifDownloadUseCaseTest {

  private class FakeDownloads(private val count: Long, private val status: String = "SUCCEEDED") : GbifDownloadPort {
    val requested = mutableListOf<GbifOccurrenceFilter>()
    val saved = mutableListOf<Path>()
    override suspend fun count(filter: GbifOccurrenceFilter): Either<WorkflowError, Long> = Either.Right(count)
    override suspend fun request(filter: GbifOccurrenceFilter): Either<WorkflowError, String> { requested += filter; return Either.Right("K1") }
    override suspend fun status(key: String): Either<WorkflowError, GbifDownloadStatus> =
      Either.Right(GbifDownloadStatus(key, status, 10, 100, "https://example.org/$key.zip", null))
    override suspend fun save(url: String, target: Path): Either<WorkflowError, Long> { saved.add(target); return Either.Right(100) }
    override fun predicate(filter: GbifOccurrenceFilter) = "{}"
  }

  private val filter = GbifOccurrenceFilter("dataset", "P", "col", listOf("CC0_1_0"))

  @Test
  fun `a request above the maximum is refused before GBIF is asked, unless forced`() {
    val downloads = FakeDownloads(count = 3_000_001)
    val useCase = GbifDownloadUseCase(downloads, filter, maxRecords = 3_000_000)

    val refused = runBlocking { useCase.request(RequestGbifDownloadCommand()) }
    assertThat(refused.leftOrNull()!!.message).contains("3000000")
    assertThat(downloads.requested.size).isEqualTo(0)

    val forced = runBlocking { useCase.request(RequestGbifDownloadCommand(force = true)) }
    assertThat(forced.getOrNull()!!.key).isEqualTo("K1")
  }

  @Test
  fun `a request under the maximum is sent`() {
    val downloads = FakeDownloads(count = 2_592_699)

    val event = runBlocking { GbifDownloadUseCase(downloads, filter, maxRecords = 3_000_000).request(RequestGbifDownloadCommand()) }.getOrNull()!!

    assertThat(event.count).isEqualTo(2_592_699L)
    assertThat(downloads.requested.single()).isEqualTo(filter)
  }

  @Test
  fun `only a succeeded download is saved, under its key`() {
    val running = GbifDownloadUseCase(FakeDownloads(1, status = "RUNNING"), filter, 10)
    assertThat(runBlocking { running.save(SaveGbifDownloadCommand("K1", "/tmp/out")) }.isLeft()).isEqualTo(true)

    val downloads = FakeDownloads(1)
    val saved = runBlocking { GbifDownloadUseCase(downloads, filter, 10).save(SaveGbifDownloadCommand("K1", "/tmp/out")) }.getOrNull()!!
    assertThat(saved.path).isEqualTo("/tmp/out/K1.zip")
  }
}
