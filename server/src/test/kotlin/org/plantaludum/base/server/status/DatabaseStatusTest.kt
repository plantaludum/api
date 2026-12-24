package org.plantaludum.base.server.status

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.CountDownLatch

class DatabaseStatusTest {

  private var now = 0L
  private var reads = 0
  private var failing = false

  private fun status(timeout: Duration = Duration.ofSeconds(2), read: () -> Unit = {}) = DatabaseStatus(
    read = {
      reads++
      if (failing) error("connection refused")
      read()
    },
    timeout = timeout,
    lifetime = Duration.ofSeconds(2),
    nanoTime = { now },
  )

  private fun advance(millis: Long) {
    now += Duration.ofMillis(millis).toNanos()
  }

  @Test
  fun `a result is reused for 2 seconds without a new read`() {
    val status = status()

    assertThat(status.answers()).isTrue()
    advance(1_999)
    assertThat(status.answers()).isTrue()
    assertThat(reads).isEqualTo(1)

    advance(1)
    assertThat(status.answers()).isTrue()
    assertThat(reads).isEqualTo(2)
  }

  @Test
  fun `a read that fails is reused too, then the database is read again`() {
    val status = status()
    failing = true

    assertThat(status.answers()).isFalse()
    failing = false
    advance(1_999)
    assertThat(status.answers()).isFalse()
    assertThat(reads).isEqualTo(1)

    advance(1)
    assertThat(status.answers()).isTrue()
  }

  @Test
  fun `a read that does not end within the timeout fails`() {
    val release = CountDownLatch(1)
    val status = status(timeout = Duration.ofMillis(50)) { release.await() }

    try {
      assertThat(status.answers()).isFalse()
    } finally {
      release.countDown()
    }
  }
}
