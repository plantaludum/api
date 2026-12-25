package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError

/** Draws avatars in one version of the avatar style. The same seed always gives the same image. */
internal interface AvatarGeneratorPort {

    /** Version of the style the generator draws with. */
    val styleVersion: String

    /** The avatar of [seed], as an SVG document. */
    suspend fun generate(seed: String): Either<WorkflowError, String>
}

/** Why a generator gave no avatar. The text never quotes what the generator wrote. */
internal sealed class AvatarGenerationError(message: String) : WorkflowError(message) {
    class NotStarted : AvatarGenerationError("The avatar generator could not be started.")
    class TimedOut : AvatarGenerationError("The avatar generator did not answer in time.")
    class Failed : AvatarGenerationError("The avatar generator ended with an error.")
    class OutputTooLarge : AvatarGenerationError("The avatar generator wrote more than an avatar may hold.")
    class NotAnSvg : AvatarGenerationError("The avatar generator did not write an SVG image.")
}
