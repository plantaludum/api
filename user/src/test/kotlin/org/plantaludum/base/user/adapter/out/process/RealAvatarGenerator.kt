package org.plantaludum.base.user.adapter.out.process

import java.nio.file.Files
import java.nio.file.Path

/**
 * Finds the binary built by `avatar-generator/build.sh`. Maven does not build it, so a test that
 * needs it skips itself when [pathOrNull] gives nothing.
 */
internal object RealAvatarGenerator {

    // Surefire runs with the module directory as working directory.
    private val builtBinary: Path = Path.of("..", "avatar-generator", "target", "release", "plantaludum-avatar")

    fun pathOrNull(): String? =
        sequenceOf(System.getenv("AVATAR_GENERATOR_PATH")?.takeIf { it.isNotBlank() }?.let(Path::of), builtBinary)
            .filterNotNull()
            .firstOrNull { Files.isExecutable(it) }
            ?.toAbsolutePath()?.normalize()?.toString()
}
