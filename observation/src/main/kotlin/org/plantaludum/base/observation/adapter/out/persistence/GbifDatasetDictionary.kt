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

    fun idOf(datasetKey: String): Short = idsByKey[datasetKey] ?: run {
        jdbcClient.sql("INSERT INTO gbif_observation_dataset (dataset_key) VALUES (:key) ON CONFLICT (dataset_key) DO NOTHING")
            .param("key", datasetKey)
            .update()
        val id = jdbcClient.sql("SELECT id FROM gbif_observation_dataset WHERE dataset_key = :key")
            .param("key", datasetKey)
            .query(Short::class.javaObjectType)
            .single()
        remember(id, datasetKey)
        id
    }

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
