package org.plantaludum.base.speciesdescription.adapter.out.persistence

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import kotlinx.coroutines.CancellationException
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionBulkLoadPort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionLoadSession
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionMergeCounts
import org.plantaludum.base.speciesdescription.application.port.out.StagedValue
import org.plantaludum.common.ext.withContextIO
import org.postgresql.PGConnection
import org.postgresql.copy.CopyIn
import java.io.ByteArrayOutputStream
import java.sql.Connection
import javax.sql.DataSource

/**
 * Loads description values through a temporary staging table filled with `COPY`, then merges it
 * into `taxon_description_value`, `description_source` and `taxon_description_value_source` with
 * set-based SQL, all in one transaction on one connection. Rows go to the `COPY` stream in small
 * buffers, so memory does not depend on the size of the export.
 */
internal class DescriptionBulkLoader(
    private val dataSource: DataSource,
) : DescriptionBulkLoadPort {

    override suspend fun <T> load(block: (DescriptionLoadSession) -> Either<DescriptionFailure, T>): Either<DescriptionFailure, T> = withContextIO {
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
            DescriptionFailure.Unavailable("Description load failed, nothing written: ${ex.describe()}").left()
        }
    }

    private class Session(private val connection: Connection) : DescriptionLoadSession {
        private val values: CopyStream

        init {
            // The sources of a value travel in one column, as JSON, because a connection carries
            // one COPY at a time: a second staging table would end and reopen a copy at each line.
            execute(
                """
                CREATE TEMP TABLE botascopia_value (
                    line BIGINT, taxon_id VARCHAR(32), path TEXT, field_path TEXT, value TEXT, verified BOOLEAN, sources TEXT
                ) ON COMMIT DROP
                """.trimIndent(),
            )
            values = CopyStream(connection, "COPY botascopia_value FROM STDIN")
        }

        override fun stage(value: StagedValue) {
            values.write(
                value.line.toString(),
                value.taxonId,
                value.path.value,
                value.fieldPath.value,
                FieldValueJson.encode(value.value),
                value.verified.toString(),
                FieldValueJson.encodeSources(value.sources),
            )
        }

        override fun merge(): Either<DescriptionFailure, DescriptionMergeCounts> {
            values.end()
            val staged = long("SELECT count(*) FROM botascopia_value")
            // The last line of the file wins when two lines give a value to one taxon and path.
            execute(
                """
                CREATE TEMP TABLE botascopia_value_u ON COMMIT DROP AS
                SELECT DISTINCT ON (taxon_id, path)
                       taxon_id, path, field_path, value::jsonb AS value, verified, sources::jsonb AS sources
                FROM botascopia_value
                ORDER BY taxon_id, path, line DESC
                """.trimIndent(),
            )
            execute("CREATE INDEX ON botascopia_value_u (taxon_id, path)")
            execute("ANALYZE botascopia_value_u")
            val kept = long("SELECT count(*) FROM botascopia_value_u")

            // Statistics are taken after each fill: the tables of this transaction have none, and
            // a join planned without them reads one table once per row of the other.
            execute(
                """
                CREATE TEMP TABLE botascopia_source ON COMMIT DROP AS
                SELECT u.taxon_id, u.path, e.position, e.source->>'kind' AS kind, e.source->>'reference' AS reference
                FROM botascopia_value_u u
                CROSS JOIN LATERAL jsonb_array_elements(u.sources) WITH ORDINALITY AS e(source, position)
                """.trimIndent(),
            )
            execute("ANALYZE botascopia_source")
            execute(
                """
                INSERT INTO description_source (kind, reference)
                SELECT DISTINCT kind, reference FROM botascopia_source
                ON CONFLICT (kind, md5(reference)) DO NOTHING
                """.trimIndent(),
            )
            execute("ANALYZE description_source")
            execute(
                """
                CREATE TEMP TABLE botascopia_source_ids ON COMMIT DROP AS
                SELECT b.taxon_id, b.path, array_agg(s.id ORDER BY b.position) AS source_ids
                FROM botascopia_source b
                JOIN description_source s
                  ON s.kind = b.kind AND md5(s.reference) = md5(b.reference) AND s.reference = b.reference
                GROUP BY b.taxon_id, b.path
                """.trimIndent(),
            )
            execute("ANALYZE botascopia_source_ids")
            // The action compares the sources too, in their order: a value whose sources alone
            // changed is an update.
            execute(
                """
                CREATE TEMP TABLE botascopia_plan ON COMMIT DROP AS
                SELECT u.taxon_id, u.path, u.field_path, u.value, u.verified,
                       coalesce(i.source_ids, '{}'::bigint[]) AS source_ids,
                       v.id AS value_id,
                       CASE
                           WHEN v.id IS NULL THEN 'insert'
                           WHEN v.field_path <> u.field_path OR v.value <> u.value OR v.verified <> u.verified
                             OR v.origin <> '$BOTASCOPIA'
                             OR coalesce(x.source_ids, '{}'::bigint[]) <> coalesce(i.source_ids, '{}'::bigint[])
                           THEN 'update'
                           ELSE 'unchanged'
                       END AS action
                FROM botascopia_value_u u
                LEFT JOIN botascopia_source_ids i ON i.taxon_id = u.taxon_id AND i.path = u.path
                LEFT JOIN taxon_description_value v ON v.taxon_id = u.taxon_id AND v.path = u.path
                LEFT JOIN (
                    SELECT l.value_id, array_agg(l.source_id ORDER BY l.position) AS source_ids
                    FROM taxon_description_value_source l
                    GROUP BY l.value_id
                ) x ON x.value_id = v.id
                """.trimIndent(),
            )
            execute("CREATE INDEX ON botascopia_plan (taxon_id, path)")
            execute("ANALYZE botascopia_plan")

            val updated = update(
                """
                UPDATE taxon_description_value v
                SET field_path = p.field_path, value = p.value, verified = p.verified, origin = '$BOTASCOPIA', updated_at = now()
                FROM botascopia_plan p
                WHERE p.action = 'update' AND v.id = p.value_id
                """.trimIndent(),
            )
            execute(
                """
                DELETE FROM taxon_description_value_source l
                USING botascopia_plan p
                WHERE p.action = 'update' AND l.value_id = p.value_id
                """.trimIndent(),
            )
            val inserted = update(
                """
                INSERT INTO taxon_description_value (taxon_id, path, field_path, value, verified, origin, updated_at)
                SELECT taxon_id, path, field_path, value, verified, '$BOTASCOPIA', now()
                FROM botascopia_plan WHERE action = 'insert'
                """.trimIndent(),
            )
            execute("ANALYZE taxon_description_value")
            execute(
                """
                INSERT INTO taxon_description_value_source (value_id, position, source_id)
                SELECT v.id, s.position - 1, s.source_id
                FROM botascopia_plan p
                JOIN taxon_description_value v ON v.taxon_id = p.taxon_id AND v.path = p.path
                CROSS JOIN LATERAL unnest(p.source_ids) WITH ORDINALITY AS s(source_id, position)
                WHERE p.action IN ('insert', 'update')
                """.trimIndent(),
            )
            val keptOutsideFile = long(
                """
                SELECT count(*) FROM taxon_description_value v
                WHERE v.origin = '$BOTASCOPIA'
                  AND NOT EXISTS (SELECT 1 FROM botascopia_plan p WHERE p.taxon_id = v.taxon_id AND p.path = v.path)
                """.trimIndent(),
            )
            return DescriptionMergeCounts(
                duplicates = staged - kept,
                inserted = inserted.toLong(),
                updated = updated.toLong(),
                unchanged = kept - inserted - updated,
                keptOutsideFile = keptOutsideFile,
            ).right()
        }

        fun close() = values.end()

        /** Cancels a copy still open, so that the connection can roll back. */
        fun abort() = values.cancel()

        private fun execute(statement: String) {
            connection.createStatement().use { it.execute(statement) }
        }

        private fun update(statement: String): Int = connection.createStatement().use { it.executeUpdate(statement) }

        private fun long(statement: String): Long =
            connection.createStatement().use { it.executeQuery(statement).use { rows -> rows.next(); rows.getLong(1) } }
    }

    private companion object {
        const val BOTASCOPIA = "BOTASCOPIA"
    }
}

/**
 * Writes rows to a `COPY … FROM STDIN` (text format) in 64 KiB chunks. The copy starts with the
 * first row, and [end] finishes it; a stream without rows never opens a copy.
 */
private class CopyStream(private val connection: Connection, private val sql: String) {
    private var copy: CopyIn? = null
    private val buffer = ByteArrayOutputStream(CHUNK)

    fun write(vararg values: String) {
        values.forEachIndexed { index, value ->
            if (index > 0) buffer.write('\t'.code)
            buffer.write(value.escapeCopy().toByteArray(Charsets.UTF_8))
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
    }
}

/** Escapes a value for the text format of `COPY`: backslash, tab, newline and carriage return. */
private fun String.escapeCopy(): String =
    replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")
