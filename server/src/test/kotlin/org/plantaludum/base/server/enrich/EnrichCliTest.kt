package org.plantaludum.base.server.enrich

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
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
            insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status)
            values (:id, :full, :canonical, 'species', 'accepted')
            """.trimIndent()
        )
            .param("id", id.toString())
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
            .param("taxon", taxonId.toString())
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
            insert into observation (taxon_id, gbif_id, event_date, institution_code)
            values (:taxon, :gbif, '2024-05-01', :institution)
            returning id
            """.trimIndent()
        )
            .param("taxon", taxonId.toString())
            .param("gbif", gbifId)
            .param("institution", institutionCode)
            .query(Long::class.java)
            .single()

        jdbcClient.sql(
            """
            insert into observation_media
                (observation_id, type, url, license_type)
            values (:observation, :type, :url, :licence)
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
    fun `media targets include quiz species without observations, not taxa for their photos of unknown licence`() {
        seedTaxon(99201)
        seedQuizSpecies("enrich-fixture-a", 99201)

        seedTaxon(99202)
        seedQuizSpecies("enrich-fixture-a", 99202)
        seedObservation(99202, gbifId = 99_200_002, licence = "UNKNOWN")

        seedTaxon(99203)
        seedQuizSpecies("enrich-fixture-a", 99203)
        seedObservation(99203, gbifId = 99_200_003, licence = "CC_BY")

        val mediaTargets = targets.mediaTargets()

        assertThat(mediaTargets.contains("99201")).isTrue()
        assertThat(mediaTargets.contains("99202")).isFalse()
        assertThat(mediaTargets.contains("99203")).isFalse()
    }

    @Test
    fun `vernacular is not a subcommand`() {
        val exit = CommandLine(enrichCommand, factory).execute("vernacular", "--dry-run")

        assertThat(exit).isEqualTo(CommandLine.ExitCode.USAGE)
    }

    @Test
    fun `media targets include taxa with an observation that has no occurrence detail yet`() {
        seedTaxon(99501)
        seedObservation(99501, gbifId = 99_500_001, licence = "CC_BY", institutionCode = null)
        seedTaxon(99502)
        seedObservation(99502, gbifId = 99_500_002, licence = "CC_BY", institutionCode = "iNaturalist")

        val mediaTargets = targets.mediaTargets()

        assertThat(mediaTargets.contains("99501")).isTrue()
        assertThat(mediaTargets.contains("99502")).isFalse()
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
        assertThat(out.toString()).doesNotContain("unknown_licence")
    }

    @Test
    fun `media targets never include a quiz species id that is not a registered taxon`() {
        seedQuizSpecies("enrich-fixture-unregistered", 99701)

        assertThat(targets.mediaTargets().contains("99701")).isFalse()
    }

    @Test
    fun `a quiz species whose observations belong to its variety is not a media target`() {
        seedTaxon(99801)
        seedQuizSpecies("enrich-fixture-species", 99801)
        seedObservation(99802, gbifId = 99_800_001, licence = "CC_BY")
        jdbcClient.sql("update observation set species_taxon_id = '99801' where gbif_id = 99800001").update()

        assertThat(targets.mediaTargets().contains("99801")).isFalse()
    }

    @Test
    fun `media dry-run accepts a Catalogue of Life id`() {
        val out = ByteArrayOutputStream()
        val original = System.out
        val exit = try {
            System.setOut(PrintStream(out, true))
            CommandLine(enrichCommand, factory).execute("media", "--dry-run", "--taxon", "3W7ZK")
        } finally {
            System.setOut(original)
        }

        assertThat(exit).isEqualTo(0)
        assertThat(out.toString()).contains("WOULD_REFRESH taxon=3W7ZK")
    }
}
