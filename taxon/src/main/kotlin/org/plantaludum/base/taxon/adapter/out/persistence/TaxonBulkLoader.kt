package org.plantaludum.base.taxon.adapter.out.persistence

import arrow.core.Either
import arrow.core.left
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.taxon.application.port.out.StagedUsage
import org.plantaludum.base.taxon.application.port.out.StagedVernacularName
import org.plantaludum.base.taxon.application.port.out.TaxonBulkLoadPort
import org.plantaludum.base.taxon.application.port.out.TaxonLoadSession
import org.plantaludum.base.taxon.application.port.out.TaxonMergeCounts
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.postgresql.PGConnection
import org.postgresql.copy.CopyIn
import java.io.ByteArrayOutputStream
import java.sql.Connection
import javax.sql.DataSource

/**
 * Loads the referential through temporary staging tables filled with `COPY`, then merges them
 * into `taxon` and `taxon_vernacular_name` with set-based SQL, all in one transaction on one
 * connection. Rows go from the file reader to the `COPY` stream in small buffers, so memory does
 * not depend on the archive size.
 *
 * On an initial load (empty `taxon`), the secondary indexes are dropped before the merge and
 * recreated after it from their own definitions in `pg_indexes`, so the Liquibase changeSets stay
 * their only source. A later load keeps them in place.
 */
