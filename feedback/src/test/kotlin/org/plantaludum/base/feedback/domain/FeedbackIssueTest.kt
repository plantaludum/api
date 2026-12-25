package org.plantaludum.base.feedback.domain

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.endsWith
import assertk.assertions.isEqualTo
import assertk.assertions.startsWith
import org.junit.jupiter.api.Test

class FeedbackIssueTest {

    @Test
    fun `the title is the type, a colon and the first line, and the description lists the context`() {
        val issue = pendingFeedback(type = "idea", message = "Add a dark theme.\nIt would help at night.").toIssue()

        assertThat(issue.type).isEqualTo(FeedbackType.IDEA)
        assertThat(issue.title).isEqualTo("Idea: Add a dark theme.")
        assertThat(issue.description).isEqualTo(
            """
            Add a dark theme.
            It would help at night.

            ---

            - App version: 1.3.0
            - Platform: iOS 18.2
            - Device: iPhone15,2
            - Language: fr
            - Environment: prod
            """.trimIndent(),
        )
    }

    @Test
    fun `each type has its English name in the title`() {
        val titles = listOf("improvement", "idea", "bug", "other").map {
            pendingFeedback(type = it, message = "A message of enough length.").toIssue().title.substringBefore(':')
        }

        assertThat(titles).isEqualTo(listOf("Improvement", "Idea", "Bug", "Other"))
    }

    @Test
    fun `a first line of 300 characters gives a cut title and a whole description`() {
        val line = "x".repeat(300)

        val issue = pendingFeedback(message = "$line\nsecond line").toIssue()

        assertThat(issue.title).isEqualTo("Bug: " + "x".repeat(80) + "…")
        assertThat(issue.description).startsWith("$line\nsecond line\n")
    }

    @Test
    fun `a cut never leaves half a character`() {
        val issue = pendingFeedback(message = "x".repeat(79) + "🌿".repeat(5)).toIssue()

        assertThat(issue.title).isEqualTo("Bug: " + "x".repeat(79) + "…")
    }

    @Test
    fun `a feedback with an email shows it on the last line`() {
        val issue = pendingFeedback(contactEmail = "ada@example.org").toIssue()

        assertThat(issue.description).endsWith("- Environment: prod\n\nContact: ada@example.org")
    }

    @Test
    fun `a feedback without an email shows no identity`() {
        val issue = pendingFeedback(contactEmail = null).toIssue()

        assertThat(issue.description).doesNotContain("Contact")
        assertThat(issue.description).doesNotContain("@")
        assertThat(issue.description).contains("- Environment: prod")
    }
}
