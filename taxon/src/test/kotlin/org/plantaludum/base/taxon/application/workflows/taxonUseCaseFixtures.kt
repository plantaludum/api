package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameEnrichedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameRefreshedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.GbifVernacularNamePort
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.base.taxon.application.port.out.TaxonEnrichmentStatePort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.application.port.out.TaxonSearchCriteria
import org.plantaludum.base.taxon.application.port.out.VernacularNameTopUp
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.enrichment.RefreshAttempt
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

internal class FakeFindTaxonPort(
  private val taxa: MutableMap<Long, Taxon> = mutableMapOf(),
) : FindTaxonPort {
  fun seed(taxon: Taxon) {
    taxa[taxon.id.value] = taxon
  }

  override suspend fun findById(id: Long): Either<WorkflowError, Taxon?> =
    Either.Right(taxa[id])

  override suspend fun findByIds(ids: List<Long>): Either<WorkflowError, List<Taxon>> =
    Either.Right(ids.mapNotNull { taxa[it] })

  val searches = mutableListOf<TaxonSearchCriteria>()

  /** Every seeded taxon not excluded matches: the matching itself is tested on the real adapter. */
  override suspend fun search(criteria: TaxonSearchCriteria): Either<WorkflowError, PagedResult<Taxon>> {
    searches += criteria
    val matching = taxa.values.filter { it.id.value !in criteria.excludedIds }.sortedBy { it.id.value }
    val page = matching.drop(criteria.page.offset.toInt()).take(criteria.page.safeSize)
    return Either.Right(PagedResult.of(page, criteria.page, matching.size.toLong()))
  }
}

internal class FakeTaxonEventPort : TaxonEventPort {
  val persistedNames = mutableListOf<TaxonVernacularNameEnrichedEvent>()

  // The id is assigned by the caller (= gbif usage key), not generated here -- mirrors
  // the real persistence adapter, which now does an explicit natural-key insert.
  override suspend fun <T : TaxonEvent> handle(event: T): Either<WorkflowError, T> = when (event) {
    is TaxonRegisteredEvent -> Either.Right(event)
    is TaxonVernacularNameEnrichedEvent -> {
      persistedNames += event
      Either.Right(event)
    }
    is TaxonRetrievedEvent -> Either.Left(ServerError("TaxonRetrievedEvent is not a persistable event"))
    is TaxaRetrievedEvent -> Either.Left(ServerError("TaxaRetrievedEvent is not a persistable event"))
    is TaxonVernacularNameRefreshedEvent -> Either.Left(ServerError("TaxonVernacularNameRefreshedEvent is not a persistable event"))
  }
}

internal class FakeObservationIngestionPort(
  private val result: Either<WorkflowError, Int> = Either.Right(0),
) : ObservationIngestionPort {
  var lastCall: Long? = null
    private set

  override suspend fun ingestSampleObservations(taxonId: Long, limit: Int): Either<WorkflowError, Int> {
    lastCall = taxonId
    return result
  }
}

/**
 * Fake GBIF vernacular port: records every lookup so tests can prove that a supplied name short-
 * circuits the call, and returns either a name, "no name", or a failure.
 */
internal class FakeGbifVernacularNamePort(
  private val result: Either<WorkflowError, String?> = Either.Right(null),
) : GbifVernacularNamePort {
  val calls = mutableListOf<Long>()

  override suspend fun findPreferredFrenchName(usageKey: Long): Either<WorkflowError, String?> {
    calls += usageKey
    return result
  }
}

internal class FakeTaxonEnrichmentStatePort : TaxonEnrichmentStatePort {
  private val attempts = mutableMapOf<Long, RefreshAttempt>()
  val recorded = mutableListOf<Pair<Long, RefreshAttempt>>()

  fun set(taxonId: Long, attempt: RefreshAttempt) {
    attempts[taxonId] = attempt
  }

  override suspend fun find(taxonId: Long): Either<WorkflowError, RefreshAttempt?> =
    Either.Right(attempts[taxonId])

  override suspend fun record(taxonId: Long, at: Instant, outcome: RefreshOutcome): Either<WorkflowError, Unit> {
    val attempt = RefreshAttempt(at = at, outcome = outcome)
    attempts[taxonId] = attempt
    recorded += taxonId to attempt
    return Either.Right(Unit)
  }
}

internal class FakeVernacularNameTopUp : VernacularNameTopUp {
  val requests = mutableListOf<List<Long>>()

  override fun requestRefresh(taxonIds: List<Long>) {
    requests += taxonIds
  }
}
