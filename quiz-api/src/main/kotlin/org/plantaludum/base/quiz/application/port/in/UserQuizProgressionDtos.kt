package org.plantaludum.base.quiz.application.port.`in`

import java.time.LocalDateTime

// Out
data class UserQuizProgressionDtoOut(
    val id: String,
    val userId: String,
    val quizId: String,
    val bestScore: Long,
    val timesPlayed: Long,
    val lastPlayedAt: LocalDateTime,
)
