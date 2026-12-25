package org.plantaludum.base.user.config

import arrow.core.Either
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.plantaludum.base.user.adapter.out.process.RealAvatarGenerator
import org.plantaludum.base.user.application.port.out.UserAvatarPort
import org.plantaludum.base.user.application.workflows.AvatarUnavailable
import org.plantaludum.base.user.application.workflows.EnsureUserAvatar
import org.plantaludum.base.user.application.workflows.FakeUserAvatarPort
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration
import java.nio.file.Path
import kotlin.io.path.absolutePathString

class UserAvatarConfigTest {

    @Configuration
    @EnableConfigurationProperties(AvatarProperties::class)
    class Properties

    @TempDir
    lateinit var directory: Path

    private val userId = "00000000-0000-0000-0000-000000000001"
    private val store = FakeUserAvatarPort()

    private val runner = ApplicationContextRunner()
        .withUserConfiguration(Properties::class.java, UserAvatarConfig::class.java)
        .withBean(UserAvatarPort::class.java, { store })

    @Test
    fun `a blank path fails the startup and names the property`() {
        runner.run { context ->
            assertThat(context.startupFailure).isNotNull()
            assertThat(context.startupFailure!!.rootCause().message!!).contains("plantaludum.user.avatar.generator-path")
        }
    }

    @Test
    fun `a missing file fails the startup and names the property`() {
        val absent = directory.resolve("absent").absolutePathString()

        runner.withPropertyValues("plantaludum.user.avatar.generator-path=$absent").run { context ->
            assertThat(context.startupFailure).isNotNull()
            assertThat(context.startupFailure!!.rootCause().message!!).contains("plantaludum.user.avatar.generator-path")
        }
    }

    @Test
    fun `with generation switched off the context starts and runs nothing`() {
        // The path names no file: running it would fail the startup.
        val absent = directory.resolve("absent").absolutePathString()

        runner.withPropertyValues(
            "plantaludum.user.avatar.enabled=false",
            "plantaludum.user.avatar.generator-path=$absent",
        ).run { context ->
            assertThat(context.startupFailure).isNull()
            val revision = runBlocking { context.getBean(EnsureUserAvatar::class.java).revision(userId) }
            assertThat(revision).isEqualTo(Either.Left(AvatarUnavailable.GenerationOff))
        }
    }

    @Test
    fun `a valid binary starts and generates`() {
        val path = RealAvatarGenerator.pathOrNull()
        assumeTrue(path != null, "the avatar generator is not built: run avatar-generator/build.sh")

        runner.withPropertyValues("plantaludum.user.avatar.generator-path=$path").run { context ->
            assertThat(context.startupFailure).isNull()
            val revision = runBlocking { context.getBean(EnsureUserAvatar::class.java).revision(userId) }
            assertThat(revision).isEqualTo(Either.Right(1))
            assertThat(store.kept.getValue(userId).styleVersion).isEqualTo("0.1.0")
        }
    }

    private fun Throwable.rootCause(): Throwable = generateSequence(this) { it.cause }.last()
}
