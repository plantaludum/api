package org.plantaludum.base.taxon.application.port.out

import arrow.core.Either
import org.plantaludum.base.taxon.application.port.`in`.TaxonEvent
import org.plantaludum.common.workflow.WorkflowError

interface TaxonEventPort {
    suspend fun <T: TaxonEvent> handle(event: T): Either<WorkflowError, T>
}
