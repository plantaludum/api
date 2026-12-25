package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/**
 * The PROD editorial seeder is what makes the anonymous catalogue non-empty. These tests pin the
 * contract of that catalogue: three complete GLOBAL quizzes of species resolved in the
 * referential, deterministic ids, an exact `down`, and idempotent replay.
 */
class EditorialQuizzesSeederTest : SeederTestSupport() {

    @Autowired lateinit var runner: SeederRunner
    @Autowired lateinit var jdbcTemplate: JdbcTemplate
    @Autowired lateinit var history: SeederHistoryRepository

    private val seederId = "quiz:editorial-quizzes"
    private val quizIds: List<String> =
        (0 until 3).map { UUID.nameUUIDFromBytes("quiz:editorial-quizzes:$it".toByteArray()).toString() }
    private val editorialAuthor: String =
        UUID.nameUUIDFromBytes("plantaludum:editorial-author".toByteArray()).toString()

    private fun idsInSql(): String = quizIds.joinToString(",") { "'$it'" }

    private fun quizCount(): Int = jdbcTemplate.queryForObject(
        "select count(*) from quiz where id in (${idsInSql()})",
        Int::class.java,
    )!!

    private fun speciesCount(): Int = jdbcTemplate.queryForObject(
        "select count(*) from quiz_species where quiz_id in (${idsInSql()})",
        Int::class.java,
    )!!

    private val editorialTaxonIds = SEED_SPECIES.filter { it.id.startsWith("ED") }.map { it.id }

    @BeforeEach
    fun clean() {
        runner.down(SeederType.PROD, only = seederId)
        history.deleteAll()
    }

    @Test
    fun `up seeds three global editorial quizzes of at least MIN_SPECIES species`() {
        runner.up(SeederType.PROD, only = seederId)

        assertThat(quizCount()).isEqualTo(3)
        assertThat(speciesCount()).isEqualTo(12)

        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from quiz where visibility = 'GLOBAL' and type = 'EDITORIAL' " +
                    "and id in (${idsInSql()})",
                Int::class.java,
            )!!,
        ).isEqualTo(3)

        // Every quiz stays readable: below MIN_SPECIES the domain would drop it from the catalogue.
        assertThat(
            jdbcTemplate.queryForObject(
                "select min(species_per_quiz) from (select quiz_id, count(*) as species_per_quiz " +
                    "from quiz_species where quiz_id in (${idsInSql()}) group by quiz_id) per_quiz",
                Int::class.java,
            )!!,
        ).isGreaterThanOrEqualTo(4)

        // Distinct, fixed creation dates: stable ordering by createdAt DESC on any environment.
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(distinct created_at) from quiz where id in (${idsInSql()})",
                Int::class.java,
            )!!,
        ).isEqualTo(3)

        // A single synthetic editorial author.
        assertThat(
            jdbcTemplate.queryForList(
                "select distinct author from quiz where id in (${idsInSql()})",
                String::class.java,
            ),
        ).containsExactlyInAnyOrder(editorialAuthor)
    }

    private fun seededQuizzes(): List<Map<String, Any?>> = jdbcTemplate.queryForList(
        "select q.id, q.name, q.type, q.visibility, q.author, q.assigned_to, q.language, q.created_at, q.updated_at, " +
            "(select string_agg(qs.taxon_id, ',' order by qs.taxon_id) from quiz_species qs where qs.quiz_id = q.id) as taxa " +
            "from quiz q where q.id in (${idsInSql()}) order by q.id",
    )

    @Test
    fun `each official quiz is French`() {
        runner.up(SeederType.PROD, only = seederId)

        assertThat(
            jdbcTemplate.queryForList("select language from quiz where id in (${idsInSql()})", String::class.java),
        ).containsExactlyInAnyOrder("fra", "fra", "fra")
    }

    @Test
    fun `a replay gives identical quizzes`() {
        runner.up(SeederType.PROD, only = seederId)
        val first = seededQuizzes()
        assertThat(first.size).isEqualTo(3)

        runner.replay(seederId)

        assertThat(seededQuizzes()).isEqualTo(first)
    }

    @Test
    fun `every seeded species points at a registered taxon, named from the referential`() {
        runner.up(SeederType.PROD, only = seederId)

        // No seeded species may be missing its taxon row...
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from quiz_species qs where qs.quiz_id in (${idsInSql()}) " +
                    "and not exists (select 1 from taxon t where t.id = qs.taxon_id)",
                Int::class.java,
            )!!,
        ).isEqualTo(0)

        // The French names are those of the referential: Hepatica nobilis has none and keeps none.
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from quiz_species qs where qs.quiz_id in (${idsInSql()}) " +
                    "and not exists (select 1 from taxon_vernacular_name tvn " +
                    "where tvn.taxon_id = qs.taxon_id and tvn.language = 'fra')",
                Int::class.java,
            )!!,
        ).isEqualTo(1)

        // The eight-taxon pool is registered, all of it in French.
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(distinct qs.taxon_id) from quiz_species qs where qs.quiz_id in (${idsInSql()})",
                Int::class.java,
            )!!,
        ).isEqualTo(8)
    }

    @Test
    fun `down removes exactly the editorial quizzes and leaves the taxa in place`() {
        runner.up(SeederType.PROD, only = seederId)
        assertThat(quizCount()).isEqualTo(3)

        runner.down(SeederType.PROD, only = seederId)

        assertThat(quizCount()).isEqualTo(0)
        // Taxa are shared reference data the seeder does not own.
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from taxon where id in (${editorialTaxonIds.joinToString(",") { "'$it'" }})",
                Int::class.java,
            )!!,
        ).isEqualTo(8)
    }

    @Test
    fun `replay restores the three quizzes and a second up adds no duplicate`() {
        runner.up(SeederType.PROD, only = seederId)
        runner.down(SeederType.PROD, only = seederId)
        assertThat(quizCount()).isEqualTo(0)

        runner.replay(seederId)
        assertThat(quizCount()).isEqualTo(3)

        // Already-applied seeders are skipped through the history ledger, never re-inserted.
        val result = runner.up(SeederType.PROD, only = seederId)
        assertThat(result.map { it.action.name }).isEqualTo(listOf("SKIPPED"))
        assertThat(quizCount()).isEqualTo(3)
    }

    @Test
    fun `up fails without the referential and seeds nothing`() {
        jdbcTemplate.update("update taxon set scientific_name_canonical = 'Renamed hepatica' where id = 'ED1'")
        try {
            val failure = runCatching { runner.up(SeederType.PROD, only = seederId) }

            assertThat(failure.exceptionOrNull()?.message.orEmpty().contains("./ingest coldp")).isEqualTo(true)
            assertThat(quizCount()).isEqualTo(0)
        } finally {
            jdbcTemplate.update("update taxon set scientific_name_canonical = 'Hepatica nobilis' where id = 'ED1'")
        }
    }
}
