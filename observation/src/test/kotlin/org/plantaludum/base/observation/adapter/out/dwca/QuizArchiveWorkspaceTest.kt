package org.plantaludum.base.observation.adapter.out.dwca

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.UUID

class QuizArchiveWorkspaceTest {
    @TempDir
    lateinit var root: Path

    private fun archive(batch: UUID, ageHours: Long): Path {
        val directory = root.resolve(batch.toString()).resolve(UUID.randomUUID().toString())
        Files.createDirectories(directory)
        Files.write(directory.resolve("download.zip"), byteArrayOf(1))
        Files.setLastModifiedTime(directory, FileTime.from(Instant.now().minus(Duration.ofHours(ageHours))))
        return directory
    }

    @Test
    fun `an unreferenced archive is purged only after a day and a leased one is never purged`() {
        val workspace = QuizArchiveWorkspace(root)
        val orphan = archive(UUID.randomUUID(), ageHours = 25)
        val fresh = archive(UUID.randomUUID(), ageHours = 1)
        val leasedBatch = UUID.randomUUID()
        val leased = archive(leasedBatch, ageHours = 48)
        runBlocking { workspace.purge { batch, older -> if (batch == leasedBatch) false else older } }
        assertThat(Files.exists(orphan)).isEqualTo(false)
        assertThat(Files.exists(fresh)).isEqualTo(true)
        assertThat(Files.exists(leased)).isEqualTo(true)
    }

    @Test
    fun `a finished or long failed batch has its archive purged whatever its age`() {
        val workspace = QuizArchiveWorkspace(root)
        val done = UUID.randomUUID()
        val directory = archive(done, ageHours = 1)
        runBlocking { workspace.purge { batch, _ -> batch == done } }
        assertThat(Files.exists(directory)).isEqualTo(false)
    }
}
