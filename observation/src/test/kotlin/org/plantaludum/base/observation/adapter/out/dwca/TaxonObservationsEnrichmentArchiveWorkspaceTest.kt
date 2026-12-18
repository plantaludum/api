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

class TaxonObservationsEnrichmentArchiveWorkspaceTest {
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
        val workspace = TaxonObservationsEnrichmentArchiveWorkspace(root)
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
        val workspace = TaxonObservationsEnrichmentArchiveWorkspace(root)
        val done = UUID.randomUUID()
        val directory = archive(done, ageHours = 1)
        runBlocking { workspace.purge { batch, _ -> batch == done } }
        assertThat(Files.exists(directory)).isEqualTo(false)
    }

    @Test
    fun `an earlier archive is copied when it cannot be linked`() {
        val workspace = TaxonObservationsEnrichmentArchiveWorkspace(root)
        val batch = UUID.randomUUID()
        val earlier = archive(batch, ageHours = 1)
        val sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1)))
        val lease = org.plantaludum.base.observation.application.port.out.BatchLease(
            batch, UUID.randomUUID(), org.plantaludum.base.observation.application.port.out.BatchState.IMPORTING, listOf("SP"),
            Instant.now(), Instant.now(), "f", 1_000, "K", null, 0, null, null, null, sha,
        )
        Files.createDirectories(workspace.target(lease).parent)
        Files.write(workspace.target(lease), byteArrayOf(9))
        val found = runBlocking { workspace.find(lease) }
        assertThat(found?.sha256).isEqualTo(sha)
        assertThat(Files.readAllBytes(workspace.target(lease)).toList()).isEqualTo(listOf<Byte>(1))
        assertThat(Files.exists(earlier.resolve("download.zip"))).isEqualTo(true)
    }
}
