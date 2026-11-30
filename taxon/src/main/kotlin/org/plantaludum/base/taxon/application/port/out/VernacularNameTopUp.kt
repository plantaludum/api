package org.plantaludum.base.taxon.application.port.out

/**
 * Fire-and-forget top-up of vernacular names on the read path.
 *
 * [requestRefresh] must return immediately: it never blocks the response and never propagates an
 * error. Implementations bound the work (at most a few taxa per request), coalesce concurrent
 * requests per taxon (single-flight), and let the refresh use case's guard decide whether a lookup
 * is actually allowed.
 */
internal fun interface VernacularNameTopUp {
    fun requestRefresh(taxonIds: List<Long>)
}
