package org.plantaludum.base.server.migrate

import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.changelog.ChangeSet
import liquibase.database.DatabaseFactory
import liquibase.database.jvm.JdbcConnection
import liquibase.exception.LiquibaseException
import liquibase.resource.ClassLoaderResourceAccessor
import org.springframework.boot.Banner
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import picocli.CommandLine
import picocli.CommandLine.Command
import java.util.concurrent.Callable
import javax.sql.DataSource

/**
 * The only configuration of the `migrate` command: the datasource of the Spring configuration.
 * The module graph is left out on purpose, because its beans expect tables that do not exist
 * before the first migration.
 *
 * Not a `@Configuration`: the component scan of the server must not pick it up.
 */
@ImportAutoConfiguration(DataSourceAutoConfiguration::class)
class MigrateContext

/**
 * Runs the `migrate` command tree and returns its exit code. [springArguments] are given to the
 * Spring context only, so that a caller can point the command at another database.
 *
 * Same quiet boot as `seed`: `-v`/`--verbose` is consumed here because the logging starts before
 * Picocli parses anything.
 */
fun runMigrateCli(migrateArguments: Array<String>, springArguments: Array<String> = emptyArray()): Int {
    val verbose = migrateArguments.any { it == "-v" || it == "--verbose" }
    val cliArguments = migrateArguments.filterNot { it == "-v" || it == "--verbose" }.toTypedArray()

    val builder = SpringApplicationBuilder(MigrateContext::class.java)
        .web(WebApplicationType.NONE)
        .profiles(*(if (verbose) arrayOf("cli") else arrayOf("cli", "cli-quiet")))
    if (!verbose) builder.bannerMode(Banner.Mode.OFF)

    builder.run(*springArguments).use { context ->
        val changelog = context.environment
            .getProperty(CHANGELOG_PROPERTY, DEFAULT_CHANGELOG)
            .removePrefix("classpath:")
        val migrator = SchemaMigrator(context.getBean(DataSource::class.java), changelog)
        return CommandLine(MigrateCommand(migrator))
            .addSubcommand(MigrateStatusCommand(migrator))
            .execute(*cliArguments)
    }
}

private const val CHANGELOG_PROPERTY = "spring.liquibase.change-log"
private const val DEFAULT_CHANGELOG = "db/changelog/db.changelog-master.yaml"

/** Applies [changelog], read from the classpath, to the database of [dataSource]. */
class SchemaMigrator(
    private val dataSource: DataSource,
    private val changelog: String,
) {

    /** The change sets of the changelog that the database has not run, in the order they run. */
    fun pending(): List<ChangeSet> = withLiquibase { it.listUnrunChangeSets(Contexts(), LabelExpression()) }

    /** Runs the pending change sets and returns them. A failing change set throws. */
    fun apply(): List<ChangeSet> = withLiquibase { liquibase ->
        val pending = liquibase.listUnrunChangeSets(Contexts(), LabelExpression())
        liquibase.update(Contexts())
        pending
    }

    private fun <T> withLiquibase(block: (Liquibase) -> T): T =
        dataSource.connection.use { connection ->
            val database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(JdbcConnection(connection))
            block(Liquibase(changelog, ClassLoaderResourceAccessor(), database))
        }
}

/**
 * Schema migration CLI (`./migrate`): the server does not migrate when it starts, so a deployment
 * runs this command first. Running it on an up-to-date database changes nothing.
 */
@Command(
    name = "migrate",
    mixinStandardHelpOptions = true,
    description = ["Apply the pending schema migrations (docs/liquibase-notes.md)."],
)
class MigrateCommand(private val migrator: SchemaMigrator) : Callable<Int> {

    override fun call(): Int = reportingFailure {
        val applied = migrator.apply()
        applied.forEach { println("applied   ${it.label()}") }
        println("applied_count  ${applied.size}")
    }
}

@Command(
    name = "status",
    mixinStandardHelpOptions = true,
    description = ["List the pending schema migrations, apply nothing."],
)
class MigrateStatusCommand(private val migrator: SchemaMigrator) : Callable<Int> {

    override fun call(): Int = reportingFailure {
        val pending = migrator.pending()
        pending.forEach { println("pending   ${it.label()}") }
        println("pending_count  ${pending.size}")
    }
}

private fun ChangeSet.label() = "$id ($filePath)"

/** The message of Liquibase names the failing change set and quotes the database error. */
private fun reportingFailure(block: () -> Unit): Int =
    try {
        block()
        0
    } catch (e: LiquibaseException) {
        System.err.println("FAILED ${e.message}")
        1
    }
