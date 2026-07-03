package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import org.plantaludum.base.taxon.application.port.`in`.TaxonEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRegisteredEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonRetrievedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.domain.Taxon
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import java.util.concurrent.atomic.AtomicLong

internal class FakeFindTaxonPort(
  private val taxa: MutableMap<Long, Taxon> = mutableMapOf(),
) : FindTaxonPort {
  fun seed(taxon: Taxon) {
    taxa[taxon.id.value] = taxon
  }

  override suspend fun findById(id: Long): Either<WorkflowError, Taxon?> =
    Either.Right(taxa[id])

  override suspend fun findByGbifUsageKey(usageKey: Long): Either<WorkflowError, Taxon?> =
    Either.Right(taxa.values.firstOrNull { it.gbifReference.usageKey == usageKey })
}

internal class FakeTaxonEventPort(
  private val nextId: AtomicLong = AtomicLong(1),
) : TaxonEventPort {
  override suspend fun <T : TaxonEvent> handle(event: T): Either<WorkflowError, T> = when (event) {
    is TaxonRegisteredEvent -> {
      @Suppress("UNCHECKED_CAST")
      Either.Right(TaxonRegisteredEvent(taxonId = nextId.getAndIncrement(), taxonDto = event.taxonDto) as T)
    }
    is TaxonRetrievedEvent -> Either.Left(ServerError("TaxonRetrievedEvent is not a persistable event"))
  }
}
