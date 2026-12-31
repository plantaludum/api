package org.plantaludum.base.speciesdescription.application.service

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionSchemaStorePort
import org.plantaludum.base.speciesdescription.application.port.out.SchemaRevision
import org.plantaludum.base.speciesdescription.application.port.out.StoredSchema

/**
 * The current schema and its texts, kept in memory. Each read asks the store for its revision,
 * one small query, and loads the schema again only when the revision changed: a schema is loaded
 * by the ingestion CLI, which is another process, so no event can tell this one.
 */
internal class CurrentDescriptionSchema(
    private val store: DescriptionSchemaStorePort,
) {
    @Volatile
    private var cached: Cached? = null

    /** Null while no schema is loaded. */
    suspend fun get(): Either<DescriptionFailure, StoredSchema?> = either {
        val revision = store.revision().bind()
        cached?.takeIf { it.revision == revision }?.let { return@either it.schema }
        val loaded = store.current().bind()
        // Keyed by the revision the content was read at: a change between the two queries makes
        // the next read load again instead of serving this content under the newer revision.
        cached = Cached(loaded?.revision ?: revision, loaded)
        loaded
    }

    private data class Cached(val revision: SchemaRevision, val schema: StoredSchema?)
}
