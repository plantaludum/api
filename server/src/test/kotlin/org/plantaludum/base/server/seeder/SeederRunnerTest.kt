package org.plantaludum.base.server.seeder

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.plantaludum.common.config.CommonConfigurationProperties
import org.plantaludum.common.seeder.Seeder
import org.plantaludum.common.seeder.SeederType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.jdbc.core.JdbcAggregateOperations
import org.springframework.transaction.PlatformTransactionManager

class SeederRunnerTest : SeederTestSupport() {

    @Autowired lateinit var history: SeederHistoryRepository
    @Autowired lateinit var jdbc: JdbcAggregateOperations
    @Autowired lateinit var transactionManager: PlatformTransactionManager

    private class FakeSeeder(override val type: SeederType) : Seeder {
        override val module = "test"
        override val name = "fake"
        override val order = 1
        var upCalls = 0
        var downCalls = 0
        override fun up() { upCalls++ }
        override fun down() { downCalls++ }
    }

    @BeforeEach
    fun clean() { history.deleteAll() }

    @Test
    fun `up applies once, skips the second time, down reverts`() {
        val fake = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(fake), history, jdbc, transactionManager, CommonConfigurationProperties("dev"))

        assertThat(runner.up(SeederType.DEV).single().action).isEqualTo(SeedAction.APPLIED)
        assertThat(fake.upCalls).isEqualTo(1)
        assertThat(history.existsById("test:fake")).isTrue()

        assertThat(runner.up(SeederType.DEV).single().action).isEqualTo(SeedAction.SKIPPED)
        assertThat(fake.upCalls).isEqualTo(1)

        assertThat(runner.down(SeederType.DEV).single().action).isEqualTo(SeedAction.REVERTED)
        assertThat(fake.downCalls).isEqualTo(1)
        assertThat(history.existsById("test:fake")).isFalse()
    }

    @Test
    fun `dry-run plans without applying`() {
        val fake = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(fake), history, jdbc, transactionManager, CommonConfigurationProperties("dev"))

        assertThat(runner.up(SeederType.DEV, dryRun = true).single().action).isEqualTo(SeedAction.PLANNED)
        assertThat(fake.upCalls).isEqualTo(0)
        assertThat(history.existsById("test:fake")).isFalse()
    }

    @Test
    fun `replay reverts then re-applies`() {
        val fake = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(fake), history, jdbc, transactionManager, CommonConfigurationProperties("dev"))

        runner.up(SeederType.DEV)
        assertThat(runner.replay("test:fake").single().action).isEqualTo(SeedAction.REPLAYED)
        assertThat(fake.downCalls).isEqualTo(1)
        assertThat(fake.upCalls).isEqualTo(2)
        assertThat(history.existsById("test:fake")).isTrue()
    }

    @Test
    fun `only filter targets a single seeder`() {
        val a = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(a), history, jdbc, transactionManager, CommonConfigurationProperties("dev"))

        assertThat(runner.up(SeederType.DEV, only = "does:not-exist")).isEqualTo(emptyList())
        assertThat(a.upCalls).isEqualTo(0)
    }

    @Test
    fun `up refuses DEV seeders under the prod profile`() {
        val fake = FakeSeeder(SeederType.DEV)
        val runner = SeederRunner(listOf(fake), history, jdbc, transactionManager, CommonConfigurationProperties("prod"))

        assertFailure { runner.up(SeederType.DEV) }.isInstanceOf(IllegalStateException::class)
        assertThat(fake.upCalls).isEqualTo(0)
    }
}
