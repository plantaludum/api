package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import kotlinx.coroutines.Deferred
import org.plantaludum.base.observation.application.port.`in`.GetSearchPreviewsQuery
import org.plantaludum.base.observation.application.port.`in`.ObservationsAvailability
import org.plantaludum.base.observation.application.port.`in`.SearchPreviewsRetrievedEvent
import org.plantaludum.base.observation.application.port.`in`.TaxonPreviewDto
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.FindObservationPort
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.base.observation.application.port.out.MediaRefreshStatePort
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.enrichment.RefreshGuard
import java.time.Clock
import java.time.Duration

/**
 * Previews of one page of a species search.
 *
 * 1. A taxon with a cached image is READY.
 * 2. Another one is UNAVAILABLE when search fills are off, or when its last refresh attempt is
 *    recent enough for the anti-retry guard to refuse a new one.
 * 3. The others are queued in the search lane and are PENDING, unless the queue refuses them.
 *
 * The call never waits for a fill: the client asks again for the PENDING taxa.
 */
internal class GetSearchPreviewsUseCase(
  private val findObservationPort: FindObservationPort,
  private val mediaRefreshStatePort: MediaRefreshStatePort,
  private val mediaFillPort: MediaFillPort,
  private val settings: Settings,
  private val clock: Clock,
) {

  data class Settings(
    val enabled: Boolean,
    val guardTtl: Duration,
    val failedRetryTtl: Duration,
  )

  suspend fun execute(query: GetSearchPreviewsQuery): Either<ApplicationError, SearchPreviewsRetrievedEvent> = either {
    val taxonIds = query.taxonIds.distinct()
    val images = findObservationPort.findPreviewImages(taxonIds).mapLeft { it.toApplicationError() }.bind()
    val tickets = if (!settings.enabled) emptyMap() else {
      val missing = taxonIds.filterNot(images::containsKey)
      val attempts = mediaRefreshStatePort.findAll(missing).mapLeft { it.toApplicationError() }.bind()
      val now = clock.instant()
      val due = missing.filter { RefreshGuard.isDue(attempts[it], now, settings.guardTtl, settings.failedRetryTtl) }
      // Asked even with nothing due, so that the taxa of an abandoned search give way.
      mediaFillPort.request(due, FillLane.Search(query.requesterKey))
    }

    SearchPreviewsRetrievedEvent(
      taxonIds.associateWith { taxonId ->
        val image = images[taxonId]
        val status = when {
          image != null -> ObservationsAvailability.READY
          tickets[taxonId]?.isRefused() == false -> ObservationsAvailability.PENDING
          else -> ObservationsAvailability.UNAVAILABLE
        }
        TaxonPreviewDto(status, image)
      },
    )
  }

  // Awaiting a completed ticket returns at once.
  private suspend fun Deferred<MediaFillResult>.isRefused(): Boolean = isCompleted && await() is MediaFillResult.Skipped
}
