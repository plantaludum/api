package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import java.time.LocalDateTime

class SeederHistoryRepositoryTest : SeederTestSupport() {

    @Autowired lateinit var repository: SeederHistoryRepository
    @Autowired lateinit var jdbc: JdbcAggregateOperations

    @Test
    fun `inserts and reads a history row`() {
        jdbc.insert(SeederHistoryEntity("quiz:demo-quizzes", "DEV", LocalDateTime.now()))

        assertThat(repository.existsById("quiz:demo-quizzes")).isTrue()
        assertThat(repository.findById("quiz:demo-quizzes").get().type).isEqualTo("DEV")

        repository.deleteById("quiz:demo-quizzes")
        assertThat(repository.existsById("quiz:demo-quizzes")).isEqualTo(false)
    }
}