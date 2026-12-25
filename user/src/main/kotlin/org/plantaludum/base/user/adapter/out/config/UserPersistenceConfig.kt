package org.plantaludum.base.user.adapter.out.config

import org.plantaludum.base.user.adapter.out.persistence.BlockPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.BlockRepository
import org.plantaludum.base.user.adapter.out.persistence.FriendshipPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.FriendshipRepository
import org.plantaludum.base.user.adapter.out.persistence.ProfileSyncStateAdapter
import org.plantaludum.base.user.adapter.out.persistence.UsageStatisticsConsentPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.UserAvatarPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.UserProfilePersistenceAdapter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate

@Configuration
@EnableJdbcRepositories(basePackages = ["org.plantaludum.base.user.adapter.out.persistence"])
internal class UserPersistenceConfig {
    @Bean
    fun friendshipPersistenceAdapter(
        friendshipRepository: FriendshipRepository,
        jdbcAggregateOperations: JdbcAggregateOperations,
    ): FriendshipPersistenceAdapter = FriendshipPersistenceAdapter(friendshipRepository, jdbcAggregateOperations)

    @Bean
    fun blockPersistenceAdapter(
        blockRepository: BlockRepository,
        jdbcAggregateOperations: JdbcAggregateOperations,
    ): BlockPersistenceAdapter = BlockPersistenceAdapter(blockRepository, jdbcAggregateOperations)

    @Bean
    fun userProfilePersistenceAdapter(jdbc: NamedParameterJdbcTemplate): UserProfilePersistenceAdapter =
        UserProfilePersistenceAdapter(jdbc)

    @Bean
    fun userAvatarPersistenceAdapter(jdbc: NamedParameterJdbcTemplate): UserAvatarPersistenceAdapter =
        UserAvatarPersistenceAdapter(jdbc)

    @Bean
    fun profileSyncStateAdapter(jdbc: NamedParameterJdbcTemplate): ProfileSyncStateAdapter =
        ProfileSyncStateAdapter(jdbc)

    @Bean
    fun usageStatisticsConsentPersistenceAdapter(
        jdbc: NamedParameterJdbcTemplate,
    ): UsageStatisticsConsentPersistenceAdapter = UsageStatisticsConsentPersistenceAdapter(jdbc)
}
