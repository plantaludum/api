package org.plantaludum.common.enrichment

/**
 * Outcome of one enrichment refresh attempt (media or vernacular name).
 *
 * The vocabulary is shared by every bounded context that enriches data from an external source
 * (GBIF today), so the CLI, logs, tests and guard semantics stay identical across modules. It
 * carries no persistence or framework concern: each context stores and exposes it its own way.
 *
 * [FAILED] and [NOTHING_AT_SOURCE] are deliberately distinct: an infrastructure failure must be
 * retried far sooner than a legitimate "the source simply has nothing for this taxon" answer,
 * otherwise a transient GBIF outage would lock a taxon out for the whole normal TTL.
 */
enum class RefreshOutcome {
    /** Something was added or updated. */
    REFRESHED,

    /** Already complete: no network call was needed (or nothing changed). */
    UP_TO_DATE,

    /** The source was asked and had nothing to give; retry after the normal TTL. */
    NOTHING_AT_SOURCE,

    /** Anti-retry guard: the previous attempt is too recent to justify another call. */
    SKIPPED_RECENT_ATTEMPT,

    /** Infrastructure failure; retry after the much shorter failure TTL. */
    FAILED,
}
