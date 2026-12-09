package org.plantaludum.base.server.enrich

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.plantaludum.base.server.seeder.SeederTestSupport
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import picocli.CommandLine
import java.io.ByteArrayOutputStream
import java.io.PrintStream

/**
 * Exercises the CLI tree against a migrated Testcontainers PostgreSQL. Selection is asserted on
 * real fixtures; the dry-run test proves no refresh (hence no GBIF call) happens.
 */
class EnrichCliTest : SeederTestSupport() {

    @Autowired lateinit var factory: CommandLine.IFactory
    @Autowired lateinit var enrichCommand: EnrichCommand
    @Autowired lateinit var targets: EnrichmentTargets
    @Autowired lateinit var jdbcClient: JdbcClient

    private fun seedTaxon(id: Long) {
        jdbcClient.sql(
            """
            insert into taxon (id, scientific_name_full, scientific_name_canonical)
            values (:id, :full, :canonical)
            """.trimIndent()
        )
            .param("id", id)
            .param("full", "Testus $id L.")
            .param("canonical", "Testus $id")
            .update()
    }

    private fun seedQuizSpecies(quizId: String, taxonId: Long) {
        jdbcClient.sql(
            """
            insert into quiz (id, name, type, visibility, created_at, updated_at)
            values (:id, 'Enrich fixture', 'SYSTEM_GENERATED', 'PUBLIC', now(), now())
            on conflict (id) do nothing
            """.trimIndent()
        ).param("id", quizId).update()
        jdbcClient.sql("insert into quiz_species (quiz_id, taxon_id) values (:quiz, :taxon)")
            .param("quiz", quizId)
            .param("taxon", taxonId)
            .update()
    }

    private fun seedObservation(
        taxonId: Long,
        gbifId: Long,
        licence: String,
        institutionCode: String? = "iNaturalist",
        mediaType: String = "STILL_IMAGE",
    ) {
        val observationId = jdbcClient.sql(
            """
            insert into observation (taxon_id, gbif_id, event_date, verification_status, institution_code)
            values (:taxon, :gbif, '2024-05-01', 'UNVERIFIED', :institution)
            returning id
            """.trimIndent()
        )
            .param("taxon", taxonId)
            .param("gbif", gbifId)
            .param("institution", institutionCode)
            .query(Long::class.java)
            .single()

        jdbcClient.sql(
            """
            insert into observation_media
                (observation_id, type, url, license_type, license_attribution_required)
            values (:observation, :type, :url, :licence, true)
            """.trimIndent()
        )
            .param("observation", observationId)
            .param("type", mediaType)
            .param("url", "https://example.org/$gbifId.jpg")
            .param("licence", licence)
            .update()
    }

    @Test
    fun `status exits 0`() {
        assertThat(CommandLine(enrichCommand, factory).execute("status")).isEqualTo(0)
    }

    @Test
    fun `media dry-run lists a single requested taxon without refreshing it`() {
        seedTaxon(99101)
        val out = ByteArrayOutputStream()
        val original = System.out
        val exit = try {
            System.setOut(PrintStream(out, true))
            CommandLine(enrichCommand, factory).execute("media", "--dry-run", "--taxon", "99101")
        } finally {
            System.setOut(original)
        }

        assertThat(exit).isEqualTo(0)
        assertThat(out.toString()).contains("WOULD_REFRESH taxon=99101")
    }

    @Test
    fun `media targets union missing observations and unknown licences`() {
        seedTaxon(99201)
        seedQuizSpecies("enrich-fixture-a", 99201)

        seedTaxon(99202)
        seedQuizSpecies("enrich-fixture-a", 99202)
        seedObservation(99202, gbifId = 99_200_002, licence = "UNKNOWN")

        seedTaxon(99203)
        seedQuizSpecies("enrich-fixture-a", 99203)
        seedObservation(99203, gbifId = 99_200_003, licence = "CC_BY")

        val mediaTargets = targets.mediaTargets()

        assertThat(mediaTargets.contains(99201L)).isTrue()
        assertThat(mediaTargets.contains(99202L)).isTrue()
        assertThat(mediaTargets.contains(99203L)).isFalse()
    }

    @Test
    fun `vernacular dry-run lists a single requested taxon without refreshing it`() {
        seedTaxon(99401)
        val out = ByteArrayOutputStream()
        val original = System.out
        val exit = try {
            System.setOut(PrintStream(out, true))
            CommandLine(enrichCommand, factory).execute("vernacular", "--dry-run", "--taxon", "99401")
        } finally {
            System.setOut(original)
        }

        assertThat(exit).isEqualTo(0)
        assertThat(out.toString()).contains("WOULD_REFRESH taxon=99401")
    }

    @Test
    fun `vernacular targets are the taxa without a French name`() {
        seedTaxon(99301)
        jdbcClient.sql(
            "insert into taxon_vernacular_name (taxon_id, language, name, preferred) values (99301, 'fra', 'Test', true)"
        ).update()
        seedTaxon(99302)

        val vernacularTargets = targets.vernacularTargets()

        assertThat(vernacularTargets.contains(99301L)).isFalse()
        assertThat(vernacularTargets.contains(99302L)).isTrue()
    }

    @Test
    fun `media targets include taxa with an observation that has no occurrence detail yet`() {
        seedTaxon(99501)
        seedObservation(99501, gbifId = 99_500_001, licence = "CC_BY", institutionCode = null)
        seedTaxon(99502)
        seedObservation(99502, gbifId = 99_500_002, licence = "CC_BY", institutionCode = "iNaturalist")

        val mediaTargets = targets.mediaTargets()

        assertThat(mediaTargets.contains(99501L)).isTrue()
        assertThat(mediaTargets.contains(99502L)).isFalse()
    }

    @Test
    fun `status counts observations without detail and without a displayable image`() {
        val before = targets.status()
        seedTaxon(99601)
        seedObservation(99601, gbifId = 99_600_001, licence = "CC_BY", institutionCode = null)
        seedObservation(99601, gbifId = 99_600_002, licence = "ALL_RIGHTS_RESERVED")

        val after = targets.status()

        assertThat(after.observationsWithoutDetail - before.observationsWithoutDetail).isEqualTo(1)
        assertThat(after.observationsWithoutDisplayableMedia - before.observationsWithoutDisplayableMedia).isEqualTo(1)

        val out = ByteArrayOutputStream()
        val original = System.out
        try {
            System.setOut(PrintStream(out, true))
            CommandLine(enrichCommand, factory).execute("status")
        } finally {
            System.setOut(original)
        }
        assertThat(out.toString()).contains("observations_without_detail")
        assertThat(out.toString()).contains("observations_without_displayable_media")
    }

    @Test
    fun `media targets never include a quiz species id that is not a registered taxon`() {
        seedQuizSpecies("enrich-fixture-unregistered", 99701)

        assertThat(targets.mediaTargets().contains(99701L)).isFalse()
    }
}
