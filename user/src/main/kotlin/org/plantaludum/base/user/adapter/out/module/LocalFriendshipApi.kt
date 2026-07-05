package org.plantaludum.base.user.adapter.out.module

import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.common.context.ModuleApiRegistry

class LocalFriendshipApi : FriendshipApi {
    override suspend fun sendFriendRequest(command: SendFriendRequestCommand) =
        ModuleApiRegistry.require(FriendshipApi::class).sendFriendRequest(command)

    override suspend fun respondToFriendRequest(command: RespondToFriendRequestCommand) =
        ModuleApiRegistry.require(FriendshipApi::class).respondToFriendRequest(command)

    override suspend fun cancelFriendRequest(command: CancelFriendRequestCommand) =
        ModuleApiRegistry.require(FriendshipApi::class).cancelFriendRequest(command)

    override suspend fun removeFriend(command: RemoveFriendCommand) =
        ModuleApiRegistry.require(FriendshipApi::class).removeFriend(command)

    override suspend fun getFriends(query: GetFriendsQuery) =
        ModuleApiRegistry.require(FriendshipApi::class).getFriends(query)

    override suspend fun getPendingFriendRequests(query: GetPendingFriendRequestsQuery) =
        ModuleApiRegistry.require(FriendshipApi::class).getPendingFriendRequests(query)

    override suspend fun areFriends(query: AreFriendsQuery) =
        ModuleApiRegistry.require(FriendshipApi::class).areFriends(query)
}
