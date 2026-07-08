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
        assertThat(quizCount()).isEqualTo(10)

        runner.down(SeederType.DEV, only = "quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(0)

        runner.replay("quiz:demo-quizzes")
        assertThat(quizCount()).isEqualTo(10)
    }
}