internal class TaxonBulkLoader(
    private val dataSource: DataSource,
) : TaxonBulkLoadPort {

    private val log by LoggerDelegate()

    override suspend fun <T> load(block: (TaxonLoadSession) -> Either<WorkflowError, T>): Either<WorkflowError, T> = withContextIO {
        try {
            dataSource.connection.use { connection ->
                connection.autoCommit = false
                var session: Session? = null
                try {
                    session = Session(connection)
                    val result = block(session)
                    if (result.isRight()) {
                        session.close()
                        connection.commit()
                    } else {
                        session.abort()
                        connection.rollback()
                    }
                    result
                } catch (ex: Throwable) {
                    runCatching { session?.abort() }
                    connection.rollback()
                    throw ex
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            log.warn("ColDP load failed, nothing written: {}", ex.message)
            ServerError("ColDP load failed: ${ex.message}").left()
        }
    }

    private inner class Session(private val connection: Connection) : TaxonLoadSession {
        private val usages = CopyStream(connection, "COPY coldp_usage FROM STDIN")
        private val vernaculars = CopyStream(connection, "COPY coldp_vernacular FROM STDIN")
        private var current: CopyStream? = null

        init {
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TEMP TABLE coldp_usage (
                        id VARCHAR(32), parent_id VARCHAR(32), accepted BOOLEAN, rank VARCHAR(64),
                        scientific_name TEXT, authorship TEXT,
                        kingdom TEXT, phylum TEXT, clazz TEXT, order_name TEXT, family TEXT, genus TEXT
                    ) ON COMMIT DROP
                    """.trimIndent()
                )
                statement.execute(
                    "CREATE TEMP TABLE coldp_vernacular (taxon_id VARCHAR(32), source_id TEXT, name TEXT, language VARCHAR(10)) ON COMMIT DROP"
                )
            }
        }

        // A connection carries one COPY at a time: the driver blocks for good on a second one, so
        // the stream in progress is finished before another one writes.
        private fun staging(stream: CopyStream): CopyStream {
            if (stream !== current) {
                current?.end()
                current = stream
            }
            return stream
        }

        override fun stageUsage(usage: StagedUsage) {
            staging(usages).write(
                usage.id, usage.parentId, usage.accepted.toString(), usage.rank, usage.scientificName, usage.authorship,
                usage.kingdom, usage.phylum, usage.clazz, usage.order, usage.family, usage.genus,
            )
        }

        override fun stageVernacularName(name: StagedVernacularName) {
            staging(vernaculars).write(name.taxonId, name.sourceId, name.name, name.language.take(10))
        }

        override fun merge(rootTaxonId: String?): Either<WorkflowError, TaxonMergeCounts> {
            usages.end()
            vernaculars.end()
            val sql = Sql(connection)
            sql.execute("ANALYZE coldp_usage")
            sql.execute("ANALYZE coldp_vernacular")

            val staged = sql.long("SELECT count(*) FROM coldp_usage WHERE accepted")
            sql.execute("CREATE TEMP TABLE coldp_usage_u ON COMMIT DROP AS SELECT DISTINCT ON (id) * FROM coldp_usage ORDER BY id, accepted DESC")
            sql.execute("CREATE INDEX ON coldp_usage_u (id)")
            sql.execute("CREATE INDEX ON coldp_usage_u (parent_id)")
            val duplicates = staged - sql.long("SELECT count(*) FROM coldp_usage_u WHERE accepted")

            var outsideRoot = 0L
            if (rootTaxonId != null) {
                if (sql.long("SELECT count(*) FROM coldp_usage_u WHERE id = ?", rootTaxonId) == 0L) {
                    return ServerError("Root taxon $rootTaxonId is not in the archive").left()
                }
                sql.execute(
                    """
                    CREATE TEMP TABLE coldp_keep ON COMMIT DROP AS
                    WITH RECURSIVE descendant (id) AS (
                        SELECT id FROM coldp_usage_u WHERE id = ?
                        UNION
                        SELECT u.id FROM coldp_usage_u u JOIN descendant d ON u.parent_id = d.id
                    )
                    SELECT id FROM descendant
                    """.trimIndent(),
                    rootTaxonId,
                )
                outsideRoot = sql.long(
                    "SELECT count(*) FROM coldp_usage_u u WHERE u.accepted AND NOT EXISTS (SELECT 1 FROM coldp_keep k WHERE k.id = u.id)"
                )
                sql.execute("DELETE FROM coldp_usage_u u WHERE NOT EXISTS (SELECT 1 FROM coldp_keep k WHERE k.id = u.id)")
            }

            // Parent = closest accepted ancestor: walk up through provisionally accepted usages until
            // a usage of this archive or a taxon already stored. A parent outside both stays NULL
            // (the root, or a parent beyond --limit).
            sql.execute(
                """
                CREATE TEMP TABLE coldp_parent ON COMMIT DROP AS
                WITH RECURSIVE up (id, candidate, depth) AS (
                    SELECT u.id, u.parent_id, 0 FROM coldp_usage_u u WHERE u.accepted AND u.parent_id IS NOT NULL
                    UNION ALL
                    SELECT up.id, p.parent_id, up.depth + 1
                    FROM up JOIN coldp_usage_u p ON p.id = up.candidate
                    WHERE NOT p.accepted AND p.parent_id IS NOT NULL AND up.depth < $MAX_DEPTH
                )
                SELECT DISTINCT ON (up.id) up.id, up.candidate AS parent_id
                FROM up
                WHERE EXISTS (SELECT 1 FROM coldp_usage_u s WHERE s.id = up.candidate AND s.accepted)
                   OR EXISTS (SELECT 1 FROM taxon t WHERE t.id = up.candidate)
                ORDER BY up.id, up.depth
                """.trimIndent()
            )

            val initialLoad = sql.long("SELECT count(*) FROM (SELECT 1 FROM taxon LIMIT 1) t") == 0L
            val deferredIndexes = if (initialLoad) dropSecondaryIndexes(sql) else emptyList()

            val written = sql.pair(
                """
                WITH merged AS (
                    INSERT INTO taxon (id, scientific_name_full, scientific_name_canonical, scientific_name_authorship,
                                       rank, status, parent_id, kingdom, phylum, clazz, "order", family, genus)
                    SELECT u.id,
                           trim(u.scientific_name || coalesce(' ' || u.authorship, '')),
                           u.scientific_name,
                           u.authorship,
                           u.rank,
                           'accepted',
                           p.parent_id,
                           CASE WHEN u.rank = 'kingdom' THEN u.scientific_name ELSE u.kingdom END,
                           CASE WHEN u.rank = 'phylum' THEN u.scientific_name ELSE u.phylum END,
                           CASE WHEN u.rank = 'class' THEN u.scientific_name ELSE u.clazz END,
                           CASE WHEN u.rank = 'order' THEN u.scientific_name ELSE u.order_name END,
                           CASE WHEN u.rank = 'family' THEN u.scientific_name ELSE u.family END,
                           CASE WHEN u.rank = 'genus' THEN u.scientific_name ELSE u.genus END
                    FROM coldp_usage_u u LEFT JOIN coldp_parent p ON p.id = u.id
                    WHERE u.accepted
                    ON CONFLICT (id) DO UPDATE SET
                        scientific_name_full = excluded.scientific_name_full,
                        scientific_name_canonical = excluded.scientific_name_canonical,
                        scientific_name_authorship = excluded.scientific_name_authorship,
                        rank = excluded.rank,
                        status = excluded.status,
                        parent_id = excluded.parent_id,
                        kingdom = excluded.kingdom,
                        phylum = excluded.phylum,
                        clazz = excluded.clazz,
                        "order" = excluded."order",
                        family = excluded.family,
                        genus = excluded.genus
                    WHERE (taxon.scientific_name_full, taxon.scientific_name_canonical, taxon.scientific_name_authorship,
                           taxon.rank, taxon.status, taxon.parent_id, taxon.kingdom, taxon.phylum, taxon.clazz,
                           taxon."order", taxon.family, taxon.genus)
                          IS DISTINCT FROM
                          (excluded.scientific_name_full, excluded.scientific_name_canonical, excluded.scientific_name_authorship,
                           excluded.rank, excluded.status, excluded.parent_id, excluded.kingdom, excluded.phylum, excluded.clazz,
                           excluded."order", excluded.family, excluded.genus)
                    RETURNING (xmax = 0) AS inserted
                )
                SELECT count(*) FILTER (WHERE inserted), count(*) FILTER (WHERE NOT inserted) FROM merged
                """.trimIndent()
            )
            val imported = sql.long("SELECT count(*) FROM coldp_usage_u WHERE accepted")
            val keptOutsideArchive = sql.long(
                "SELECT count(*) FROM taxon t WHERE NOT EXISTS (SELECT 1 FROM coldp_usage_u u WHERE u.id = t.id AND u.accepted)"
            )

            val vernacular = mergeVernacularNames(sql)

            // Checks the deferred parent FK now: PostgreSQL refuses CREATE INDEX on a table that
            // still has pending constraint triggers in the transaction.
            sql.execute("SET CONSTRAINTS ALL IMMEDIATE")
            deferredIndexes.forEach { sql.execute(it) }
            if (initialLoad) {
                sql.execute("ANALYZE taxon")
                sql.execute("ANALYZE taxon_vernacular_name")
            }

            return Either.Right(
                TaxonMergeCounts(
                    duplicateUsages = duplicates,
                    usagesOutsideRoot = outsideRoot,
                    inserted = written.first,
                    updated = written.second,
                    unchanged = imported - written.first - written.second,
                    keptOutsideArchive = keptOutsideArchive,
                    vernacularUnknownTaxon = vernacular.unknownTaxon,
                    vernacularDuplicates = vernacular.duplicates,
                    vernacularWritten = vernacular.written,
                ),
            )
        }

        /**
         * Replaces the names of every imported taxon. Within one (taxon, language) the preferred
         * name is the one contained in the most names of the group (compared accent- and
         * case-folded), then the lowest numeric source id, then the name: a short common name
         * such as "coquelicot" wins over "coquelicot des champs". The rule depends on the content
         * only, never on the order of the file.
         */
        private fun mergeVernacularNames(sql: Sql): VernacularCounts {
            val staged = sql.long("SELECT count(*) FROM coldp_vernacular")
            val unknownTaxon = sql.long(
                "SELECT count(*) FROM coldp_vernacular v WHERE NOT EXISTS (SELECT 1 FROM coldp_usage_u u WHERE u.id = v.taxon_id AND u.accepted)"
            )
            sql.execute(
                """
                CREATE TEMP TABLE coldp_vernacular_u ON COMMIT DROP AS
                SELECT v.taxon_id, v.language, v.name,
                       min(CASE WHEN v.source_id ~ '^[0-9]{1,18}$' THEN v.source_id::bigint ELSE $NO_SOURCE_ORDER END) AS source_order,
                       plantaludum_unaccent(lower(v.name)) AS folded
                FROM coldp_vernacular v
                WHERE EXISTS (SELECT 1 FROM coldp_usage_u u WHERE u.id = v.taxon_id AND u.accepted)
                GROUP BY v.taxon_id, v.language, v.name
                """.trimIndent()
            )
            sql.execute("CREATE INDEX ON coldp_vernacular_u (taxon_id, language)")
            val distinct = sql.long("SELECT count(*) FROM coldp_vernacular_u")
            sql.execute(
                """
                DELETE FROM taxon_vernacular_name n
                WHERE EXISTS (SELECT 1 FROM coldp_usage_u u WHERE u.id = n.taxon_id AND u.accepted)
                """.trimIndent()
            )
            val written = sql.update(
                """
                INSERT INTO taxon_vernacular_name (taxon_id, language, name, preferred)
                SELECT taxon_id, language, name, rn = 1
                FROM (
                    SELECT a.taxon_id, a.language, a.name,
                           row_number() OVER (
                               PARTITION BY a.taxon_id, a.language
                               ORDER BY (
                                   SELECT count(*) FROM coldp_vernacular_u b
                                   WHERE b.taxon_id = a.taxon_id AND b.language = a.language
                                     AND b.folded LIKE '%' || replace(replace(replace(a.folded, '\', '\\'), '%', '\%'), '_', '\_') || '%'
                               ) DESC,
                               a.source_order, a.name
                           ) AS rn
                    FROM coldp_vernacular_u a
                ) ranked
                """.trimIndent()
            )
            return VernacularCounts(
                unknownTaxon = unknownTaxon,
                duplicates = staged - unknownTaxon - distinct,
                written = written.toLong(),
            )
        }

        private fun dropSecondaryIndexes(sql: Sql): List<String> {
            val indexes = sql.rows(
                """
                SELECT i.indexname, i.indexdef FROM pg_indexes i
                WHERE i.schemaname = current_schema() AND i.tablename IN ('taxon', 'taxon_vernacular_name')
                  AND NOT EXISTS (
                      SELECT 1 FROM pg_constraint c
                      WHERE c.conindid = (quote_ident(i.schemaname) || '.' || quote_ident(i.indexname))::regclass
                  )
                """.trimIndent()
            )
            indexes.forEach { (name, _) -> sql.execute("DROP INDEX \"$name\"") }
            log.info("ColDP initial load: {} secondary indexes dropped, recreated after the merge", indexes.size)
            return indexes.map { (_, definition) -> definition }
        }

        fun close() {
            usages.end()
            vernaculars.end()
        }

        /** Cancels a copy still open, so that the connection can roll back. */
        fun abort() {
            usages.cancel()
            vernaculars.cancel()
        }
    }

    private data class VernacularCounts(val unknownTaxon: Long, val duplicates: Long, val written: Long)

    private companion object {
        /** Bound of the parent walk; it only protects against a cycle in the source data. */
        const val MAX_DEPTH = 64

        /** Sort key of a vernacular name whose source id is not a number: after every numeric id. */
        const val NO_SOURCE_ORDER = Long.MAX_VALUE
    }
}

/**
 * Writes rows to a `COPY … FROM STDIN` (text format) in 64 KiB chunks. The copy starts with the
 * first row, and [end] finishes it; a stream without rows never opens a copy.
 */
private class CopyStream(private val connection: Connection, private val sql: String) {
    private var copy: CopyIn? = null
    private val buffer = ByteArrayOutputStream(CHUNK)

    fun write(vararg values: String?) {
        values.forEachIndexed { index, value ->
            if (index > 0) buffer.write('\t'.code)
            buffer.write(value?.escapeCopy()?.toByteArray(Charsets.UTF_8) ?: NULL)
        }
        buffer.write('\n'.code)
        if (buffer.size() >= CHUNK) flush()
    }

    fun end() {
        if (buffer.size() > 0) flush()
        copy?.takeIf { it.isActive }?.endCopy()
    }

    fun cancel() {
        buffer.reset()
        copy?.takeIf { it.isActive }?.cancelCopy()
    }

    private fun flush() {
        val active = copy?.takeIf { it.isActive } ?: connection.unwrap(PGConnection::class.java).copyAPI.copyIn(sql).also { copy = it }
        val bytes = buffer.toByteArray()
        active.writeToCopy(bytes, 0, bytes.size)
        buffer.reset()
    }

    private companion object {
        const val CHUNK = 64 * 1024
        val NULL = "\\N".toByteArray()
    }
}

/** Escapes a value for the text format of `COPY`: backslash, tab, newline and carriage return. */
private fun String.escapeCopy(): String =
    replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

/** Small JDBC helpers bound to the load connection. */
private class Sql(private val connection: Connection) {
    fun execute(statement: String, vararg args: String) {
        connection.prepareStatement(statement).use { ps ->
            args.forEachIndexed { index, arg -> ps.setString(index + 1, arg) }
            ps.execute()
        }
    }

    fun update(statement: String): Int = connection.prepareStatement(statement).use { it.executeUpdate() }

    fun long(statement: String, vararg args: String): Long = connection.prepareStatement(statement).use { ps ->
        args.forEachIndexed { index, arg -> ps.setString(index + 1, arg) }
        ps.executeQuery().use { rows -> rows.next(); rows.getLong(1) }
    }

    fun pair(statement: String): Pair<Long, Long> = connection.prepareStatement(statement).use { ps ->
        ps.executeQuery().use { rows -> rows.next(); rows.getLong(1) to rows.getLong(2) }
    }

    fun rows(statement: String): List<Pair<String, String>> = connection.prepareStatement(statement).use { ps ->
        ps.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1) to rows.getString(2)) } }
    }
}
