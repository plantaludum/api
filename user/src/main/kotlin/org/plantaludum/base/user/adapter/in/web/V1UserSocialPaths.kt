package org.plantaludum.base.user.adapter.`in`.web

internal object V1UserSocialPaths {
    private const val API = "/api"
    private const val V1 = "$API/v1"

    // Friend requests
    const val SEND_FRIEND_REQUEST = "$V1/friend-requests"
    const val RESPOND_FRIEND_REQUEST = "$V1/friend-requests/{id}/response"
    const val CANCEL_FRIEND_REQUEST = "$V1/friend-requests/{id}"

    // Friends
    const val GET_FRIENDS = "$V1/friends"
    const val GET_PENDING_FRIEND_REQUESTS = "$V1/friends/pending"
    const val REMOVE_FRIEND = "$V1/friends/{id}"
    const val FRIENDSHIP_STATUS = "$V1/friends/{userId}/status"

    // Blocks
    const val BLOCK_USER = "$V1/blocks"
    const val GET_BLOCKS = "$V1/blocks"
    const val UNBLOCK_USER = "$V1/blocks/{blockedUserId}"

    const val USAGE_STATISTICS_CONSENT = "$V1/usage-statistics-consent"
}
