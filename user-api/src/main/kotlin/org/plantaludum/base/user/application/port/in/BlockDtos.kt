package org.plantaludum.base.user.application.port.`in`

import java.time.LocalDateTime

// In
data class BlockUserDtoIn(val blockedUserId: String)

// Out
data class BlockDtoOut(
    val id: String,
    val blocker: String,
    val blocked: String,
    val createdAt: LocalDateTime,
)
