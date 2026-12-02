package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate

class DemoQuizzesSeederTest : SeederTestSupport() {

    @Autowired lateinit var runner: SeederRunner
    @Autowired lateinit var jdbcTemplate: JdbcTemplate
    @Autowired lateinit var history: SeederHistoryRepository

    private fun quizCount(): Int = jdbcTemplate.queryForObject("select count(*) from quiz", Int::class.java)!!

    @BeforeEach
    fun clean() {
        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        history.deleteAll()
    }

    @Test
    fun `up seeds quizzes, down removes them, replay restores them`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(30)

        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(0)

        runner.replay("quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(30)
    }

    @Test
    fun `up seeds 30 GLOBAL quizzes with distinct dates and 4 to 10 species`() {
        runner.up(SeederType.DEV, only = "quiz:demo-quizzes")

        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from quiz where visibility = 'GLOBAL' and type = 'USER_REGISTERED'",
                Int::class.java,
            )!!,
        ).isEqualTo(30)

        assertThat(
            jdbcTemplate.queryForObject("select count(distinct created_at) from quiz", Int::class.java)!!,
        ).isEqualTo(30)

        val minSpecies = jdbcTemplate.queryForObject(
            "select min(species_per_quiz) from (select quiz_id, count(*) as species_per_quiz " +
                "from quiz_species group by quiz_id) per_quiz",
            Int::class.java,
        )!!
        val maxSpecies = jdbcTemplate.queryForObject(
            "select max(species_per_quiz) from (select quiz_id, count(*) as species_per_quiz " +
                "from quiz_species group by quiz_id) per_quiz",
            Int::class.java,
        )!!
        assertThat(minSpecies).isEqualTo(4)
        assertThat(maxSpecies).isEqualTo(10)
    }
}
