package org.plantaludum.base.feedback.domain

/** The issue a feedback becomes in the issue tracker. */
internal data class FeedbackIssue(
    val type: FeedbackType,
    val title: String,
    val description: String,
) {
    companion object {
        const val MAX_TITLE_LINE_LENGTH = 80
    }
}

internal fun PendingFeedback.toIssue(): FeedbackIssue = FeedbackIssue(
    type = content.type,
    title = "${content.type.label}: ${titleLine(content.message.value)}",
    description = buildString {
        appendLine(content.message.value)
        appendLine()
        appendLine("---")
        appendLine()
        appendLine("- App version: ${content.appVersion.value}")
        appendLine("- Platform: ${content.platform.label} ${content.osVersion.value}")
        appendLine("- Device: ${content.deviceModel.value}")
        appendLine("- Language: ${content.language.value}")
        append("- Environment: ${content.environment.code}")
        contactEmail?.let {
            appendLine()
            appendLine()
            append("Contact: $it")
        }
    },
)

private val FeedbackType.label: String
    get() = when (this) {
        FeedbackType.IMPROVEMENT -> "Improvement"
        FeedbackType.IDEA -> "Idea"
        FeedbackType.BUG -> "Bug"
        FeedbackType.OTHER -> "Other"
    }

private val Platform.label: String
    get() = when (this) {
        Platform.ANDROID -> "Android"
        Platform.IOS -> "iOS"
    }

private fun titleLine(message: String): String {
    val firstLine = message.lineSequence().first().trimEnd()
    if (firstLine.length <= FeedbackIssue.MAX_TITLE_LINE_LENGTH) return firstLine
    // A cut between the two code units of one character would leave half a character in the title.
    val end = if (firstLine[FeedbackIssue.MAX_TITLE_LINE_LENGTH - 1].isHighSurrogate()) {
        FeedbackIssue.MAX_TITLE_LINE_LENGTH - 1
    } else {
        FeedbackIssue.MAX_TITLE_LINE_LENGTH
    }
    return firstLine.substring(0, end).trimEnd() + "…"
}
