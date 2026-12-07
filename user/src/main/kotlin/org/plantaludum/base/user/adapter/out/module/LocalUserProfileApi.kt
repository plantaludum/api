package org.plantaludum.base.user.adapter.out.module

import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.plantaludum.common.context.ModuleApiRegistry

/** Cross-module proxy of [UserProfileApi] (motif `LocalFriendshipApi`). */
class LocalUserProfileApi : UserProfileApi {
    override suspend fun getUsernames(query: GetUsernamesQuery) =
        ModuleApiRegistry.require(UserProfileApi::class).getUsernames(query)

    override suspend fun findUserIdsByName(query: FindUserIdsByNameQuery) =
        ModuleApiRegistry.require(UserProfileApi::class).findUserIdsByName(query)
}
