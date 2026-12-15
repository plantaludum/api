package org.plantaludum.base.observation.application.port.out

import java.nio.file.Path
import java.util.UUID

internal interface QuizArchiveWorkspacePort {
    fun target(lease: BatchLease): Path
    suspend fun find(lease: BatchLease): SavedQuizArchive?
    suspend fun remove(archive: SavedQuizArchive)
    suspend fun purge(mayRemove: suspend (UUID, Boolean) -> Boolean)
}
