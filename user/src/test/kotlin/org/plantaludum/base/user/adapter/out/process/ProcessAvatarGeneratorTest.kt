package org.plantaludum.base.user.adapter.out.process

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isLessThan
import assertk.assertions.isNotEqualTo
import assertk.assertions.startsWith
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.user.application.port.out.AvatarGenerationError
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import kotlin.io.path.absolutePathString
import kotlin.io.path.writeText
import kotlin.time.measureTime

class ProcessAvatarGeneratorTest {

    @TempDir
    lateinit var directory: Path

    private val pathProperty = "plantaludum.user.avatar.generator-path"

    /** A stand-in for the generator: it answers `style-version`, and runs [generate] for `generate`. */
    private fun standIn(generate: String, styleVersion: String = "printf '0.1.0'"): String {
        val script = directory.resolve("stand-in-${System.nanoTime()}.sh")
        script.writeText(
            """
            #!/bin/sh
            case "${'$'}1" in
              style-version) $styleVersion ;;
              generate) $generate ;;
              *) exit 2 ;;
            esac
            """.trimIndent(),
        )
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"))
        return script.absolutePathString()
    }

    private fun generator(path: String, timeout: Duration = Duration.ofSeconds(5)) =
        ProcessAvatarGenerator.start(path, timeout, maxConcurrent = 2, pathProperty = pathProperty)

    private fun generate(script: String, seed: String = "alice", timeout: Duration = Duration.ofSeconds(5)) =
        runBlocking { generator(standIn(script), timeout).generate(seed) }

    private fun failure(result: Either<Any, String>): Any = (result as Either.Left).value

    @Test
    fun `a run that succeeds gives the output, with the seed in one argument`() {
        val result = generate("""printf '<svg>%s</svg>' "${'$'}2"""", seed = "-rf x")

        assertThat(result).isEqualTo(Either.Right("<svg>--seed=-rf x</svg>"))
    }

    @Test
    fun `the style version is read at the start`() {
        assertThat(generator(standIn("exit 0", styleVersion = "printf '1.4.2\\n'")).styleVersion).isEqualTo("1.4.2")
    }

    @Test
    fun `a non-zero status is a failure that does not quote the standard error`() {
        val error = failure(generate("""printf '<svg/>'; echo 'secret detail' >&2; exit 3"""))

        assertThat(error).isInstanceOf(AvatarGenerationError.Failed::class)
        assertThat((error as AvatarGenerationError).message).doesNotContain("secret detail")
    }

    @Test
    fun `a run longer than the timeout is destroyed`() {
        lateinit var error: Any
        val elapsed = measureTime { error = failure(generate("exec sleep 30", timeout = Duration.ofSeconds(1))) }

        assertThat(error).isInstanceOf(AvatarGenerationError.TimedOut::class)
        assertThat(elapsed.inWholeSeconds).isLessThan(10)
    }

    @Test
    fun `a child that outlives the program does not hold the run past the timeout`() {
        lateinit var error: Any
        val elapsed = measureTime { error = failure(generate("sleep 30", timeout = Duration.ofSeconds(1))) }

        assertThat(error).isInstanceOf(AvatarGenerationError.TimedOut::class)
        assertThat(elapsed.inWholeSeconds).isLessThan(10)
    }

    @Test
    fun `an output that is not an SVG is a failure`() {
        assertThat(failure(generate("printf 'hello'"))).isInstanceOf(AvatarGenerationError.NotAnSvg::class)
        assertThat(failure(generate("exit 0"))).isInstanceOf(AvatarGenerationError.NotAnSvg::class)
    }

    @Test
    fun `an oversized output is a failure`() {
        val oversized = "printf '<svg>'; head -c ${ProcessAvatarGenerator.MAX_OUTPUT_BYTES} /dev/zero | tr '\\0' 'a'"

        assertThat(failure(generate(oversized))).isInstanceOf(AvatarGenerationError.OutputTooLarge::class)
    }

    @Test
    fun `a blank path fails the start and names the property`() {
        val error = assertThrows<IllegalStateException> { generator("  ") }

        assertThat(error.message!!).contains(pathProperty)
    }

    @Test
    fun `a missing file fails the start and names the property`() {
        val error = assertThrows<IllegalStateException> { generator(directory.resolve("absent").absolutePathString()) }

        assertThat(error.message!!).contains(pathProperty)
    }

    @Test
    fun `a file that cannot be executed fails the start`() {
        val file = directory.resolve("not-executable").also { it.writeText("#!/bin/sh\nprintf '0.1.0'\n") }

        assertThrows<IllegalStateException> { generator(file.absolutePathString()) }
    }

    @Test
    fun `a program that gives no version fails the start`() {
        assertThrows<IllegalStateException> { generator(standIn("exit 0", styleVersion = "exit 1")) }
        assertThrows<IllegalStateException> { generator(standIn("exit 0", styleVersion = "true")) }
        assertThrows<IllegalStateException> {
            generator(standIn("exit 0", styleVersion = "exec sleep 30"), timeout = Duration.ofSeconds(1))
        }
    }

    @Test
    fun `the real generator gives the same SVG for the same seed and another for another seed`() {
        val path = RealAvatarGenerator.pathOrNull()
        assumeTrue(path != null, "the avatar generator is not built: run avatar-generator/build.sh")
        val generator = generator(path!!)

        val first = runBlocking { (generator.generate("alice") as Either.Right).value }
        val again = runBlocking { (generator.generate("alice") as Either.Right).value }
        val other = runBlocking { (generator.generate("-bob") as Either.Right).value }

        assertThat(first).startsWith("<svg")
        assertThat(again).isEqualTo(first)
        assertThat(other).isNotEqualTo(first)
        assertThat(generator.styleVersion).isEqualTo("0.1.0")
    }

    private fun assertk.Assert<String>.contains(expected: String) = given { actual ->
        check(actual.contains(expected)) { "expected <$actual> to contain <$expected>" }
    }
}
