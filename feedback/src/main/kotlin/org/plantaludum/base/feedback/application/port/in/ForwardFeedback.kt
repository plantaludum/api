package org.plantaludum.base.feedback.application.port.`in`

internal fun interface ForwardFeedback {
    /** Handles at most one stored feedback. Returns false when none was due. */
    suspend fun forwardNext(): Boolean
}
