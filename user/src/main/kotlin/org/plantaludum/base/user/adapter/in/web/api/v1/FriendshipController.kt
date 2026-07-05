package org.plantaludum.base.user.adapter.`in`.web.api.v1

import org.plantaludum.base.user.adapter.`in`.web.V1UserSocialPaths
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestDtoIn
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestDtoIn
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
@PreAuthorize(HasRole.USER)
class FriendshipController(
    private val friendshipApi: FriendshipApi,
) {

    @PostMapping(V1UserSocialPaths.SEND_FRIEND_REQUEST)
    suspend fun send(@CurrentUser user: AuthenticatedUser, @RequestBody dto: SendFriendRequestDtoIn): ResponseEntity<*> =
        friendshipApi.sendFriendRequest(SendFriendRequestCommand(requesterId = user.id, targetUserId = dto.targetUserId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.friendship) })

    @PostMapping(V1UserSocialPaths.RESPOND_FRIEND_REQUEST)
    suspend fun respond(
        @CurrentUser user: AuthenticatedUser,
        @PathVariable id: String,
        @RequestBody dto: RespondToFriendRequestDtoIn,
    ): ResponseEntity<*> =
        friendshipApi.respondToFriendRequest(RespondToFriendRequestCommand(responderId = user.id, friendshipId = id, accept = dto.accept))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.friendship) })

    @DeleteMapping(V1UserSocialPaths.CANCEL_FRIEND_REQUEST)
    suspend fun cancel(@CurrentUser user: AuthenticatedUser, @PathVariable id: String): ResponseEntity<*> =
        friendshipApi.cancelFriendRequest(CancelFriendRequestCommand(requesterId = user.id, friendshipId = id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @GetMapping(V1UserSocialPaths.GET_FRIENDS)
    suspend fun friends(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        friendshipApi.getFriends(GetFriendsQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.friends) })

    @GetMapping(V1UserSocialPaths.GET_PENDING_FRIEND_REQUESTS)
    suspend fun pending(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        friendshipApi.getPendingFriendRequests(GetPendingFriendRequestsQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.requests) })

    @DeleteMapping(V1UserSocialPaths.REMOVE_FRIEND)
    suspend fun remove(@CurrentUser user: AuthenticatedUser, @PathVariable id: String): ResponseEntity<*> =
        friendshipApi.removeFriend(RemoveFriendCommand(userId = user.id, friendshipId = id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @GetMapping(V1UserSocialPaths.FRIENDSHIP_STATUS)
    suspend fun status(@CurrentUser user: AuthenticatedUser, @PathVariable userId: String): ResponseEntity<*> =
        friendshipApi.areFriends(AreFriendsQuery(userId = user.id, otherUserId = userId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(mapOf("areFriends" to it.areFriends)) })
}
