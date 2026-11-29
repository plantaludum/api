package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import org.plantaludum.base.taxon.application.port.`in`.TaxaRetrievedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRetrievedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.GbifVernacularNamePort
import org.plantaludum.base.taxon.application.port.out.ObservationIngestionPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError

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
}

internal class FakeTaxonEventPort : TaxonEventPort {
  // The id is assigned by the caller (= gbif usage key), not generated here -- mirrors
  // the real persistence adapter, which now does an explicit natural-key insert.
  override suspend fun <T : TaxonEvent> handle(event: T): Either<WorkflowError, T> = when (event) {
    is TaxonRegisteredEvent -> Either.Right(event)
    is TaxonRetrievedEvent -> Either.Left(ServerError("TaxonRetrievedEvent is not a persistable event"))
    is TaxaRetrievedEvent -> Either.Left(ServerError("TaxaRetrievedEvent is not a persistable event"))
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
