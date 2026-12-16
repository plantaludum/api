package org.plantaludum.base.server.enrich

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

/**
 * Read-only selection queries for the `enrich` operations CLI.
 *
 * These are operational queries spanning several contexts' tables (`quiz_species`, `observation`,
 * `observation_media`, `taxon`), so they live in the server composition
 * module rather than widening the `*-api` contracts with three single-purpose SELECTs. The refresh
 * behaviour itself always goes through `ObservationApi`.
 */
@Component
class EnrichmentTargets(
    private val jdbcClient: JdbcClient,
) {

    data class EnrichmentStatus(
        val quizSpeciesWithoutObservation: Int,
        val taxaWithoutObservation: Int,
        val mediaWithUnknownLicence: Int,
        /**
         * Observations without any of the four occurrence details (time, place name, institution,
         * source URL). A record that GBIF publishes without them stays counted after a successful
         * refresh, so this counter does not reach 0 and a later `--force` asks GBIF again for it.
         */
        val observationsWithoutDetail: Int,
        /** Observations whose media hold no image the app may show (kept, never deleted automatically). */
        val observationsWithoutDisplayableMedia: Int,
    )

    /** Diagnostic: "never attempted" vs "nothing at the source" per refresh state. */
    fun mediaRefreshStates(): Map<String, Int> = jdbcClient.sql(
        "select last_outcome as state, count(*) as n from taxon_media_refresh group by 1 order by 1"
    ).query { rs, _ -> rs.getString("state") to rs.getInt("n") }.list().toMap()

    /**
     * A ∪ C ∪ D: registered taxa with a quiz species but no cached observation (as exact taxon or
     * as species, the rule the quiz detail reads with), taxa with an unknown media
     * licence, and taxa with an observation that has none of the occurrence details yet.
     */
    fun mediaTargets(): List<String> = jdbcClient.sql(
        """
        select taxon_id from (
            -- Registered taxa only: a quiz may reference an id that is not a taxon, and GBIF
            -- must not be asked for it.
            select qs.taxon_id
              from quiz_species qs
              join taxon t on t.id = qs.taxon_id
             where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id or o.species_taxon_id = qs.taxon_id)
            union
            select o.taxon_id
              from observation o
              join observation_media m on m.observation_id = o.id
             where m.license_type = 'UNKNOWN'
            union
            select o.taxon_id
              from observation o
             where o.event_time is null
               and o.locality is null
               and o.institution_code is null
               and o.source_url is null
        ) targets
        order by taxon_id
        """.trimIndent()
    ).query(String::class.java).list().mapNotNull { it }

    fun status(): EnrichmentStatus = jdbcClient.sql(
        """
        select
            (select count(*)
               from quiz_species qs
              where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id or o.species_taxon_id = qs.taxon_id))
                as quiz_species_without_observation,
            (select count(distinct qs.taxon_id)
               from quiz_species qs
              where not exists (select 1 from observation o where o.taxon_id = qs.taxon_id or o.species_taxon_id = qs.taxon_id))
                as taxa_without_observation,
            (select count(*) from observation_media where license_type = 'UNKNOWN')
                as media_with_unknown_licence,
            (select count(*)
               from observation o
              where o.event_time is null
                and o.locality is null
                and o.institution_code is null
                and o.source_url is null)
                as observations_without_detail,
            (select count(*)
               from observation o
              where not exists (
                  select 1 from observation_media m
                   where m.observation_id = o.id
                     and m.type = 'STILL_IMAGE'
                     and m.license_type not in ('ALL_RIGHTS_RESERVED', 'NO_DERIVATIVES')))
                as observations_without_displayable_media
        """.trimIndent()
    ).query { rs, _ ->
        EnrichmentStatus(
            quizSpeciesWithoutObservation = rs.getInt("quiz_species_without_observation"),
            taxaWithoutObservation = rs.getInt("taxa_without_observation"),
            mediaWithUnknownLicence = rs.getInt("media_with_unknown_licence"),
            observationsWithoutDetail = rs.getInt("observations_without_detail"),
            observationsWithoutDisplayableMedia = rs.getInt("observations_without_displayable_media"),
        )
    }.single()
}
