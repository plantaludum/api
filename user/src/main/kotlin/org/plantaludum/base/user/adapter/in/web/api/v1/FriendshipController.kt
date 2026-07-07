package org.plantaludum.base.user.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.user.adapter.`in`.web.V1UserSocialPaths
import org.plantaludum.base.user.application.port.`in`.AreFriendsDtoOut
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.HasRole
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestDtoIn
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestDtoIn
import org.plantaludum.common.application.error.ApplicationError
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

@Tag(name = "friendships", description = "Friend requests and the authenticated user's friends.")
@RestController
@PreAuthorize(HasRole.USER)
class FriendshipController(
    private val friendshipApi: FriendshipApi,
) {

    @Operation(
        operationId = "sendFriendRequest",
        summary = "Send a friend request",
        description = "Sends a friend request from the authenticated user to another user.",
    )
    @ApiResponse(
        responseCode = "201",
        description = "The created, still-pending friendship.",
        content = [Content(schema = Schema(implementation = FriendshipDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "A friendship or pending request already exists between the two users.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @PostMapping(V1UserSocialPaths.SEND_FRIEND_REQUEST)
    suspend fun send(@CurrentUser user: AuthenticatedUser, @RequestBody dto: SendFriendRequestDtoIn): ResponseEntity<*> =
        friendshipApi.sendFriendRequest(SendFriendRequestCommand(requesterId = user.id, targetUserId = dto.targetUserId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.status(HttpStatus.CREATED).body(it.friendship) })

    @Operation(
        operationId = "respondToFriendRequest",
        summary = "Respond to a friend request",
        description = "Accepts or declines a pending friend request the authenticated user received.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The updated friendship.",
        content = [Content(schema = Schema(implementation = FriendshipDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "403",
        description = "The caller is not the recipient of this request.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No such friend request.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "The request is no longer pending.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @PostMapping(V1UserSocialPaths.RESPOND_FRIEND_REQUEST)
    suspend fun respond(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "Id of the friendship to respond to.") @PathVariable id: String,
        @RequestBody dto: RespondToFriendRequestDtoIn,
    ): ResponseEntity<*> =
        friendshipApi.respondToFriendRequest(RespondToFriendRequestCommand(responderId = user.id, friendshipId = id, accept = dto.accept))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.friendship) })

    @Operation(
        operationId = "cancelFriendRequest",
        summary = "Cancel a sent friend request",
        description = "Cancels a pending friend request the authenticated user sent.",
    )
    @ApiResponse(responseCode = "204", description = "The request was cancelled.", content = [Content()])
    @ApiResponse(
        responseCode = "403",
        description = "The caller is not the sender of this request.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No such friend request.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @DeleteMapping(V1UserSocialPaths.CANCEL_FRIEND_REQUEST)
    suspend fun cancel(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "Id of the friend request to cancel.") @PathVariable id: String,
    ): ResponseEntity<*> =
        friendshipApi.cancelFriendRequest(CancelFriendRequestCommand(requesterId = user.id, friendshipId = id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @Operation(
        operationId = "getFriends",
        summary = "List friends",
        description = "Returns the accepted friendships of the authenticated user.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The user's accepted friendships.",
        content = [Content(array = ArraySchema(schema = Schema(implementation = FriendshipDtoOut::class)))],
    )
    @GetMapping(V1UserSocialPaths.GET_FRIENDS)
    suspend fun friends(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        friendshipApi.getFriends(GetFriendsQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.friends) })

    @Operation(
        operationId = "getPendingFriendRequests",
        summary = "List pending friend requests",
        description = "Returns the friend requests awaiting the authenticated user's response.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The user's pending friend requests.",
        content = [Content(array = ArraySchema(schema = Schema(implementation = FriendshipDtoOut::class)))],
    )
    @GetMapping(V1UserSocialPaths.GET_PENDING_FRIEND_REQUESTS)
    suspend fun pending(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        friendshipApi.getPendingFriendRequests(GetPendingFriendRequestsQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it.requests) })

    @Operation(
        operationId = "removeFriend",
        summary = "Remove a friend",
        description = "Removes an accepted friendship of the authenticated user.",
    )
    @ApiResponse(responseCode = "204", description = "The friendship was removed.", content = [Content()])
    @ApiResponse(
        responseCode = "403",
        description = "The caller is not part of this friendship.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(
        responseCode = "404",
        description = "No such friendship.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @DeleteMapping(V1UserSocialPaths.REMOVE_FRIEND)
    suspend fun remove(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "Id of the friendship to remove.") @PathVariable id: String,
    ): ResponseEntity<*> =
        friendshipApi.removeFriend(RemoveFriendCommand(userId = user.id, friendshipId = id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.noContent().build<Any>() })

    @Operation(
        operationId = "getFriendshipStatus",
        summary = "Check friendship status",
        description = "Reports whether the authenticated user and another user are accepted friends.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The friendship status between the two users.",
        content = [Content(schema = Schema(implementation = AreFriendsDtoOut::class))],
    )
    @GetMapping(V1UserSocialPaths.FRIENDSHIP_STATUS)
    suspend fun status(
        @CurrentUser user: AuthenticatedUser,
        @Parameter(description = "Id of the other user.") @PathVariable userId: String,
    ): ResponseEntity<*> =
        friendshipApi.areFriends(AreFriendsQuery(userId = user.id, otherUserId = userId))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(AreFriendsDtoOut(it.areFriends)) })
}
