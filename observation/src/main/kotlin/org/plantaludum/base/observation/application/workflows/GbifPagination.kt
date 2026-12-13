package org.plantaludum.base.observation.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.observation.application.port.out.GbifOccurrenceClientPort
import org.plantaludum.base.observation.domain.Observation
import org.plantaludum.common.workflow.WorkflowError

/**
 * Pages through a taxon's GBIF occurrences until [target] displayable observations are collected,
 * a page comes back empty, or [maxPages] is reached.
 *
 * GBIF's server-side `mediaType`/`license` filters are not a guarantee that every returned
 * occurrence carries a reuse-permitting image, so a single fetch can yield too few usable rows.
 * Paging is bounded (GBIF caps `limit` at 300) and results are deduplicated by GBIF id, which can
 * legitimately reappear across pages when the underlying search order is not stable.
 */
internal suspend fun GbifOccurrenceClientPort.fetchObservationsPaged(
  taxonId: String,
  target: Int,
  maxPages: Int = MAX_PAGES,
): Either<WorkflowError, List<Observation>> = either {
  require(target > 0) { "target must be positive" }
  val pageSize = target.coerceAtMost(GBIF_MAX_PAGE_SIZE)
  val collected = LinkedHashMap<Long, Observation>()
  var offset = 0
  var page = 0
  while (page < maxPages) {
    val batch = fetchObservations(taxonId, pageSize, offset).bind()
    batch.forEach { collected.putIfAbsent(it.gbifRef.gbifId, it) }
    if (batch.isEmpty()) break
    if (collected.values.count { it.hasUsableMedia() } >= target) break
    offset += pageSize
    page++
  }
  collected.values.toList()
}

/** GBIF occurrence search's own page-size ceiling. */
private const val GBIF_MAX_PAGE_SIZE = 300

/** Three pages is enough to find usable media without turning a cold taxon into a crawl. */
internal const val MAX_PAGES = 3
