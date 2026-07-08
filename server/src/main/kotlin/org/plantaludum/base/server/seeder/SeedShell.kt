package org.plantaludum.base.server.seeder

import org.jline.console.impl.SystemRegistryImpl
import org.jline.reader.EndOfFileException
import org.jline.reader.LineReader
import org.jline.reader.LineReaderBuilder
import org.jline.reader.UserInterruptException
import org.jline.reader.impl.DefaultParser
import org.jline.terminal.TerminalBuilder
import org.springframework.stereotype.Component
import picocli.CommandLine
import picocli.shell.jline3.PicocliCommands
import java.nio.file.Paths
import java.util.function.Supplier

/** Interactive JLine REPL over the `seed` command tree; TAB completes commands, options and seeder ids. */
@Component
class SeedShell(
    private val seedCommand: SeedCommand,
    private val picocliFactory: CommandLine.IFactory,
) {
    fun run(): Int {
        val workDir = Supplier { Paths.get(System.getProperty("user.dir")) }
        TerminalBuilder.builder().build().use { terminal ->
            val cmd = CommandLine(seedCommand, picocliFactory)
            val picocliCommands = PicocliCommands(cmd)
            val parser = DefaultParser()
            val systemRegistry = SystemRegistryImpl(parser, terminal, workDir, null)
            systemRegistry.setCommandRegistries(picocliCommands)

            val reader = LineReaderBuilder.builder()
                .terminal(terminal)
                .completer(systemRegistry.completer())
                .parser(parser)
                .variable(LineReader.LIST_MAX, 50)
                .build()

            val prompt = "seed> "
            while (true) {
                try {
                    systemRegistry.cleanUp()
                    val line = reader.readLine(prompt)
                    systemRegistry.execute(line)
                } catch (e: UserInterruptException) {
                    // Ctrl-C: ignore, continue
                } catch (e: EndOfFileException) {
                    return 0 // Ctrl-D / exit
                } catch (e: Exception) {
                    systemRegistry.trace(e)
                }
            }
        }
    }
}
