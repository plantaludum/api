package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.WorkflowError

internal class FakeGbifOccurrenceClientPort(
  private val result: Either<WorkflowError, List<Observation>> = Either.Right(emptyList()),
  /** Pages returned for offset >= limit, in order; a missing page is an empty page. */
  private val subsequentPages: List<List<Observation>> = emptyList(),
) : GbifOccurrenceClientPort {
  var lastCall: String? = null
    private set
  val calls: MutableList<FetchCall> = mutableListOf()

  data class FetchCall(val limit: Int, val offset: Int)

  override suspend fun fetchObservations(taxonId: String, limit: Int, offset: Int): Either<WorkflowError, List<Observation>> {
    lastCall = taxonId
    calls += FetchCall(limit, offset)
    return if (offset == 0) result
    else Either.Right(subsequentPages.getOrNull(offset / limit - 1) ?: emptyList())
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

  override suspend fun findByTaxonId(taxonId: String): Either<WorkflowError, List<Observation>> =
    Either.Right(observations.filter { it.taxonId.value == taxonId })

  var findByTaxonIdsCalls: Int = 0
    private set

  override suspend fun findByTaxonIds(taxonIds: Collection<String>): Either<WorkflowError, List<Observation>> {
    findByTaxonIdsCalls++
    return Either.Right(observations.filter { it.taxonId.value in taxonIds })
  }

  override suspend fun findByIds(ids: Collection<Long>): Either<WorkflowError, List<Observation>> =
    Either.Right(observations.filter { it.id.value in ids })

  override suspend fun findImagesByTaxonId(taxonId: String, limit: Int, reuse: MediaReusePolicy): Either<WorkflowError, List<MediaItem>> =
    Either.Right(
      observations
        .filter { it.taxonId.value == taxonId }
        .flatMap { it.media }
        .filter { if (reuse == MediaReusePolicy.REUSABLE_ONLY) it.isReusableImage() else it.isImage() }
        .take(limit)
    )

  override suspend fun findFirstImageByTaxonIds(taxonIds: List<String>, reuse: MediaReusePolicy): Either<WorkflowError, Map<String, MediaItem>> =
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

  var refreshAllCalls: Int = 0
    private set

  override suspend fun refreshAll(observations: List<Observation>): Either<WorkflowError, List<Observation>> {
    refreshAllCalls++
    observations.forEach { refreshed ->
      val index = this.observations.indexOfFirst { it.id.value == refreshed.id.value }
      if (index >= 0) this.observations[index] = refreshed else this.observations.add(refreshed)
    }
    return Either.Right(observations)
  }
}

internal class FakeMediaRefreshStatePort : MediaRefreshStatePort {
  data class Recorded(
    val taxonId: String,
    val at: java.time.Instant,
    val outcome: RefreshOutcome,
    val observationsAdded: Int,
    val mediaRefreshed: Int,
  )

  private val attempts = mutableMapOf<String, RefreshAttempt>()
  val recorded = mutableListOf<Recorded>()

  fun set(taxonId: String, attempt: RefreshAttempt) {
    attempts[taxonId] = attempt
  }

  override suspend fun find(taxonId: String): Either<WorkflowError, RefreshAttempt?> =
    Either.Right(attempts[taxonId])

  override suspend fun record(
    taxonId: String,
    at: java.time.Instant,
    outcome: RefreshOutcome,
    observationsAdded: Int,
    mediaRefreshed: Int,
  ): Either<WorkflowError, Unit> {
    attempts[taxonId] = RefreshAttempt(at = at, outcome = outcome)
    recorded += Recorded(taxonId, at, outcome, observationsAdded, mediaRefreshed)
    return Either.Right(Unit)
  }
}
