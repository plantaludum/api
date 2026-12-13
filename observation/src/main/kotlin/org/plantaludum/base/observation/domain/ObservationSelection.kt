package org.plantaludum.base.observation.domain

/**
 * The observations shown for one taxon, at most [limit], each with at least one image the app may
 * show. Pinned observations come first, in the order the quiz author chose; a pinned id that is
 * missing, belongs to another taxon or has no displayable image is left out without error. The
 * cached observations of the taxon fill the remaining places by ascending id, so the choice and
 * the order stay the same from one read to the next. An observation belongs to the taxon as its
 * exact taxon or as its species ([Observation.belongsTo]).
 */
internal fun selectForDisplay(
    taxonId: String,
    pinnedIds: List<Long>,
    observationsById: Map<Long, Observation>,
    cached: List<Observation>,
    limit: Int,
): List<Observation> {
    if (limit <= 0) return emptyList()
    val pinned = pinnedIds.mapNotNull(observationsById::get)
    val candidates = pinned + cached.sortedBy { it.id.value }
    return candidates
        .filter { it.belongsTo(taxonId) && it.hasUsableMedia() }
        .distinctBy { it.id.value }
        .take(limit)
}

/** The one image shown for an observation: its first displayable image by media id. */
internal fun Observation.displayImage(): MediaItem? = reusableImages().minByOrNull { it.id }
