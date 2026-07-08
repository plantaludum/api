package org.plantaludum.base.server.seeder

import org.plantaludum.common.seeder.SeederType
import org.springframework.context.annotation.Scope
import org.springframework.stereotype.Component
import picocli.CommandLine.Command
import picocli.CommandLine.ITypeConverter
import picocli.CommandLine.Option
import picocli.CommandLine.Parameters
import picocli.CommandLine.ParameterException
import picocli.CommandLine.Model.CommandSpec
import picocli.CommandLine.Spec
import java.util.concurrent.Callable

/** Parses `--type dev|prod` (case-insensitive) into [SeederType]. */
class SeederTypeConverter : ITypeConverter<SeederType> {
    override fun convert(value: String): SeederType = SeederType.valueOf(value.uppercase())
}

@Component
@Command(
    name = "seed",
    mixinStandardHelpOptions = true,
    description = ["Run, drop and replay database seeders."],
    subcommands = [
        SeedUpCommand::class,
        SeedDownCommand::class,
        SeedReplayCommand::class,
        SeedStatusCommand::class,
    ],
)
class SeedCommand : Runnable {
    @Spec lateinit var spec: CommandSpec
    override fun run() = throw ParameterException(spec.commandLine(), "Missing subcommand (up|down|replay|status)")
}

private fun printResults(results: List<SeedResult>) =
    results.forEach { println("${it.action.name.padEnd(9)} ${it.id}") }

// ponytail: prototype-scoped — picocli's SpringFactory resolves subcommands via getBean() on
// every CommandLine build, and these hold mutable @Option fields set per invocation. Singleton
// scope would leak option values (e.g. --only) across repeated executions sharing one Spring
// context, as happens across @Test methods in SeedCliTest (a fresh process each real ./seed run
// wouldn't hit this, but the shared-context reuse in tests does).
@Component
@Scope("prototype")
@Command(name = "up", description = ["Apply seeders of a type that are not yet applied."])
class SeedUpCommand(private val runner: SeederRunner) : Callable<Int> {
    @Option(names = ["--type"], defaultValue = "dev", converter = [SeederTypeConverter::class])
    lateinit var type: SeederType
    @Option(names = ["--only"], description = ["Target a single seeder id, e.g. quiz:demo-quizzes."])
    var only: String? = null
    @Option(names = ["--dry-run"], description = ["Print what would run without applying."])
    var dryRun: Boolean = false

    override fun call(): Int {
        val results = runner.up(type, only, dryRun)
        if (only != null && results.isEmpty()) {
            System.err.println("No seeder matches --only $only")
            return 1
        }
        printResults(results)
        return 0
    }
}

@Component
@Scope("prototype")
@Command(name = "down", description = ["Revert applied seeders of a type."])
class SeedDownCommand(private val runner: SeederRunner) : Callable<Int> {
    @Option(names = ["--type"], defaultValue = "dev", converter = [SeederTypeConverter::class])
    lateinit var type: SeederType
    @Option(names = ["--only"]) var only: String? = null
    @Option(names = ["--dry-run"]) var dryRun: Boolean = false

    override fun call(): Int {
        val results = runner.down(type, only, dryRun)
        if (only != null && results.isEmpty()) {
            System.err.println("No seeder matches --only $only")
            return 1
        }
        printResults(results)
        return 0
    }
}

@Component
@Scope("prototype")
@Command(name = "replay", description = ["Revert then re-apply a single seeder."])
class SeedReplayCommand(private val runner: SeederRunner) : Callable<Int> {
    @Parameters(
        index = "0",
        paramLabel = "ID",
        description = ["Seeder id, e.g. quiz:demo-quizzes."],
        completionCandidates = SeederIdCandidates::class,
    )
    lateinit var id: String

    override fun call(): Int {
        printResults(runner.replay(id))
        return 0
    }
}

@Component
@Scope("prototype")
@Command(name = "status", description = ["List seeders of a type and whether they are applied."])
class SeedStatusCommand(private val runner: SeederRunner) : Callable<Int> {
    @Option(names = ["--type"], defaultValue = "dev", converter = [SeederTypeConverter::class])
    lateinit var type: SeederType

    override fun call(): Int {
        runner.status(type).forEach {
            println("${if (it.applied) "APPLIED" else "PENDING"} ${it.id}")
        }
        return 0
    }
}
