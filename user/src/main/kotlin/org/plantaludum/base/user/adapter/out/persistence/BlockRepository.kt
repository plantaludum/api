package org.plantaludum.base.user.adapter.out.persistence

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface BlockRepository : CrudRepository<BlockEntity, String> {
    fun findByBlockerAndBlocked(blocker: String, blocked: String): BlockEntity?
    fun findByBlocker(blocker: String): List<BlockEntity>
}
