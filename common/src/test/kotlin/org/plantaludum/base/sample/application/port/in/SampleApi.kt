package org.plantaludum.base.sample.application.port.`in`

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.structuredLogger

sealed interface SampleError {
  data class NotFound(val id: String) : SampleError
}

/** A module API shaped like the real ones, placed in a module package for the registry tests. */
interface SampleApi {
  suspend fun suspending(value: String): Either<SampleError, String>
  suspend fun immediate(value: String): Either<SampleError, String>
  suspend fun refusing(): Either<SampleError, String>
  suspend fun throwingAfterSuspension(): Either<SampleError, String>
  suspend fun throwingAtOnce(): Either<SampleError, String>
  suspend fun throwingChecked(): Either<SampleError, String>
  suspend fun waiting(): Either<SampleError, String>
  suspend fun defaulted(): Either<SampleError, String> = "default".right()
}

class SampleApiImpl : SampleApi {
  val log = structuredLogger(SampleApiImpl::class)
  val unchecked = IllegalStateException("at once")
  val waitingStarted = CompletableDeferred<Unit>()

  override suspend fun suspending(value: String): Either<SampleError, String> {
    log.info { "before" }
    delay(5)
    withContextIO { log.info { "on io" } }
    return "$value!".right()
  }

  override suspend fun immediate(value: String) = "$value!".right()

  override suspend fun refusing() = SampleError.NotFound("secret-id").left()

  override suspend fun throwingAfterSuspension(): Either<SampleError, String> {
    delay(5)
    throw IllegalArgumentException("late")
  }

  override suspend fun throwingAtOnce(): Either<SampleError, String> = throw unchecked

  override suspend fun throwingChecked(): Either<SampleError, String> = throw IOException("disk")

  override suspend fun waiting(): Either<SampleError, String> {
    waitingStarted.complete(Unit)
    delay(60_000)
    return "never".right()
  }
}
