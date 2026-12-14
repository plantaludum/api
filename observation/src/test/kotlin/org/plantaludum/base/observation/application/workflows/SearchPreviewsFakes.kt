package org.plantaludum.base.observation.application.workflows

import arrow.core.raise.either
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import org.plantaludum.base.observation.application.port.out.FillLane
import org.plantaludum.base.observation.application.port.out.MediaFillPort
import org.plantaludum.base.observation.application.port.out.MediaFillResult
import org.plantaludum.base.observation.domain.CachedObservation
import org.plantaludum.base.observation.domain.GbifReference
import org.plantaludum.base.observation.domain.License
import org.plantaludum.base.observation.domain.LicenseType
import org.plantaludum.base.observation.domain.Location
import org.plantaludum.base.observation.domain.MediaItem
import org.plantaludum.base.observation.domain.MediaType
import org.plantaludum.base.observation.domain.Observation
import java.time.LocalDate

internal fun observationWithImage(id: Long, taxonId: String): Observation = either {
  CachedObservation.of(
    id = id, taxonId = taxonId, gbifRef = GbifReference.of(gbifId = 7000 + id),
    eventDate = LocalDate.of(2024, 5, 1), location = Location(),
    media = listOf(
      MediaItem.of(
        id = id * 10, taxonId = taxonId, type = MediaType.STILL_IMAGE, url = "https://example.org/$id.jpg",
        license = License(type = LicenseType.CC_BY, rightsHolder = "Alex"),
      ),
    ),
  )
}.getOrNull()!!

/** Tickets stay open, except for the taxa of [refused], which are skipped at once. */
internal class FakeFillQueue(
  private val refused: Set<String> = emptySet(),
  private val inFlight: Set<String> = emptySet(),
) : MediaFillPort {
  val requests = mutableListOf<Pair<List<String>, FillLane>>()

  override fun request(taxonIds: List<String>, lane: FillLane): Map<String, Deferred<MediaFillResult>> {
    requests += taxonIds to lane
    return taxonIds.associateWith {
      if (it in refused) CompletableDeferred(MediaFillResult.Skipped("refused")) else CompletableDeferred()
    }
  }

  override fun isInFlight(taxonId: String): Boolean = taxonId in inFlight
}
