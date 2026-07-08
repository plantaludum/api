package org.plantaludum.base.server.seeder

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import picocli.CommandLine

class SeedCliTest : SeederTestSupport() {

    @Autowired lateinit var factory: CommandLine.IFactory
    @Autowired lateinit var seedCommand: SeedCommand

    @Test
    fun `status subcommand exits 0`() {
        val exit = CommandLine(seedCommand, factory).execute("status", "--type", "dev")
        assertThat(exit).isEqualTo(0)
    }

    @Test
    fun `up dry-run exits 0`() {
        val exit = CommandLine(seedCommand, factory).execute("up", "--dry-run")
        assertThat(exit).isEqualTo(0)
    }

    @Test
    fun `up with unmatched --only exits 1`() {
        val exit = CommandLine(seedCommand, factory).execute("up", "--only", "quiz:does-not-exist")
        assertThat(exit).isEqualTo(1)
    }
}
