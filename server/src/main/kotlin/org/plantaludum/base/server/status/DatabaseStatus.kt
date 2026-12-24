package org.plantaludum.base.server.status

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.sql.DataSource

/**
 * Tells whether the database answers a minimal read within [timeout].
 *
 * A result is reused for [lifetime], so that the database gets at most one read per lifetime
 * whatever the request rate of the public status route. Callers that arrive during a read wait
 * for it and share its result.
 */
@Component
class DatabaseStatus internal constructor(
  private val read: () -> Unit,
  private val timeout: Duration = Duration.ofSeconds(2),
  private val lifetime: Duration = Duration.ofSeconds(2),
  private val nanoTime: () -> Long = System::nanoTime,
) {
  private class Result(val answers: Boolean, val at: Long)

  @Autowired
  constructor(dataSource: DataSource) : this(read = { dataSource.selectOne() })

  private val log = LoggerFactory.getLogger(javaClass)

  // The read runs on its own thread because neither the wait for a pooled connection nor a
  // socket that stays silent is bounded by the timeout of the statement. A thread that is stuck
  // is abandoned, so the pool is not fixed in size.
  private val reads = Executors.newCachedThreadPool { task ->
    Thread(task, "database-status").apply { isDaemon = true }
  }

  private var last: Result? = null

  @Synchronized
  fun answers(): Boolean {
    last?.let { if (nanoTime() - it.at < lifetime.toNanos()) return it.answers }
    val answers = readWithinTimeout()
    last = Result(answers, nanoTime())
    return answers
  }

  private fun readWithinTimeout(): Boolean {
    val pending = reads.submit(read)
    return try {
      pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
      true
    } catch (e: TimeoutException) {
      pending.cancel(true)
      log.warn("The database did not answer the status read within {}", timeout)
      false
    } catch (e: ExecutionException) {
      log.warn("The status read of the database failed: {}", e.cause?.toString())
      false
    } catch (e: InterruptedException) {
      pending.cancel(true)
      Thread.currentThread().interrupt()
      false
    }
  }
}

private fun DataSource.selectOne() {
  connection.use { connection ->
    connection.createStatement().use { statement ->
      statement.queryTimeout = 2
      statement.execute("SELECT 1")
    }
  }
}
