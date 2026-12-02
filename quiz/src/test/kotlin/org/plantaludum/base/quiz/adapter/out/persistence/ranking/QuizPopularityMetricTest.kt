package org.plantaludum.base.quiz.adapter.out.persistence.ranking

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

class QuizPopularityMetricTest {

    @Test
    fun `v1 popularity is the count of COMPLETED games per quiz`() {
        assertThat(CompletedGamesPopularity().scoreSql()).isEqualTo(
            "SELECT quiz_id, COUNT(*) AS score FROM quiz_game WHERE status = 'COMPLETED' GROUP BY quiz_id",
        )
    }
}
