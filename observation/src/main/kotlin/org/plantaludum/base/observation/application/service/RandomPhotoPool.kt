package org.plantaludum.base.observation.application.service

import arrow.core.Either
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.plantaludum.base.observation.application.port.out.FindRandomPhotosPort
import org.plantaludum.base.observation.domain.SpeciesPhoto
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

/**
 * Candidates of the random photos, kept in memory so that the database is read at most
 * once per [lifetime], whatever the request rate of the public route. Each draw picks its photos
 * at random among [size] candidates, so two draws differ inside the same pool lifetime.
 *
 * The pool lives in the memory of one server: each instance builds its own. A failed rebuild keeps
 * serving the previous pool, if there is one, and the next draw tries again.
 */
internal class RandomPhotoPool(
    private val findRandomPhotosPort: FindRandomPhotosPort,
    private val clock: Clock,
    private val size: Int = 200,
    private val lifetime: Duration = Duration.ofHours(1),
    private val random: Random = Random.Default,
) {
    private class Snapshot(val photos: List<SpeciesPhoto>, val builtAt: Instant)

    @Volatile
    private var snapshot: Snapshot? = null
    private val rebuild = Mutex()

    /** At most [count] photos of distinct species, fewer when the pool holds fewer species. */
    suspend fun draw(count: Int): Either<WorkflowError, List<SpeciesPhoto>> =
        current().map { photos -> photos.shuffled(random).distinctBy { it.speciesId }.take(count) }

    private suspend fun current(): Either<WorkflowError, List<SpeciesPhoto>> {
        fresh()?.let { return Either.Right(it) }
        return rebuild.withLock {
            // Another draw may have rebuilt the pool while this one waited for the lock.
            fresh()?.let { return@withLock Either.Right(it) }
            findRandomPhotosPort.findRandomSpeciesPhotos(size).fold(
                { error -> snapshot?.let { Either.Right(it.photos) } ?: Either.Left(error) },
                { photos ->
                    snapshot = Snapshot(photos, clock.instant())
                    Either.Right(photos)
                },
            )
        }
    }

    private fun fresh(): List<SpeciesPhoto>? =
        snapshot?.takeIf { Duration.between(it.builtAt, clock.instant()) < lifetime }?.photos
}
