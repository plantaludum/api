package org.plantaludum.base.server.migrate

import liquibase.Contexts
import liquibase.LabelExpression
import liquibase.Liquibase
import liquibase.changelog.ChangeSet
import liquibase.changelog.DatabaseChangeLog
import liquibase.changelog.visitor.AbstractChangeExecListener
import liquibase.database.Database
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
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Option
import picocli.CommandLine.ParameterException
import picocli.CommandLine.Spec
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
            .addSubcommand(MigrateRollbackCommand(migrator))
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

    /**
     * Rolls back the last [count] applied change sets, the latest first, with the rollback each
     * one declares. [onRolledBack] receives each change set once its rollback is committed, so
     * the change sets rolled back before a failure are still reported.
     *
     * A [count] above the number of applied change sets throws before any rollback runs.
     */
    fun rollback(count: Int, onRolledBack: (ChangeSet) -> Unit) {
        withLiquibase { liquibase ->
            val applied = liquibase.database.ranChangeSetList.size
            if (count > applied) {
                throw LiquibaseException(
                    "cannot roll back $count change sets: the database has $applied applied. Nothing was rolled back.",
                )
            }
            var failing: ChangeSet? = null
            liquibase.setChangeExecListener(object : AbstractChangeExecListener() {
                override fun rolledBack(changeSet: ChangeSet, changeLog: DatabaseChangeLog, database: Database) =
                    onRolledBack(changeSet)

                override fun rollbackFailed(
                    changeSet: ChangeSet,
                    changeLog: DatabaseChangeLog,
                    database: Database,
                    exception: Exception,
                ) {
                    failing = changeSet
                }
            })
            try {
                liquibase.rollback(count, Contexts(), LabelExpression())
            } catch (e: LiquibaseException) {
                // The message of Liquibase quotes the database error without the change set.
                throw failing?.let { LiquibaseException("rollback of ${it.label()} failed: ${e.message}", e) } ?: e
            }
        }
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

@Command(
    name = "rollback",
    mixinStandardHelpOptions = true,
    description = [
        "Roll back the last applied schema migrations, the latest first (docs/liquibase-notes.md).",
        "Each change set runs the rollback it declares.",
    ],
)
class MigrateRollbackCommand(private val migrator: SchemaMigrator) : Callable<Int> {

    @Spec
    lateinit var spec: CommandSpec

    @Option(
        names = ["--count"],
        required = true,
        paramLabel = "<n>",
        description = ["Number of change sets to roll back, at least 1."],
    )
    var count: Int = 0

    override fun call(): Int {
        if (count < 1) throw ParameterException(spec.commandLine(), "--count must be at least 1, got $count")
        var rolledBack = 0
        return reportingFailure {
            try {
                migrator.rollback(count) {
                    println("rolled_back   ${it.label()}")
                    rolledBack++
                }
            } finally {
                println("rolled_back_count  $rolledBack")
            }
        }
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
