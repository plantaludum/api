package org.plantaludum.base.quiz.application.port.`in`

import java.time.LocalDateTime

// In
data class LikeQuizDtoIn(val quizId: String)

// Out
data class UserQuizLikeDtoOut(
    val id: String,
    val userId: String,
    val quizId: String,
    val likedAt: LocalDateTime,
)
