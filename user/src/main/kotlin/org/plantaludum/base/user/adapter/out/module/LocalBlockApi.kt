package org.plantaludum.base.user.adapter.out.module

import org.plantaludum.base.user.application.port.`in`.BlockApi
import org.plantaludum.base.user.application.port.`in`.BlockUserCommand
import org.plantaludum.base.user.application.port.`in`.GetBlockedUsersQuery
import org.plantaludum.base.user.application.port.`in`.UnblockUserCommand
import org.plantaludum.common.context.ModuleApiRegistry

class LocalBlockApi : BlockApi {
    override suspend fun blockUser(command: BlockUserCommand) =
        ModuleApiRegistry.require(BlockApi::class).blockUser(command)

    override suspend fun unblockUser(command: UnblockUserCommand) =
        ModuleApiRegistry.require(BlockApi::class).unblockUser(command)

    override suspend fun getBlockedUsers(query: GetBlockedUsersQuery) =
        ModuleApiRegistry.require(BlockApi::class).getBlockedUsers(query)
}
