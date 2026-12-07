package org.plantaludum.base.user.config

import org.plantaludum.base.user.adapter.out.module.LocalBlockApi
import org.plantaludum.base.user.adapter.out.module.LocalFriendshipApi
import org.plantaludum.base.user.adapter.out.module.LocalUserProfileApi
import org.plantaludum.base.user.application.port.`in`.BlockApi
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.UserProfileApi
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class UserModuleAdapterConfig {
    @Bean
    fun friendshipApi(): FriendshipApi = LocalFriendshipApi()

    @Bean
    fun blockApi(): BlockApi = LocalBlockApi()

    @Bean
    fun userProfileApi(): UserProfileApi = LocalUserProfileApi()
}
