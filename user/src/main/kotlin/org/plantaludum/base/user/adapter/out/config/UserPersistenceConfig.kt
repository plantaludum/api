package org.plantaludum.base.user.adapter.out.config

import org.plantaludum.base.user.adapter.out.persistence.BlockPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.BlockRepository
import org.plantaludum.base.user.adapter.out.persistence.FriendshipPersistenceAdapter
import org.plantaludum.base.user.adapter.out.persistence.FriendshipRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.data.jdbc.repository.config.EnableJdbcRepositories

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
}
