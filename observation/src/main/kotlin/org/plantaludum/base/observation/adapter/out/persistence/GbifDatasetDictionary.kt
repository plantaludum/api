package org.plantaludum.base.observation.adapter.out.persistence

import org.springframework.jdbc.core.simple.JdbcClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Ids of the `gbif_observation_dataset` dictionary, which replaces a dataset key repeated on every
 * observation. The table holds a handful of rows, so an entry read once stays in memory; a key is
 * added the first time an observation of its dataset is written. Rows are never deleted, so a
 * cached entry cannot go stale.
 */
internal class GbifDatasetDictionary(private val jdbcClient: JdbcClient) {
    private val idsByKey = ConcurrentHashMap<String, Short>()
    private val keysById = ConcurrentHashMap<Short, String>()

    // An id added here is not cached: the caller's transaction can still roll the row back.
    fun idOf(datasetKey: String): Short = idsByKey[datasetKey]
        ?: findId(datasetKey)?.also { remember(it, datasetKey) }
        ?: run {
            addDatasetKey(jdbcClient, datasetKey)
            checkNotNull(findId(datasetKey))
        }

    private fun findId(datasetKey: String): Short? =
        jdbcClient.sql("SELECT id FROM gbif_observation_dataset WHERE dataset_key = :key")
            .param("key", datasetKey)
            .query(Short::class.javaObjectType)
            .optional()
            .orElse(null)

    fun keyOf(id: Short): String = keysById[id] ?: run {
        val key = jdbcClient.sql("SELECT dataset_key FROM gbif_observation_dataset WHERE id = :id")
            .param("id", id)
            .query(String::class.java)
            .single()
        remember(id, key)
        key
    }

    private fun remember(id: Short, key: String) {
        idsByKey[key] = id
        keysById[id] = key
    }
}

/**
 * Inserts the key only when it is absent: `ON CONFLICT` alone takes an identity value before it sees
 * the conflict, and the `SMALLINT` sequence would run out after enough writes of known datasets.
 */
internal fun addDatasetKey(jdbcClient: JdbcClient, datasetKey: String) {
    jdbcClient.sql(
        """
        INSERT INTO gbif_observation_dataset (dataset_key)
        SELECT :key WHERE NOT EXISTS (SELECT FROM gbif_observation_dataset WHERE dataset_key = :key)
        ON CONFLICT (dataset_key) DO NOTHING
        """.trimIndent(),
    ).param("key", datasetKey).update()
}
