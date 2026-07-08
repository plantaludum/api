package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

class SeederIdCandidatesTest : SeederTestSupport() {

    @Autowired lateinit var candidates: SeederIdCandidates

    @Test
    fun `yields the live seeder ids`() {
        assertThat(candidates.toList()).contains("quiz:demo-quizzes")
    }
}
