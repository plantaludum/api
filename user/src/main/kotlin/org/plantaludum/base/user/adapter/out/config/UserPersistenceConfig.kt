package org.plantaludum.base.user.adapter.out.config

import org.plantaludum.base.user.adapter.out.persistence.BlockPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.BlockRepository
import org.plantaludum.base.user.adapter.out.persistence.FriendshipPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.FriendshipRepository
import org.plantaludum.base.user.adapter.out.persistence.ProfileSyncStateAdapter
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

    /** EXP-02C: `user_profile` mirror (native SQL). */
    @Bean
    fun userProfilePersistenceAdapter(jdbc: NamedParameterJdbcTemplate): UserProfilePersistenceAdapter =
        UserProfilePersistenceAdapter(jdbc)

    /** EXP-02C: single-row catch-up cursor. */
    @Bean
    fun profileSyncStateAdapter(jdbc: NamedParameterJdbcTemplate): ProfileSyncStateAdapter =
        ProfileSyncStateAdapter(jdbc)
}
