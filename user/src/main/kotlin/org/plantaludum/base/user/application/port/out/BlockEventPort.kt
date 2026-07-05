package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.base.user.application.port.`in`.BlockEvent
import org.plantaludum.common.workflow.WorkflowError

interface BlockEventPort {
    suspend fun <T : BlockEvent> handle(event: T): Either<WorkflowError, T>
}
