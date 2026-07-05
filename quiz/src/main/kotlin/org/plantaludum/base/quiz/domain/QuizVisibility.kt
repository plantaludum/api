package org.plantaludum.base.quiz.domain

enum class QuizVisibility {
    /** Listed publicly, anyone can find and play it. */
    GLOBAL,

    /** Accessible only by direct link, not listed in searches / public discovery. */
    UNLISTED,

    /** Visible to the author's accepted friends. */
    FRIEND,

    /** Author-only. */
    PRIVATE,
}
