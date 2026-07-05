package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.base.user.domain.Block
import org.plantaludum.common.workflow.WorkflowError

internal interface FindBlockPort {
    suspend fun findByBlockerAndBlocked(blockerId: String, blockedId: String): Either<WorkflowError, Block?>
    suspend fun findByBlocker(blockerId: String): Either<WorkflowError, List<Block>>
}
