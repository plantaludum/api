package org.plantaludum.base.user.adapter.out.process

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.plantaludum.base.user.application.port.out.AvatarGenerationError
import org.plantaludum.base.user.application.port.out.AvatarGeneratorPort
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.workflow.WorkflowError
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Generates avatars by running the program described in `docs/avatar-generator.md`, one process
 * per avatar. Build an instance with [start], which checks that the program answers.
 */
internal class ProcessAvatarGenerator private constructor(
    private val generatorPath: String,
    private val timeout: Duration,
    maxConcurrent: Int,
    override val styleVersion: String,
) : AvatarGeneratorPort {

    private val log = structuredLogger(ProcessAvatarGenerator::class)
    private val permits = Semaphore(maxConcurrent)

    override suspend fun generate(seed: String): Either<WorkflowError, String> = withContextIO {
        permits.withPermit {
            // The seed and its option are one argument, so that a seed starting with `-` is not
            // read as an option. No shell reads the arguments.
            runInterruptible { run(generatorPath, listOf("generate", "--seed=$seed"), timeout) }
                .onLeft { error ->
                    log.atWarn {
                        message = "Avatar generation failed"
                        fields(LogFields.ERROR_TYPE to error::class.simpleName)
                    }
                }
        }
    }

    companion object {
        /** An avatar is a few kilobytes. A larger output is not one. */
        const val MAX_OUTPUT_BYTES = 256 * 1024
        private const val SVG_START = "<svg"
        private const val MAX_VERSION_LENGTH = 32

        /**
         * Asks the program at [generatorPath] for the version of its style, and fails with an
         * [IllegalStateException] naming [pathProperty] when the program does not answer with one.
         */
        fun start(generatorPath: String, timeout: Duration, maxConcurrent: Int, pathProperty: String): ProcessAvatarGenerator {
            check(generatorPath.isNotBlank()) {
                "The avatar generator is missing: $pathProperty is blank. Set it to the path of the " +
                    "plantaludum-avatar binary (see docs/avatar-generator.md)."
            }
            val version = run(generatorPath, listOf("style-version"), timeout, expectSvg = false)
                .map { it.trim() }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_VERSION_LENGTH }
            checkNotNull(version) {
                "The avatar generator is missing or does not answer: $pathProperty must be the path of the " +
                    "executable plantaludum-avatar binary (see docs/avatar-generator.md)."
            }
            return ProcessAvatarGenerator(generatorPath, timeout, maxConcurrent, version)
        }

        private fun run(
            generatorPath: String,
            arguments: List<String>,
            timeout: Duration,
            expectSvg: Boolean = true,
        ): Either<AvatarGenerationError, String> {
            val process = try {
                ProcessBuilder(listOf(generatorPath) + arguments)
                    // What the program writes on its standard error may quote its input, so it is
                    // never read. Discarding it also keeps a talkative failure from blocking.
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            } catch (_: IOException) {
                return AvatarGenerationError.NotStarted().left()
            }
            try {
                process.outputStream.close()
                // The output is read while the process runs, because a process whose output fills
                // the pipe waits for a reader and would never end.
                val output = CompletableFuture.supplyAsync(
                    {
                        val bytes = process.inputStream.use { it.readNBytes(MAX_OUTPUT_BYTES + 1) }
                        if (bytes.size > MAX_OUTPUT_BYTES) destroy(process)
                        bytes
                    },
                    Dispatchers.IO.asExecutor(),
                )
                if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    return AvatarGenerationError.TimedOut().left()
                }
                val bytes = output.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
                val text = String(bytes, Charsets.UTF_8)
                return when {
                    bytes.size > MAX_OUTPUT_BYTES -> AvatarGenerationError.OutputTooLarge().left()
                    process.exitValue() != 0 -> AvatarGenerationError.Failed().left()
                    expectSvg && !text.startsWith(SVG_START) -> AvatarGenerationError.NotAnSvg().left()
                    else -> text.right()
                }
            } catch (_: java.util.concurrent.TimeoutException) {
                return AvatarGenerationError.TimedOut().left()
            } catch (_: java.util.concurrent.ExecutionException) {
                return AvatarGenerationError.Failed().left()
            } finally {
                destroy(process)
            }
        }

        // The children go first: one that outlives the process would keep its output open, and
        // the reader would wait for it.
        private fun destroy(process: Process) {
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
        }
    }
}
