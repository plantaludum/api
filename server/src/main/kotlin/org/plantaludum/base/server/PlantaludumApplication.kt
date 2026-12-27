package org.plantaludum.base.server

import org.plantaludum.base.server.config.ServerConfig
import org.plantaludum.base.server.enrich.EnrichCommand
import org.plantaludum.base.server.ingest.IngestCommand
import org.plantaludum.base.server.migrate.runMigrateCli
import org.plantaludum.base.server.seeder.SeedCommand
import org.plantaludum.base.server.seeder.SeedShell
import org.springframework.boot.Banner
import org.springframework.boot.WebApplicationType
import org.springframework.boot.actuate.autoconfigure.endpoint.jmx.JmxEndpointAutoConfiguration
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.autoconfigure.jmx.JmxAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import picocli.CommandLine
import kotlin.system.exitProcess

@SpringBootApplication(
  scanBasePackages = ["org.plantaludum.base.server"],
  exclude = [JmxAutoConfiguration::class, JmxEndpointAutoConfiguration::class]
)
class PlantaludumApplication

fun main(args: Array<String>) {
  if (args.firstOrNull() == "seed") {
    exitProcess(runSeedCli(args.copyOfRange(1, args.size)))
  }
  if (args.firstOrNull() == "enrich") {
    exitProcess(runEnrichCli(args.copyOfRange(1, args.size)))
  }
  if (args.firstOrNull() == "ingest") {
    exitProcess(runIngestCli(args.copyOfRange(1, args.size)))
  }
  if (args.firstOrNull() == "migrate") {
    exitProcess(runMigrateCli(args.copyOfRange(1, args.size)))
  }

  val parent = SpringApplicationBuilder()
    .parent(PlantaludumApplication::class.java, ServerConfig::class.java)
    .web(WebApplicationType.SERVLET)

  parent.run(*args)
}

/**
 * Boots the module graph without a web server and runs the Picocli `seed` command tree.
 *
 * By default the Spring Boot banner and startup logs are suppressed (via the `cli-quiet` profile
 * + banner off) so the CLI prints only seeder output; pass `-v`/`--verbose` to see the full boot
 * logs. The flag is consumed here rather than as a Picocli option because the context — and thus
 * its logging — starts before Picocli parses anything.
 */
private fun runSeedCli(seedArgs: Array<String>): Int {
  val verbose = seedArgs.any { it == "-v" || it == "--verbose" }
  val cliArgs = seedArgs.filterNot { it == "-v" || it == "--verbose" }.toTypedArray()

  cliApplicationBuilder(verbose).run().use { context ->
    val factory = context.getBean(CommandLine.IFactory::class.java)
    if (cliArgs.firstOrNull() == "shell") {
      return context.getBean(SeedShell::class.java).run()
    }
    val command = context.getBean(SeedCommand::class.java)
    return CommandLine(command, factory).execute(*cliArgs)
  }
}

/**
 * Boots the same module graph as `seed`, for the `enrich` maintenance operations. No interactive
 * shell: these are batch commands meant to be read in CI/cron logs.
 */
private fun runEnrichCli(enrichArgs: Array<String>): Int {
  val verbose = enrichArgs.any { it == "-v" || it == "--verbose" }
  val cliArgs = enrichArgs.filterNot { it == "-v" || it == "--verbose" }.toTypedArray()

  cliApplicationBuilder(verbose).run().use { context ->
    val factory = context.getBean(CommandLine.IFactory::class.java)
    val command = context.getBean(EnrichCommand::class.java)
    return CommandLine(command, factory).execute(*cliArgs)
  }
}

/** Boots the same module graph as `seed` for the `ingest` batch commands. */
private fun runIngestCli(ingestArgs: Array<String>): Int {
  val verbose = ingestArgs.any { it == "-v" || it == "--verbose" }
  val cliArgs = ingestArgs.filterNot { it == "-v" || it == "--verbose" }.toTypedArray()

  cliApplicationBuilder(verbose).run().use { context ->
    val factory = context.getBean(CommandLine.IFactory::class.java)
    val command = context.getBean(IngestCommand::class.java)
    return CommandLine(command, factory).execute(*cliArgs)
  }
}

private fun cliApplicationBuilder(verbose: Boolean): SpringApplicationBuilder {
  val profiles = if (verbose) arrayOf("cli") else arrayOf("cli", "cli-quiet")
  val builder = SpringApplicationBuilder(PlantaludumApplication::class.java, ServerConfig::class.java)
    .web(WebApplicationType.NONE)
    .profiles(*profiles)
  if (!verbose) builder.bannerMode(Banner.Mode.OFF)
  return builder
}
