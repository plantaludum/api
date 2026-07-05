package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.BlockDtoOut
import org.plantaludum.base.user.application.port.`in`.BlockEvent
import org.plantaludum.base.user.application.port.`in`.BlockedUsersRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.UserBlockedEvent
import org.plantaludum.base.user.application.port.`in`.UserUnblockedEvent
import org.plantaludum.base.user.application.port.out.BlockEventPort
import org.plantaludum.base.user.application.port.out.FindBlockPort
import org.plantaludum.base.user.domain.Block
import org.plantaludum.base.user.domain.BlockId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.jdbc.core.JdbcAggregateOperations

internal class BlockPersistenceAdapter(
    private val blockRepository: BlockRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
) : FindBlockPort, BlockEventPort {

    override suspend fun findByBlockerAndBlocked(blockerId: String, blockedId: String): Either<WorkflowError, Block?> = withContextIO {
        either {
            val entity = workflowBoundary { blockRepository.findByBlockerAndBlocked(blockerId, blockedId) }
                ?: return@either null
            entity.toDomain().bind()
        }
    }

    override suspend fun findByBlocker(blockerId: String): Either<WorkflowError, List<Block>> = withContextIO {
        either {
            workflowBoundary { blockRepository.findByBlocker(blockerId) }.map { it.toDomain().bind() }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : BlockEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is UserBlockedEvent -> {
                    workflowBoundary { jdbcAggregateOperations.insert(event.block.toEntity()) }
                    event
                }
                is UserUnblockedEvent -> {
                    workflowBoundary {
                        blockRepository.findByBlockerAndBlocked(event.blockerId, event.blockedId)
                            ?.let { blockRepository.deleteById(it.id) }
                    }
                    event
                }
                is BlockedUsersRetrievedEvent ->
                    raise(ServerError("BlockedUsersRetrievedEvent is not a persistable event"))
            }
        }
    }

    private fun BlockEntity.toDomain(): Either<WorkflowError, Block> =
        either<ValidationErrors, Block> {
            Block.of(BlockId.of(id), UserId.of(blocker), UserId.of(blocked), createdAt)
        }.mapLeft { WorkflowValidationError(it) }

    private fun BlockDtoOut.toEntity(): BlockEntity = BlockEntity(
        id = id,
        blocker = blocker,
        blocked = blocked,
        createdAt = createdAt,
    )
}
