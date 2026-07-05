package org.plantaludum.base.user.adapter.out.persistence

import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository

@Repository
internal interface FriendshipRepository : CrudRepository<FriendshipEntity, String> {
    fun findByLowerUserIdAndUpperUserId(lowerUserId: String, upperUserId: String): FriendshipEntity?

    // Derived query resolves to `(lower_user_id = ? AND status = ?) OR (upper_user_id = ? AND status = ?)`
    // (SQL AND binds tighter than OR) — i.e. friendships of a given status the user is a member of.
    fun findByLowerUserIdAndStatusOrUpperUserIdAndStatus(
        lowerUserId: String,
        status: String,
        upperUserId: String,
        statusAgain: String,
    ): List<FriendshipEntity>
}
