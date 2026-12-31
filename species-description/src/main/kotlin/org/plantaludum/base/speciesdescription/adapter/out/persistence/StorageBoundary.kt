package org.plantaludum.base.speciesdescription.adapter.out.persistence

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.common.ext.withContextIO
import java.sql.SQLException

/**
 * Runs a blocking database call off the caller's thread and turns its failure into a Left. The
 * text of a database error can quote a stored value, so only its class and SQL state are kept.
 */
internal suspend fun <T> storage(what: String, call: () -> T): Either<DescriptionFailure, T> = withContextIO {
    try {
        call().right()
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        DescriptionFailure.Unavailable("$what failed: ${ex.describe()}").left()
    }
}

internal fun Throwable.describe(): String {
    val sqlState = generateSequence(this) { it.cause }.filterIsInstance<SQLException>().firstOrNull()?.sqlState
    return if (sqlState == null) javaClass.simpleName else "${javaClass.simpleName}, SQL state $sqlState"
}
