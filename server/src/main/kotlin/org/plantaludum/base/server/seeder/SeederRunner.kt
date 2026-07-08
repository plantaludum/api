package org.plantaludum.base.server.seeder

import org.plantaludum.common.config.CommonConfigurationProperties
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime

enum class SeedAction { APPLIED, SKIPPED, REVERTED, REPLAYED, PLANNED }

data class SeedResult(val id: String, val action: SeedAction)

data class SeederStatus(val id: String, val type: SeederType, val applied: Boolean)

/**
 * Orchestrates the [Seeder] beans discovered across all modules against the [SeederHistoryEntity]
 * ledger. Each `up`/`down` runs in its own transaction so a failing seeder rolls back cleanly and
 * leaves no orphan history row.
 */
@Component
class SeederRunner(
    private val seeders: List<Seeder>,
    private val history: SeederHistoryRepository,
    private val jdbc: JdbcAggregateOperations,
    transactionManager: PlatformTransactionManager,
    private val commonProperties: CommonConfigurationProperties,
) {
    private val tx = TransactionTemplate(transactionManager)

    private fun appliedIds(): Set<String> = history.findAll().map { it.id }.toSet()

    private fun select(type: SeederType, only: String?): List<Seeder> =
        seeders.filter { it.type == type && (only == null || it.id == only) }

    fun up(type: SeederType, only: String? = null, dryRun: Boolean = false): List<SeedResult> {
        if (type == SeederType.DEV && commonProperties.isProd()) {
            throw IllegalStateException("Refusing to run DEV seeders under the 'prod' profile")
        }
        val applied = appliedIds()
        return select(type, only).sortedBy { it.order }.map { seeder ->
            when {
                seeder.id in applied -> SeedResult(seeder.id, SeedAction.SKIPPED)
                dryRun -> SeedResult(seeder.id, SeedAction.PLANNED)
                else -> {
                    tx.executeWithoutResult {
                        seeder.up()
                        jdbc.insert(SeederHistoryEntity(seeder.id, seeder.type.name, LocalDateTime.now()))
                    }
                    SeedResult(seeder.id, SeedAction.APPLIED)
                }
            }
        }
    }

    fun down(type: SeederType, only: String? = null, dryRun: Boolean = false): List<SeedResult> {
        val applied = appliedIds()
        return select(type, only).sortedByDescending { it.order }.map { seeder ->
            when {
                seeder.id !in applied -> SeedResult(seeder.id, SeedAction.SKIPPED)
                dryRun -> SeedResult(seeder.id, SeedAction.PLANNED)
                else -> {
                    tx.executeWithoutResult {
                        seeder.down()
                        history.deleteById(seeder.id)
                    }
                    SeedResult(seeder.id, SeedAction.REVERTED)
                }
            }
        }
    }

    fun replay(id: String): List<SeedResult> {
        val seeder = seeders.firstOrNull { it.id == id }
            ?: error("Unknown seeder: $id")
        if (seeder.type == SeederType.DEV && commonProperties.isProd()) {
            throw IllegalStateException("Refusing to run DEV seeders under the 'prod' profile")
        }
        tx.executeWithoutResult {
            if (history.existsById(id)) {
                seeder.down()
                history.deleteById(id)
            }
            seeder.up()
            jdbc.insert(SeederHistoryEntity(id, seeder.type.name, LocalDateTime.now()))
        }
        return listOf(SeedResult(id, SeedAction.REPLAYED))
    }

    fun status(type: SeederType): List<SeederStatus> {
        val applied = appliedIds()
        return seeders.filter { it.type == type }
            .sortedBy { it.order }
            .map { SeederStatus(it.id, it.type, it.id in applied) }
    }
}
