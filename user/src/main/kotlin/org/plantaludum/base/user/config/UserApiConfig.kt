package org.plantaludum.base.user.config

import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.BlockApi
import org.plantaludum.base.user.application.port.`in`.BlockUserCommand
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.GetBlockedUsersQuery
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.UnblockUserCommand
import org.plantaludum.base.user.application.port.out.BlockEventPort
import org.plantaludum.base.user.application.port.out.FindBlockPort
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.application.port.out.FriendshipEventPort
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.adapter.`in`.web.V1UserProfilePaths
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfile
import org.plantaludum.base.user.application.port.`in`.GetUserAvatar
import org.plantaludum.base.user.application.port.`in`.GetUserProfile
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.base.user.application.workflows.FindUserIdsByNameUseCase
import org.plantaludum.base.user.application.workflows.EnsureUserAvatar
import org.plantaludum.base.user.application.workflows.GetOwnUserProfileUseCase
import org.plantaludum.base.user.application.workflows.GetUserAvatarUseCase
import org.plantaludum.base.user.application.workflows.GetUserProfileUseCase
import org.plantaludum.base.user.application.workflows.GetUsernamesUseCase
import org.plantaludum.base.user.application.workflows.AreFriendsUseCase
import org.plantaludum.base.user.application.workflows.BlockUserUseCase
import org.plantaludum.base.user.application.workflows.CancelFriendRequestUseCase
import org.plantaludum.base.user.application.workflows.GetBlockedUsersUseCase
import org.plantaludum.base.user.application.workflows.GetFriendsUseCase
import org.plantaludum.base.user.application.workflows.GetPendingFriendRequestsUseCase
import org.plantaludum.base.user.application.workflows.RemoveFriendUseCase
import org.plantaludum.base.user.application.workflows.RespondToFriendRequestUseCase
import org.plantaludum.base.user.application.workflows.SendFriendRequestUseCase
import org.plantaludum.base.user.application.workflows.UnblockUserUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class UserApiConfig {

    @Bean
    internal fun friendshipApiRegistration(
        findFriendshipPort: FindFriendshipPort,
        friendshipEventPort: FriendshipEventPort,
    ): ModuleApiRegistration<FriendshipApi> {
        val sendFriendRequest = SendFriendRequestUseCase(findFriendshipPort, friendshipEventPort)
        val respondToFriendRequest = RespondToFriendRequestUseCase(findFriendshipPort, friendshipEventPort)
        val cancelFriendRequest = CancelFriendRequestUseCase(findFriendshipPort, friendshipEventPort)
        val removeFriend = RemoveFriendUseCase(findFriendshipPort, friendshipEventPort)
        val getFriends = GetFriendsUseCase(findFriendshipPort)
        val getPendingFriendRequests = GetPendingFriendRequestsUseCase(findFriendshipPort)
        val areFriends = AreFriendsUseCase(findFriendshipPort)

        return ModuleApiRegistry.register(FriendshipApi::class, object : FriendshipApi {
            override suspend fun sendFriendRequest(command: SendFriendRequestCommand) =
                sendFriendRequest.execute(command)

            override suspend fun respondToFriendRequest(command: RespondToFriendRequestCommand) =
                respondToFriendRequest.execute(command)

            override suspend fun cancelFriendRequest(command: CancelFriendRequestCommand) =
                cancelFriendRequest.execute(command)

            override suspend fun removeFriend(command: RemoveFriendCommand) =
                removeFriend.execute(command)

            override suspend fun getFriends(query: GetFriendsQuery) =
                getFriends.execute(query)

            override suspend fun getPendingFriendRequests(query: GetPendingFriendRequestsQuery) =
                getPendingFriendRequests.execute(query)

            override suspend fun areFriends(query: AreFriendsQuery) =
                areFriends.execute(query)
        })
    }

    @Bean
    internal fun blockApiRegistration(
        findBlockPort: FindBlockPort,
        blockEventPort: BlockEventPort,
    ): ModuleApiRegistration<BlockApi> {
        val blockUser = BlockUserUseCase(findBlockPort, blockEventPort)
        val unblockUser = UnblockUserUseCase(findBlockPort, blockEventPort)
        val getBlockedUsers = GetBlockedUsersUseCase(findBlockPort)

        return ModuleApiRegistry.register(BlockApi::class, object : BlockApi {
            override suspend fun blockUser(command: BlockUserCommand) =
                blockUser.execute(command)

            override suspend fun unblockUser(command: UnblockUserCommand) =
                unblockUser.execute(command)

            override suspend fun getBlockedUsers(query: GetBlockedUsersQuery) =
                getBlockedUsers.execute(query)
        })
    }

    @Bean
    internal fun getOwnUserProfile(userProfilePort: UserProfilePort, ensureUserAvatar: EnsureUserAvatar): GetOwnUserProfile =
        GetOwnUserProfileUseCase(userProfilePort, ensureUserAvatar, V1UserProfilePaths::avatarUrl)

    @Bean
    internal fun getUserProfile(userProfilePort: UserProfilePort, ensureUserAvatar: EnsureUserAvatar): GetUserProfile =
        GetUserProfileUseCase(userProfilePort, ensureUserAvatar, V1UserProfilePaths::avatarUrl)

    @Bean
    internal fun getUserAvatar(userProfilePort: UserProfilePort, ensureUserAvatar: EnsureUserAvatar): GetUserAvatar =
        GetUserAvatarUseCase(userProfilePort, ensureUserAvatar)

    @Bean
    internal fun userProfileApiRegistration(
        userProfilePort: UserProfilePort,
    ): ModuleApiRegistration<UserProfileApi> {
        val getUsernames = GetUsernamesUseCase(userProfilePort)
        val findUserIdsByName = FindUserIdsByNameUseCase(userProfilePort)

        return ModuleApiRegistry.register(UserProfileApi::class, object : UserProfileApi {
            override suspend fun getUsernames(query: GetUsernamesQuery) =
                getUsernames.execute(query)

            override suspend fun findUserIdsByName(query: FindUserIdsByNameQuery) =
                findUserIdsByName.execute(query)
        })
    }
}
