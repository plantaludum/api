package org.plantaludum.base.user.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

// In
@Schema(description = "Request body to block a user.")
data class BlockUserDtoIn(
    @get:Schema(description = "Id of the user to block.", example = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e")
    val blockedUserId: String,
)

// Out
@Schema(description = "A block placed by one user on another.")
data class BlockDtoOut(
    @get:Schema(description = "Unique block id.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val id: String,
    @get:Schema(description = "Id of the user who placed the block.")
    val blocker: String,
    @get:Schema(description = "Id of the user who was blocked.")
    val blocked: String,
    @get:Schema(description = "When the block was created.")
    val createdAt: LocalDateTime,
)
