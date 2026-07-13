package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

internal class FakeGbifOccurrenceClientPort(
  private val result: Either<WorkflowError, List<Observation>> = Either.Right(emptyList()),
) : GbifOccurrenceClientPort {
  var lastCall: Long? = null
    private set

  override suspend fun fetchObservations(taxonId: Long, limit: Int): Either<WorkflowError, List<Observation>> {
    lastCall = taxonId
    return result
  }
}

/**
 * Backs [FindObservationPort]/[FindMediaPort]/[ObservationEventPort] with one shared,
 * mutable list of observations, so a write made through [saveAll] is visible to a later
 * read through [findImagesByTaxonId] within the same test — the way the real persistence
 * adapter behaves, and what the read-through top-up workflow depends on.
 */
internal class FakeObservationStore(
  private val observations: MutableList<Observation> = mutableListOf(),
) : FindObservationPort, FindMediaPort, ObservationEventPort {

  fun seed(observation: Observation) {
    observations.add(observation)
  }

  override suspend fun findByGbifId(gbifId: Long): Either<WorkflowError, Observation?> =
    Either.Right(observations.firstOrNull { it.gbifRef.gbifId == gbifId })

  override suspend fun findByTaxonId(taxonId: Long): Either<WorkflowError, List<Observation>> =
    Either.Right(observations.filter { it.taxonId.value == taxonId })

  override suspend fun findImagesByTaxonId(taxonId: Long, limit: Int, reuse: MediaReusePolicy): Either<WorkflowError, List<MediaItem>> =
    Either.Right(
      observations
        .filter { it.taxonId.value == taxonId }
        .flatMap { it.media }
        .filter { if (reuse == MediaReusePolicy.REUSABLE_ONLY) it.isReusableImage() else it.isImage() }
        .take(limit)
    )

  override suspend fun findFirstImageByTaxonIds(taxonIds: List<Long>, reuse: MediaReusePolicy): Either<WorkflowError, Map<Long, MediaItem>> =
    Either.Right(
      taxonIds.associateWith { taxonId ->
        observations
          .filter { it.taxonId.value == taxonId }
          .flatMap { it.media }
          .firstOrNull { if (reuse == MediaReusePolicy.REUSABLE_ONLY) it.isReusableImage() else it.isImage() }
      }.filterValues { it != null }.mapValues { (_, v) -> v!! }
    )

  override suspend fun saveAll(observations: List<Observation>): Either<WorkflowError, List<Observation>> {
    this.observations.addAll(observations)
    return Either.Right(observations)
  }
}
