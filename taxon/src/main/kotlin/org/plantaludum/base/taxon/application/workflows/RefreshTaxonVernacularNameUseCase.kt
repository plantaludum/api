package org.plantaludum.base.taxon.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.taxon.application.port.`in`.RefreshTaxonVernacularNameCommand
import org.plantaludum.base.taxon.application.port.`in`.TaxonNotFoundError
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameEnrichedEvent
import org.plantaludum.base.taxon.application.port.`in`.TaxonVernacularNameRefreshedEvent
import org.plantaludum.base.taxon.application.port.out.FindTaxonPort
import org.plantaludum.base.taxon.application.port.out.GbifVernacularNamePort
import org.plantaludum.base.taxon.application.port.out.TaxonEnrichmentStatePort
import org.plantaludum.base.taxon.application.port.out.TaxonEventPort
import org.plantaludum.base.taxon.domain.preferredFrench
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshGuard
import org.plantaludum.common.enrichment.RefreshOutcome
import org.plantaludum.common.logging.LoggerDelegate
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Guarded backfill of a taxon's French vernacular name (chantier B).
 *
 * Rules, in order:
 * 1. a taxon that already has a French name is up to date — nothing is fetched, and nothing is ever
 *    overwritten (not even by `force`, which only bypasses the guard);
 * 2. the anti-retry guard decides whether a lookup is due (7 days after an empty answer, 1 hour
 *    after a failure);
 * 3. GBIF's answer is persisted through [TaxonVernacularNameEnrichedEvent], which re-checks the
 *    "never overwrite" rule at the aggregate.
 *
 * A GBIF failure becomes [RefreshOutcome.FAILED] (with its short TTL), not a thrown exception, so a
 * batch caller and the read-path top-up keep going.
 */
internal class RefreshTaxonVernacularNameUseCase(
  private val findTaxonPort: FindTaxonPort,
  private val taxonEventPort: TaxonEventPort,
  private val gbifVernacularNamePort: GbifVernacularNamePort,
  private val enrichmentStatePort: TaxonEnrichmentStatePort,
  private val guardTtl: Duration,
  private val failedRetryTtl: Duration,
  private val clock: Clock,
) {

  private val log by LoggerDelegate()

  suspend fun execute(
    command: RefreshTaxonVernacularNameCommand,
  ): Either<ApplicationError, TaxonVernacularNameRefreshedEvent> = either {
    val taxon = findTaxonPort.findById(command.taxonId)
      .mapLeft { it.toApplicationError() }.bind()
      ?: raise(TaxonNotFoundError("No taxon found for id ${command.taxonId}"))

    val existing = taxon.vernacularNames.preferredFrench()
    if (existing != null) {
      return@either TaxonVernacularNameRefreshedEvent(
        taxonId = command.taxonId,
        vernacularName = existing.name.value,
        outcome = RefreshOutcome.UP_TO_DATE,
      )
    }

    val now = clock.instant()
    if (!command.force) {
      val last = enrichmentStatePort.find(command.taxonId)
        .mapLeft { it.toApplicationError() }.bind()
      val due = RefreshGuard.isDue(
        last = last,
        now = now,
        ttl = guardTtl,
        failedTtl = failedRetryTtl,
      )
      if (!due) {
        return@either TaxonVernacularNameRefreshedEvent(
          taxonId = command.taxonId,
          vernacularName = null,
          outcome = RefreshOutcome.SKIPPED_RECENT_ATTEMPT,
          detail = "previous attempt at ${last?.at} (${last?.outcome}) is still within its TTL",
        )
      }
    }

    gbifVernacularNamePort.findPreferredFrenchName(command.taxonId).fold(
      { error ->
        log.warn("Vernacular refresh failed for taxonId=${command.taxonId}: ${error.message}")
        record(command.taxonId, now, RefreshOutcome.FAILED)
        TaxonVernacularNameRefreshedEvent(
          taxonId = command.taxonId,
          vernacularName = null,
          outcome = RefreshOutcome.FAILED,
          detail = error.message,
        )
      },
      { name ->
        if (name == null) {
          record(command.taxonId, now, RefreshOutcome.NOTHING_AT_SOURCE)
          TaxonVernacularNameRefreshedEvent(
            taxonId = command.taxonId,
            vernacularName = null,
            outcome = RefreshOutcome.NOTHING_AT_SOURCE,
            detail = "GBIF has no French vernacular name for this usage key",
          )
        } else {
          persist(command.taxonId, name, now)
        }
      },
    )
  }

  private suspend fun persist(
    taxonId: Long,
    name: String,
    now: Instant,
  ): TaxonVernacularNameRefreshedEvent =
    taxonEventPort.handle(TaxonVernacularNameEnrichedEvent(taxonId = taxonId, vernacularName = name)).fold(
      { error ->
        log.warn("Persisting vernacular name failed for taxonId=$taxonId: ${error.message}")
        record(taxonId, now, RefreshOutcome.FAILED)
        TaxonVernacularNameRefreshedEvent(
          taxonId = taxonId,
          vernacularName = null,
          outcome = RefreshOutcome.FAILED,
          detail = error.message,
        )
      },
      {
        record(taxonId, now, RefreshOutcome.REFRESHED)
        TaxonVernacularNameRefreshedEvent(
          taxonId = taxonId,
          vernacularName = name,
          outcome = RefreshOutcome.REFRESHED,
        )
      },
    )

  private suspend fun record(taxonId: Long, at: Instant, outcome: RefreshOutcome) {
    enrichmentStatePort.record(taxonId, at, outcome)
      .onLeft { log.warn("Could not record vernacular lookup state for taxonId=$taxonId: ${it.message}") }
  }
}
