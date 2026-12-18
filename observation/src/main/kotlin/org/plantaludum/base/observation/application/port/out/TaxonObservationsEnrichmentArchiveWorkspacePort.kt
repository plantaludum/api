package org.plantaludum.base.observation.application.port.out

import java.nio.file.Path
import java.util.UUID

internal interface TaxonObservationsEnrichmentArchiveWorkspacePort {
    fun target(lease: BatchLease): Path
    suspend fun find(lease: BatchLease): SavedTaxonObservationsEnrichmentArchive?
    suspend fun remove(archive: SavedTaxonObservationsEnrichmentArchive)
    suspend fun purge(mayRemove: suspend (UUID, Boolean) -> Boolean)
}
