package org.plantaludum.base.observation.adapter.out.gbif

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class PacedGbifOccurrenceClientTest {

    /** A fake clock: pausing moves it forward, and each GBIF call lasts [callMillis]. */
    private class FakeTime(private val callMillis: Long = 100) {
        var now = 0L
        val pauses = mutableListOf<Long>()
        val starts = mutableListOf<Long>()
        val active = AtomicInteger(0)
        var maxActive = 0

        fun delegate(result: Either<WorkflowError, List<Observation>> = Either.Right(emptyList())) =
            object : GbifOccurrenceClientPort {
                override suspend fun fetchObservations(taxonId: String, limit: Int, offset: Int): Either<WorkflowError, List<Observation>> {
                    maxActive = maxOf(maxActive, active.incrementAndGet())
                    starts += now
                    kotlinx.coroutines.yield()
                    now += callMillis
                    active.decrementAndGet()
                    return result
                }
            }

        fun client(delegate: GbifOccurrenceClientPort, minInterval: Long = 350) =
            PacedGbifOccurrenceClient(delegate, Duration.ofMillis(minInterval), now = { now }, pause = { pauses += it; now += it })
    }

    @Test
    fun `the first call does not wait`() {
      runBlocking {
          val time = FakeTime()
          time.client(time.delegate()).fetchObservations("1", 20)
          assertThat(time.pauses).isEqualTo(emptyList())
      }
    }

    @Test
    fun `two calls are spaced by at least the minimum interval`() {
      runBlocking {
          val time = FakeTime(callMillis = 100)
          val client = time.client(time.delegate())

          client.fetchObservations("1", 20)
          client.fetchObservations("2", 20)

          assertThat(time.pauses).containsExactly(350L)
          assertThat(time.starts[1] - (time.starts[0] + 100) >= 350).isTrue()
      }
    }

    @Test
    fun `concurrent callers run one at a time`() {
      runBlocking {
          val time = FakeTime()
          val client = time.client(time.delegate())

          coroutineScope { (1..5).map { async { client.fetchObservations("$it", 20) } }.awaitAll() }

          assertThat(time.maxActive).isEqualTo(1)
          assertThat(time.pauses.size).isEqualTo(4)
      }
    }

    @Test
    fun `an error is returned as is and still paces the next call`() {
      runBlocking {
          val time = FakeTime()
          val client = time.client(time.delegate(Either.Left(ServerError("down"))))

          val first = client.fetchObservations("1", 20)
          client.fetchObservations("2", 20)

          assertThat(first.isLeft()).isTrue()
          assertThat(time.pauses).containsExactly(350L)
      }
    }

    @Test
    fun `a zero interval never pauses`() {
      runBlocking {
          val time = FakeTime()
          val client = time.client(time.delegate(), minInterval = 0)
          repeat(3) { client.fetchObservations("1", 20) }
          assertThat(time.pauses).isEqualTo(emptyList())
      }
    }
}
