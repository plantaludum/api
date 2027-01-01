package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import org.plantaludum.base.observation.application.port.out.FindMediaPort
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.FindTaxonPhotosPort
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.base.observation.application.port.out.ObservationEventPort
import org.plantaludum.base.observation.application.port.out.TaxonResolutionPort
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaReusePolicy
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.ServerError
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
) : FindObservationPort, FindMediaPort, FindTaxonPhotosPort, ObservationEventPort {

  fun seed(observation: Observation) {
    observations.add(observation)
  }

  /** Every stored observation of [taxonId], for assertions; the ports themselves never load them all. */
  fun ofTaxon(taxonId: String): List<Observation> = observations.filter { it.belongsTo(taxonId) }

  override suspend fun findByGbifId(gbifId: Long): Either<WorkflowError, Observation?> =
    Either.Right(observations.firstOrNull { it.gbifRef.gbifId == gbifId })

  override suspend fun findByGbifIds(gbifIds: Collection<Long>): Either<WorkflowError, List<Observation>> =
    Either.Right(observations.filter { it.gbifRef.gbifId in gbifIds })

  /** Same rule as the real adapter, without the shuffle: unseen by id, then seen in the order sent. */
  override suspend fun drawDisplayCandidates(
    taxonIds: Collection<String>,
    perTaxon: Int,
    seen: Map<String, List<Long>>,
  ): Either<WorkflowError, Map<String, List<Observation>>> = Either.Right(
    taxonIds.associateWith { taxonId ->
      val shown = observations.filter { it.belongsTo(taxonId) && it.hasUsableMedia() }.sortedBy { it.id.value }
      val seenIds = seen[taxonId].orEmpty()
      (shown.filter { it.id.value !in seenIds } + seenIds.mapNotNull { id -> shown.firstOrNull { it.id.value == id } }).take(perTaxon)
    },
  )

  var findDisplayCandidatesCalls: Int = 0
    private set

  /** Same rule as the SQL of the real adapter: species or exact taxon, displayable image, id order, cut. */
  override suspend fun findDisplayCandidates(
    taxonIds: Collection<String>,
    perTaxon: Int,
    reuse: MediaReusePolicy,
  ): Either<WorkflowError, Map<String, List<Observation>>> {
    findDisplayCandidatesCalls++
    return Either.Right(
      taxonIds.associateWith { taxonId ->
        observations
          .filter { it.belongsTo(taxonId) && it.media.any { media -> media.matches(reuse) } }
          .sortedBy { it.id.value }
          .take(perTaxon)
      },
    )
  }

  var findDisplayablePageCalls: Int = 0
    private set

  /** Same rule as the SQL of the real adapter: species or exact taxon, reusable image, date then id, both descending. */
  override suspend fun findDisplayablePage(taxonId: String, page: PageQuery): Either<WorkflowError, PagedResult<Observation>> {
    findDisplayablePageCalls++
    val displayable = observations
      .filter { it.belongsTo(taxonId) && it.hasUsableMedia() }
      .sortedWith(compareByDescending<Observation> { it.eventDate }.thenByDescending { it.id.value })
    return Either.Right(PagedResult.of(displayable.drop(page.offset.toInt()).take(page.safeSize), page, displayable.size.toLong()))
  }

  override suspend fun countByTaxonId(taxonId: String): Either<WorkflowError, Int> =
    Either.Right(observations.count { it.belongsTo(taxonId) })

  override suspend fun findByIds(ids: Collection<Long>): Either<WorkflowError, List<Observation>> =
    Either.Right(observations.filter { it.id.value in ids })

  override suspend fun findImagesByTaxonId(taxonId: String, limit: Int, reuse: MediaReusePolicy): Either<WorkflowError, List<MediaItem>> =
    Either.Right(
      observations
        .filter { it.belongsTo(taxonId) }
        .flatMap { it.media }
        .filter { it.matches(reuse) }
        .take(limit)
    )

  override suspend fun findFirstImageByTaxonIds(taxonIds: List<String>, reuse: MediaReusePolicy): Either<WorkflowError, Map<String, MediaItem>> =
    Either.Right(
      taxonIds.associateWith { taxonId ->
        observations
          .filter { it.belongsTo(taxonId) }
          .flatMap { it.media }
          .firstOrNull { it.matches(reuse) }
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

  override suspend fun refreshIfUnchanged(before: Observation, after: Observation): Either<WorkflowError, Boolean> =
    refreshAll(listOf(after)).map { true }
}

private fun MediaItem.matches(reuse: MediaReusePolicy) =
  if (reuse == MediaReusePolicy.REUSABLE_ONLY) isReusableImage() else isImage()

/** Resolves the species from a fixed map; a taxon absent from the map is unknown to the referential. */
internal class FakeTaxonResolutionPort(
  private val species: Map<String, String?> = emptyMap(),
  private val failing: Boolean = false,
) : TaxonResolutionPort {
  val calls = mutableListOf<Collection<String>>()

  override suspend fun speciesOf(taxonIds: Collection<String>): Either<WorkflowError, Map<String, String?>> {
    calls += taxonIds
    return if (failing) Either.Left(ServerError("taxon down")) else Either.Right(species.filterKeys { it in taxonIds })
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

  val bulkReads = mutableListOf<List<String>>()

  override suspend fun findAll(taxonIds: Collection<String>): Either<WorkflowError, Map<String, RefreshAttempt>> {
    bulkReads += taxonIds.toList()
    return Either.Right(attempts.filterKeys { it in taxonIds })
  }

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
