package org.plantaludum.base.observation.adapter.out.dwca

import org.plantaludum.base.observation.application.port.out.BatchLease
import org.plantaludum.base.observation.application.port.out.TaxonObservationsEnrichmentArchiveWorkspacePort
import org.plantaludum.base.observation.application.port.out.SavedTaxonObservationsEnrichmentArchive
import org.plantaludum.common.ext.withContextIO
import java.io.OutputStream
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import java.time.Instant
import java.time.Duration

/**
 * Archives live under `batch/lease token/` so that a holder that lost its lease cannot overwrite the
 * file of its successor. A successor reuses an earlier file only when its fingerprint matches.
 */
internal class TaxonObservationsEnrichmentArchiveWorkspace(private val root: Path) : TaxonObservationsEnrichmentArchiveWorkspacePort {
    override fun target(lease: BatchLease): Path = root.resolve(lease.id.toString()).resolve(lease.token.toString()).resolve("download.zip")

    override suspend fun find(lease: BatchLease): SavedTaxonObservationsEnrichmentArchive? = withContextIO {
        val expected = lease.zipSha256 ?: return@withContextIO null
        val directory = root.resolve(lease.id.toString())
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return@withContextIO null
        val source = Files.list(directory).use { paths ->
            paths.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                .filter { runCatching { UUID.fromString(it.fileName.toString()) }.isSuccess }
                .map { it.resolve("download.zip") }
                .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                .filter { fingerprint(it) == expected }
                .findFirst().orElse(null)
        } ?: return@withContextIO null
        val target = target(lease)
        Files.createDirectories(target.parent, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        try {
            Files.createLink(target, source)
        } catch (_: UnsupportedOperationException) {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: FileSystemException) {
            // Some volumes refuse hard links with a plain file system error.
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
        SavedTaxonObservationsEnrichmentArchive(target, expected)
    }

    override suspend fun remove(archive: SavedTaxonObservationsEnrichmentArchive) = withContextIO {
        deleteFiles(archive.path.parent)
    }

    override suspend fun purge(mayRemove: suspend (UUID, Boolean) -> Boolean) = withContextIO {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return@withContextIO
        val oldestOrphan = Instant.now().minus(Duration.ofHours(24))
        val batches = Files.list(root).use { it.toList() }
        for (batch in batches) {
            if (!Files.isDirectory(batch, LinkOption.NOFOLLOW_LINKS)) continue
            val id = runCatching { UUID.fromString(batch.fileName.toString()) }.getOrNull() ?: continue
            val leases = Files.list(batch).use { it.toList() }
            for (directory in leases) {
                if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) continue
                if (runCatching { UUID.fromString(directory.fileName.toString()) }.isFailure) continue
                val old = Files.getLastModifiedTime(directory).toInstant() <= oldestOrphan
                if (mayRemove(id, old)) deleteFiles(directory)
            }
        }
    }

    private fun deleteFiles(directory: Path) {
        Files.deleteIfExists(directory.resolve("occurrence.txt"))
        Files.deleteIfExists(directory.resolve("multimedia.txt"))
        Files.deleteIfExists(directory.resolve("download.zip"))
        Files.deleteIfExists(directory.resolve("download.zip.part"))
        Files.deleteIfExists(directory)
    }

    private fun fingerprint(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(file), digest).use { it.transferTo(OutputStream.nullOutputStream()) }
        return HexFormat.of().formatHex(digest.digest())
    }
}
