package org.plantaludum.base.server.enrich

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

/**
 * Read-only selection queries for the `enrich` operations CLI.
 *
 * These are operational queries spanning several contexts' tables (`quiz_species`, `observation`,
 * `observation_media`, `taxon`, `taxon_vernacular_name`), so they live in the server composition
 * module rather than widening the `*-api` contracts with three single-purpose SELECTs. The refresh
 * behaviour itself always goes through `ObservationApi` / `TaxonApi`.
 */
@Component
class EnrichmentTargets(
    private val jdbcClient: JdbcClient,
) {

    data class EnrichmentStatus(
        val quizSpeciesWithoutObservation: Int,
        val taxaWithoutObservation: Int,
        val mediaWithUnknownLicence: Int,
        val taxaWithoutFrenchName: Int,
    )

    /** Diagnostic: "never attempted" vs "nothing at the source" per refresh state. */
    fun mediaRefreshStates(): Map<String, Int> = jdbcClient.sql(
        "select last_outcome as state, count(*) as n from taxon_media_refresh group by 1 order by 1"
    ).query { rs, _ -> rs.getString("state") to rs.getInt("n") }.list().toMap()

    /** Diagnostic: outcomes recorded on the taxon rows (NULL = never attempted, not listed). */
    fun vernacularLookupStates(): Map<String, Int> = jdbcClient.sql(
        """
        select vernacular_lookup_outcome as state, count(*) as n
          from taxon
         where vernacular_lookup_outcome is not null
         group by 1
         order by 1
        """.trimIndent()
    ).query { rs, _ -> rs.getString("state") to rs.getInt("n") }.list().toMap()

    /** A ∪ C: taxa with a quiz species but no cached observation, plus taxa with an unknown media licence. */
    fun mediaTargets(): List<Long> = jdbcClient.sql(
        """
        select taxon_id from (
            select qs.taxon_id
              from quiz_species qs
             where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id)
            union
            select o.taxon_id
              from observation o
              join observation_media m on m.observation_id = o.id
             where m.license_type = 'UNKNOWN'
        ) targets
        order by taxon_id
        """.trimIndent()
    ).query(Long::class.java).list().mapNotNull { it }

    /** B: every registered taxon with no French vernacular name. */
    fun vernacularTargets(): List<Long> = jdbcClient.sql(
        """
        select t.id
          from taxon t
         where not exists (
             select 1 from taxon_vernacular_name v
              where v.taxon_id = t.id and v.language = 'fra'
         )
         order by t.id
        """.trimIndent()
    ).query(Long::class.java).list().mapNotNull { it }

    fun status(): EnrichmentStatus = jdbcClient.sql(
        """
        select
            (select count(*)
               from quiz_species qs
              where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id))
                as quiz_species_without_observation,
            (select count(distinct qs.taxon_id)
               from quiz_species qs
              where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id))
                as taxa_without_observation,
            (select count(*) from observation_media where license_type = 'UNKNOWN')
                as media_with_unknown_licence,
            (select count(*)
               from taxon t
              where not exists (
                  select 1 from taxon_vernacular_name v
                   where v.taxon_id = t.id and v.language = 'fra'))
                as taxa_without_french_name
        """.trimIndent()
    ).query { rs, _ ->
        EnrichmentStatus(
            quizSpeciesWithoutObservation = rs.getInt("quiz_species_without_observation"),
            taxaWithoutObservation = rs.getInt("taxa_without_observation"),
            mediaWithUnknownLicence = rs.getInt("media_with_unknown_licence"),
            taxaWithoutFrenchName = rs.getInt("taxa_without_french_name"),
        )
    }.single()
}
