package org.plantaludum.base.observation.application.port.`in`

internal fun interface RunTaxonObservationsEnrichment {
    suspend fun processNext(): Boolean
}
