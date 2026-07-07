package org.plantaludum.base.quiz.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

// In
@Schema(description = "Request body to like a quiz.")
data class LikeQuizDtoIn(
    @get:Schema(description = "Id of the quiz to like.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val quizId: String,
)

// Out
@Schema(description = "A user's like on a quiz.")
data class UserQuizLikeDtoOut(
    @get:Schema(description = "Unique like id.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val id: String,
    @get:Schema(description = "Id of the user who liked the quiz.")
    val userId: String,
    @get:Schema(description = "Id of the liked quiz.")
    val quizId: String,
    @get:Schema(description = "When the like was recorded.")
    val likedAt: LocalDateTime,
)
