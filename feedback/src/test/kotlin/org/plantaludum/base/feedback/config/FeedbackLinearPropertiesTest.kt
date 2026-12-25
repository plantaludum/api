package org.plantaludum.base.feedback.config

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import org.junit.jupiter.api.Test

class FeedbackLinearPropertiesTest {

    private val complete = FeedbackLinearProperties(
        clientId = "client-1",
        clientSecret = "s3cr3t-value",
        teamId = "team-1",
        projectId = "project-1",
        triageStateId = "state-1",
        labelIds = FeedbackLinearProperties.LabelIds("label-a", "label-b", "label-c", "label-d"),
    )

    @Test
    fun `the text of the properties never holds the secret`() {
        assertThat(complete.toString()).doesNotContain("s3cr3t-value")
        assertThat(complete.toString()).contains("clientSecret=<set>")
        assertThat(FeedbackLinearProperties().toString()).contains("clientSecret=<empty>")
    }

    @Test
    fun `nothing is missing when every value is set`() {
        assertThat(complete.missing()).isEmpty()
    }

    @Test
    fun `the nine values are missing by default, and a blank one is missing`() {
        assertThat(FeedbackLinearProperties().missing()).hasSize(9)
        assertThat(complete.copy(clientSecret = " ", labelIds = complete.labelIds.copy(other = "")).missing()).containsExactly(
            "plantaludum.feedback.linear.client-secret",
            "plantaludum.feedback.linear.label-ids.other",
        )
    }
}
