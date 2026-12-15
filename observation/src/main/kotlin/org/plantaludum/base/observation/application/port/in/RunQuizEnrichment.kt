package org.plantaludum.base.observation.application.port.`in`

internal fun interface RunQuizEnrichment {
    suspend fun processNext(): Boolean
}
