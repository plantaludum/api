package org.plantaludum.base.user.application.mappers

import org.plantaludum.base.user.application.port.`in`.BlockDtoOut
import org.plantaludum.base.user.domain.Block

internal fun Block.toDtoOut(): BlockDtoOut = BlockDtoOut(
    id = id.value,
    blocker = blocker.value,
    blocked = blocked.value,
    createdAt = createdAt,
)
